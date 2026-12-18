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
 * {@snippet class=JavadocSnippetsTest region=in-memory-network}
 *
 * <p>Each link has a bounded receive queue and its own delivery thread. The network drops and counts an NPDU for a
 * full queue, for a MAC that no link has, or for a link that is not started, as a real network loses a frame.
 */
public final class InMemoryNetwork implements AutoCloseable {

    /** The default length of the receive queue of a link, 1024 NPDUs. */
    public static final int DEFAULT_QUEUE_CAPACITY = 1024;

    private final int queueCapacity;
    private final Map<String, Port> ports = new ConcurrentHashMap<>();
    private final LongAdder dropped = new LongAdder();
    private volatile boolean closed;

    /** Makes a network whose links have receive queues of {@value #DEFAULT_QUEUE_CAPACITY} NPDUs. */
    public InMemoryNetwork() {
        this(DEFAULT_QUEUE_CAPACITY);
    }

    /**
     * Makes a network.
     *
     * @param queueCapacity the number of NPDUs that the receive queue of a link holds before it drops, 1 to 65535
     * @throws IllegalArgumentException if {@code queueCapacity} is out of range
     */
    public InMemoryNetwork(int queueCapacity) {
        if (queueCapacity < 1 || queueCapacity > 0xFFFF) {
            throw new IllegalArgumentException("queue capacity out of range 1..65535: " + queueCapacity);
        }
        this.queueCapacity = queueCapacity;
    }

    /**
     * Makes a new link of this network.
     *
     * @param mac the MAC address of the link, 1 to 8 octets, that no other open link has
     * @return the link; give it to a node, which starts it
     * @throws IllegalArgumentException if another link has this MAC, or the length is out of range
     * @throws IllegalStateException    if the network is closed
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

    /**
     * The number of NPDUs that the network did not deliver.
     *
     * @return the number of NPDUs, since the network was made
     */
    public long dropped() {
        return dropped.sum();
    }

    /** Closes each link of the network. The network cannot make links after this call. */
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
