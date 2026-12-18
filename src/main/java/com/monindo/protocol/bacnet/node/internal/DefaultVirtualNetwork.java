package com.monindo.protocol.bacnet.node.internal;

import com.monindo.protocol.bacnet.node.VirtualNetwork;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.LongAdder;
import java.util.function.IntPredicate;

/**
 * The {@link VirtualNetwork} implementation: an in-process data link with MAC addresses, and the threads that its
 * nodes and servers share. Not part of the exported API.
 *
 * <p>Each station has a lane: a bounded queue of frames that the delivery pool drains one frame at a time, so a node
 * gets its frames in order and never two at once, as from its own receive thread. A frame is copied for each station
 * and overwritten once delivered.
 */
public final class DefaultVirtualNetwork implements VirtualNetwork {

    /** The router's MAC on every virtual network: 0x400000, above every device instance. */
    static final byte[] ROUTER_ADDRESS = {0x40, 0, 0};
    /** Frames waiting for one station. */
    static final int LANE_CAPACITY = 256;
    /** Frames that one turn of the delivery pool gives to one station before the others get a turn. */
    private static final int BURST = 32;
    /** Tasks waiting for the shared callback executor. */
    private static final int CALLBACK_QUEUE = 10_000;

    /** Receives the NPDUs that the network delivers to one station. */
    interface Receiver {
        void receive(byte[] npdu, byte[] sourceMac, boolean broadcast);
    }

    /** One station: a virtual node, or the router. */
    final class Station {
        private final byte[] mac;
        private final String macHex;
        private final int instance;
        private final Receiver receiver;
        private final ArrayDeque<Frame> lane = new ArrayDeque<>();
        /** Frames the lane holds: {@value #LANE_CAPACITY}, more for the router, which every device answers through. */
        private final int capacity;
        private boolean scheduled;
        private volatile boolean detached;

        private Station(byte[] mac, int instance, Receiver receiver, int capacity) {
            this.mac = mac.clone();
            this.macHex = HexFormat.of().formatHex(mac);
            this.instance = instance;
            this.receiver = receiver;
            this.capacity = capacity;
        }

        byte[] mac() {
            return mac.clone();
        }

        int instance() {
            return instance;
        }
    }

    private record Frame(byte[] npdu, byte[] source, boolean broadcast) {
    }

    private final int number;
    private final int maxDevices;
    private final int maxIAmPerSecond;
    private final int maxQueuedFrames;
    private final ExecutorService delivery;
    private final ScheduledExecutorService scheduler;
    private final ExecutorService callbacks;
    private final ExecutorService requests;
    private final ConcurrentHashMap<String, Station> stations = new ConcurrentHashMap<>();
    /** The device instances of the virtual nodes: each one once. Guarded by attachLock. */
    private final Set<Integer> instances = new HashSet<>();
    /** The instance of the gateway's own Device while its router is on the network, or -1. Guarded by attachLock. */
    private int gatewayInstance = -1;
    private final AtomicInteger devices = new AtomicInteger();
    private final AtomicInteger queued = new AtomicInteger();
    private final LongAdder dropped = new LongAdder();
    private final Object attachLock = new Object();
    private volatile Station routerStation;
    private volatile Router router;
    private volatile boolean closed;

    public DefaultVirtualNetwork(int number, int maxDevices, int maxIAmPerSecond, int maxQueuedFrames,
                                 int deliveryThreads, int callbackThreads, int requestThreads,
                                 ThreadFactory threadFactory) {
        this.number = number;
        this.maxDevices = maxDevices;
        this.maxIAmPerSecond = maxIAmPerSecond;
        this.maxQueuedFrames = maxQueuedFrames;
        String prefix = "bacnet-vnet-" + number + "-";
        // At most one delivery task per station is pending: the task queue is bounded by the stations.
        this.delivery = new ThreadPoolExecutor(deliveryThreads, deliveryThreads, 0, TimeUnit.MILLISECONDS,
                new LinkedBlockingQueue<>(), factory(threadFactory, prefix + "delivery-"));
        ScheduledThreadPoolExecutor s = new ScheduledThreadPoolExecutor(1, factory(threadFactory, prefix + "timer-"));
        s.setRemoveOnCancelPolicy(true);
        s.setExecuteExistingDelayedTasksAfterShutdownPolicy(false);
        this.scheduler = s;
        this.callbacks = new ThreadPoolExecutor(callbackThreads, callbackThreads, 0, TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(CALLBACK_QUEUE), factory(threadFactory, prefix + "callback-"));
        // A server queues its requests itself and runs at most its own number of drain tasks here.
        this.requests = new ThreadPoolExecutor(requestThreads, requestThreads, 0, TimeUnit.MILLISECONDS,
                new LinkedBlockingQueue<>(), factory(threadFactory, prefix + "request-"));
    }

    private static ThreadFactory factory(ThreadFactory given, String prefix) {
        return given != null ? given : new DaemonThreads(prefix);
    }

    // ---- VirtualNetwork -----------------------------------------------------------------------------------------

    @Override
    public int networkNumber() {
        return number;
    }

    @Override
    public int deviceCount() {
        return devices.get();
    }

    @Override
    public long droppedFrames() {
        return dropped.sum();
    }

    @Override
    public void close() {
        synchronized (attachLock) {
            if (closed) {
                return;
            }
            closed = true;
        }
        delivery.shutdownNow();
        scheduler.shutdownNow();
        callbacks.shutdownNow();
        requests.shutdownNow();
        for (Station s : stations.values()) {
            s.detached = true;
            synchronized (s) {
                s.lane.forEach(f -> Arrays.fill(f.npdu(), (byte) 0));
                s.lane.clear();
            }
        }
        stations.clear();
    }

    @Override
    public String toString() {
        return "VirtualNetwork " + number + " (" + devices.get() + " devices)";
    }

    // ---- for the nodes ------------------------------------------------------------------------------------------

    int maxDevices() {
        return maxDevices;
    }

    int maxIAmPerSecond() {
        return maxIAmPerSecond;
    }

    /** The scheduler that the virtual nodes share. */
    public ScheduledExecutorService sharedScheduler() {
        return Executors.unconfigurableScheduledExecutorService(scheduler);
    }

    /** The callback executor that the virtual nodes share. */
    public Executor sharedCallbackExecutor() {
        return callbacks::execute;
    }

    /** The executor that the virtual servers share for their confirmed requests. */
    public ExecutorService requestExecutor() {
        return Executors.unconfigurableExecutorService(requests);
    }

    /** The router to the real network, or {@code null} while no gateway runs. */
    Router router() {
        return router;
    }

    /**
     * Puts a virtual node on the network.
     *
     * @throws IOException when the network is closed or full, or the MAC or the device instance is taken
     */
    Station attach(byte[] mac, int instance, Receiver receiver) throws IOException {
        synchronized (attachLock) {
            if (closed) {
                throw new IOException("virtual network " + number + " is closed");
            }
            String hex = HexFormat.of().formatHex(mac);
            if (Arrays.equals(mac, ROUTER_ADDRESS)) {
                throw new IOException("MAC " + hex + " is the router's on virtual network " + number);
            }
            if (devices.get() >= maxDevices) {
                throw new IOException("virtual network " + number + " is full: it holds maxDevices, " + maxDevices
                        + " devices");
            }
            if (instance == gatewayInstance) {
                throw new IOException("device instance " + instance + " is the gateway's own");
            }
            if (instances.contains(instance)) {
                throw new IOException("device instance " + instance + " is already on virtual network " + number);
            }
            Station taken = stations.get(hex);
            if (taken != null) {
                throw new IOException("MAC " + hex + " is already used on virtual network " + number
                        + " by device instance " + taken.instance);
            }
            Station s = new Station(mac, instance, receiver, LANE_CAPACITY);
            stations.put(s.macHex, s);
            instances.add(instance);
            devices.incrementAndGet();
            return s;
        }
    }

    /**
     * Puts the router on the network: one at a time.
     *
     * @param instance the instance of the gateway's own Device, or -1
     * @throws IOException when the network is closed or has a router, or a device has the gateway's instance
     */
    Station attachRouter(Router r, int instance, Receiver receiver) throws IOException {
        synchronized (attachLock) {
            if (closed) {
                throw new IOException("virtual network " + number + " is closed");
            }
            if (routerStation != null) {
                throw new IOException("virtual network " + number + " already has a router");
            }
            if (instance >= 0 && instances.contains(instance)) {
                throw new IOException("device instance " + instance + " of the gateway is already on virtual network "
                        + number);
            }
            Station s = new Station(ROUTER_ADDRESS, -1, receiver, maxDevices + LANE_CAPACITY);
            stations.put(s.macHex, s);
            gatewayInstance = instance;
            routerStation = s;
            router = r;
            return s;
        }
    }

    void detach(Station s) {
        synchronized (attachLock) {
            if (s.detached) {
                return;
            }
            s.detached = true;
            if (stations.remove(s.macHex, s)) {
                if (s == routerStation) {
                    gatewayInstance = -1;
                    routerStation = null;
                    router = null;
                } else {
                    instances.remove(s.instance);
                    devices.decrementAndGet();
                }
            }
        }
        synchronized (s) {
            int n = s.lane.size();
            s.lane.forEach(f -> Arrays.fill(f.npdu(), (byte) 0));
            s.lane.clear();
            queued.addAndGet(-n);
        }
    }

    /** Whether a station has the MAC {@code mac}. */
    boolean has(byte[] mac) {
        return stations.containsKey(HexFormat.of().formatHex(mac));
    }

    /** Counts a frame that a queue of the router dropped. */
    void dropped() {
        dropped.increment();
    }

    /**
     * Sends {@code length} octets of {@code npdu} from {@code offset} to the station {@code destination}.
     *
     * @return {@code false} when no station has that MAC, or the frame was dropped
     */
    boolean unicast(Station from, byte[] destination, byte[] npdu, int offset, int length) {
        Station to = stations.get(HexFormat.of().formatHex(destination));
        if (to == null || to == from) {
            return false;
        }
        return enqueue(to, Arrays.copyOfRange(npdu, offset, offset + length), from.mac, false);
    }

    /**
     * Sends the NPDU to every other station. A station with a device instance gets it only when {@code instances}
     * accepts the instance; the router always gets it.
     */
    void broadcast(Station from, byte[] npdu, int offset, int length, IntPredicate instances) {
        for (Station to : stations.values()) {
            if (to != from && (to.instance < 0 || instances.test(to.instance))) {
                enqueue(to, Arrays.copyOfRange(npdu, offset, offset + length), from.mac, true);
            }
        }
    }

    /** The device instances of the stations, for tests and the Network Port. */
    List<Integer> instances() {
        return stations.values().stream().filter(s -> s.instance >= 0).map(s -> s.instance).toList();
    }

    private boolean enqueue(Station to, byte[] copy, byte[] source, boolean broadcast) {
        if (closed || to.detached) {
            Arrays.fill(copy, (byte) 0);
            return false;
        }
        if (queued.incrementAndGet() > maxQueuedFrames) {
            queued.decrementAndGet();
            drop(copy);
            return false;
        }
        boolean submit;
        synchronized (to) {
            if (to.lane.size() >= to.capacity) {
                queued.decrementAndGet();
                drop(copy);
                return false;
            }
            to.lane.add(new Frame(copy, source, broadcast));
            submit = !to.scheduled;
            to.scheduled = true;
        }
        if (submit) {
            schedule(to);
        }
        return true;
    }

    private void drop(byte[] copy) {
        Arrays.fill(copy, (byte) 0);
        dropped.increment();
    }

    private void schedule(Station s) {
        try {
            delivery.execute(() -> drain(s));
        } catch (RejectedExecutionException e) {
            synchronized (s) {
                s.scheduled = false;
            }
        }
    }

    private void drain(Station s) {
        for (int i = 0; i < BURST; i++) {
            Frame f;
            synchronized (s) {
                f = s.lane.poll();
                if (f == null) {
                    s.scheduled = false;
                    return;
                }
            }
            queued.decrementAndGet();
            try {
                if (!s.detached && !closed) {
                    s.receiver.receive(f.npdu(), f.source(), f.broadcast());
                }
            } catch (RuntimeException e) {
                dropped.increment(); // a receiver never throws; this keeps the lane alive if one does
            } finally {
                Arrays.fill(f.npdu(), (byte) 0);
            }
        }
        schedule(s); // the other stations get a turn
    }
}
