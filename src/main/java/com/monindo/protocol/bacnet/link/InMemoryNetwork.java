package com.monindo.protocol.bacnet.link;

import com.monindo.protocol.bacnet.BACnetAddress;
import java.io.IOException;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.LongAdder;

/**
 * A network inside one process, for tests: {@link DataLink}s that deliver to each other without sockets.
 *
 * <pre>{@code
 * try (InMemoryNetwork network = new InMemoryNetwork()) {
 *     BACnetNode node = BACnetNode.builder().dataLink(network.link(new byte[] {1})).device(1000, "a")
 *             .vendor(999, "example").build();
 * }
 * }</pre>
 *
 * <p>Each link has a bounded receive queue and its own delivery thread. An NPDU for a full queue, for a MAC nobody
 * holds, or for a link that is not started is dropped and counted, as a real network loses a frame.
 */
public final class InMemoryNetwork implements AutoCloseable {

    /** The receive queue of a link unless the constructor says otherwise. */
    public static final int DEFAULT_QUEUE_CAPACITY = 1024;

    private final int queueCapacity;
    private final Map<String, Port> ports = new ConcurrentHashMap<>();
    private final LongAdder dropped = new LongAdder();
    private volatile boolean closed;

    public InMemoryNetwork() {
        this(DEFAULT_QUEUE_CAPACITY);
    }

    /** @param queueCapacity the NPDUs a link holds before it drops, 1..65535 */
    public InMemoryNetwork(int queueCapacity) {
        if (queueCapacity < 1 || queueCapacity > 0xFFFF) {
            throw new IllegalArgumentException("queue capacity out of range 1..65535: " + queueCapacity);
        }
        this.queueCapacity = queueCapacity;
    }

    /**
     * A new link of this network.
     *
     * @param mac the link's address, 1..8 octets, not held by another open link
     */
    public synchronized DataLink link(byte[] mac) {
        if (closed) {
            throw new IllegalStateException("network closed");
        }
        Port port = new Port(BACnetAddress.link(mac));
        if (ports.putIfAbsent(port.key, port) != null) {
            throw new IllegalArgumentException("a link already has the MAC " + port.key);
        }
        return port;
    }

    /** NPDUs that were not delivered. */
    public long dropped() {
        return dropped.sum();
    }

    @Override
    public synchronized void close() {
        closed = true;
        ports.values().forEach(Port::close);
    }

    private record Frame(byte[] npdu, BACnetAddress source) {
    }

    private final class Port implements DataLink {

        private final BACnetAddress address;
        private final String key;
        private final BlockingQueue<Frame> queue = new ArrayBlockingQueue<>(queueCapacity);
        private volatile Thread thread;
        private volatile boolean stopped;

        private Port(BACnetAddress address) {
            this.address = address;
            this.key = HexFormat.of().formatHex(address.linkMac());
        }

        @Override
        public synchronized void start(Receiver receiver) throws IOException {
            Objects.requireNonNull(receiver, "receiver");
            if (stopped) {
                throw new IOException("link closed");
            }
            if (thread != null) {
                throw new IOException("link already started");
            }
            Thread t = new Thread(() -> deliver(receiver), "bacnet-memory-link-" + key);
            t.setDaemon(true);
            thread = t;
            t.start();
        }

        private void deliver(Receiver receiver) {
            while (!stopped) {
                Frame f;
                try {
                    f = queue.take();
                } catch (InterruptedException e) {
                    return;
                }
                try {
                    receiver.receive(f.npdu(), f.source());
                } catch (RuntimeException e) {
                    dropped.increment(); // a failing receiver must not stop the link
                } finally {
                    Arrays.fill(f.npdu(), (byte) 0);
                }
            }
        }

        @Override
        public void send(byte[] npdu, BACnetAddress destination) throws IOException {
            requireOpen();
            byte[] mac = destination.linkMac();
            if (mac == null) {
                throw new IOException("not an address of this link: " + destination);
            }
            offer(ports.get(HexFormat.of().formatHex(mac)), npdu);
        }

        @Override
        public void broadcast(byte[] npdu) throws IOException {
            requireOpen();
            for (Port p : ports.values()) {
                if (p != this) {
                    offer(p, npdu);
                }
            }
        }

        private void requireOpen() throws IOException {
            if (stopped) {
                throw new IOException("link closed");
            }
        }

        private void offer(Port to, byte[] npdu) {
            if (to == null || to.thread == null) {
                dropped.increment();
                return;
            }
            Frame f = new Frame(npdu.clone(), address);
            if (!to.queue.offer(f)) {
                Arrays.fill(f.npdu(), (byte) 0);
                dropped.increment();
            }
        }

        @Override
        public void close() {
            synchronized (this) {
                stopped = true;
            }
            ports.remove(key, this);
            Thread t = thread;
            if (t != null) {
                t.interrupt();
            }
            for (Frame f = queue.poll(); f != null; f = queue.poll()) {
                Arrays.fill(f.npdu(), (byte) 0);
            }
        }
    }
}
