package com.monindo.protocol.bacnet.transport;

import java.io.IOException;
import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.BindException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.InterfaceAddress;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.net.StandardProtocolFamily;
import java.net.StandardSocketOptions;
import java.net.UnknownHostException;
import java.nio.ByteBuffer;
import java.nio.channels.ClosedChannelException;
import java.nio.channels.DatagramChannel;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Predicate;

/**
 * One UDP endpoint: the socket that sends and receives, with one receive thread per socket. Datagrams larger than
 * the endpoint's limit are dropped (the receive buffer is one octet larger to detect them). Datagrams sent from this
 * endpoint's own address and port are dropped.
 *
 * <p><b>IPv6.</b> {@link #openMulticast} binds one IPv6 address and joins a multicast group on its interface, with a
 * second receive-only socket on the group (not on Windows, where the first socket receives it).
 *
 * <p><b>Broadcasts.</b> On Linux and macOS a socket bound to an interface address receives no broadcast. When bound to
 * one address and a fixed port (not on Windows, which delivers them), two more receive-only sockets are opened on the
 * same port: one on the interface's directed broadcast address, which keeps the senders outside the interface's subnet
 * (a BBMD that broadcasts into it); one on the wildcard address, which keeps the senders inside it, whether they sent
 * to the directed broadcast address or to 255.255.255.255 (which the JDK cannot bind). Each datagram is thus kept
 * once. The wildcard socket also receives what such a sender sends to another address of the host: Java does not tell
 * the destination address. Address reuse is enabled only while the sockets are bound, so that no other program can
 * take the unicast address over. A second node, on another interface of the same host and the same port, cannot open its
 * wildcard socket (the first one's unicast address is exclusive): its directed socket then keeps every sender, and it
 * does not receive 255.255.255.255. The receiver and the events are never called by two threads at once.
 *
 * <p>Both directions go through direct buffers owned by this transport, overwritten after each datagram: with a heap
 * buffer the JDK would copy the datagram into a temporary direct buffer of its own, cached per thread and never
 * cleared, where a DeviceCommunicationControl / ReinitializeDevice password would survive.
 */
public final class UdpTransport implements AutoCloseable {

    /** Largest BACnet/IP datagram: 1497-octet NPDU plus the 4-octet BVLC header, plus 6 for Forwarded-NPDU. */
    public static final int MAX_DATAGRAM = 1497 + 4 + 6;

    /** Receives each datagram. Called on the receive thread; must not block. */
    @FunctionalInterface
    public interface Receiver {
        void onDatagram(byte[] data, int length, InetSocketAddress source);
    }

    /** Receives transport events. */
    public interface Events {
        void onOwnDatagramDropped();

        void onOversizeDatagramDropped(InetSocketAddress source);

        void onReceiveError(IOException e);

        /** The wildcard socket could not be opened: datagrams sent to 255.255.255.255 will not be received. */
        default void onBroadcastsUnavailable(IOException e) {
            onReceiveError(e);
        }
    }

    /**
     * A broadcast address to listen on.
     *
     * @param address  what the receive-only socket binds to
     * @param sources  the UDP sources kept
     * @param required whether failing to bind it fails {@code open}; when an optional one fails, the required ones
     *                 keep every sender, as they are then alone to receive broadcasts
     */
    record BroadcastListener(InetAddress address, Predicate<InetAddress> sources, boolean required) {
    }

    /** One socket and the thread that reads it. */
    private final class Reader {
        final DatagramChannel socket;
        /** Set before the thread starts. */
        Predicate<InetAddress> sources;
        /** Used by the reader thread only. */
        final ByteBuffer buffer = ByteBuffer.allocateDirect(maxDatagram + 1);
        Thread thread;
        /** Receive failures in a row; used by the reader thread only. */
        int failures;

        Reader(DatagramChannel socket, Predicate<InetAddress> sources) {
            this.socket = socket;
            this.sources = sources;
        }
    }

    private final DatagramChannel channel;
    private final InetSocketAddress localAddress;
    private final Set<InetAddress> localAddresses;
    /** The unicast reader first, then the broadcast readers. */
    private final List<Reader> readers = new ArrayList<>(3);
    private final int maxDatagram;
    private final ByteBuffer sendBuffer;
    private final ReentrantLock sendLock = new ReentrantLock();
    /** Serialises the calls to the receiver and the events across the readers. */
    private final ReentrantLock deliveryLock = new ReentrantLock();
    private static final byte[] ZEROS = new byte[Math.max(MAX_DATAGRAM, Bvlc6.MAX_DATAGRAM) + 1];
    private volatile boolean closed;
    /** Counted down by {@link #close()}: ends the wait of a reader that backs off. */
    private final CountDownLatch closing = new CountDownLatch(1);

    private UdpTransport(DatagramChannel channel, InetSocketAddress localAddress, Set<InetAddress> localAddresses,
                         int maxDatagram) {
        this.maxDatagram = maxDatagram;
        this.sendBuffer = ByteBuffer.allocateDirect(maxDatagram);
        this.channel = channel;
        this.localAddress = localAddress;
        this.localAddresses = localAddresses;
    }

    /**
     * Binds the socket ({@code bindAddress} null = every interface), opens the broadcast sockets when bound to one
     * interface, and starts the receive threads.
     */
    public static UdpTransport open(InetAddress bindAddress, int port, Receiver receiver, Events events,
                                    ThreadFactory threadFactory) throws IOException {
        return open(bindAddress, port, broadcastListeners(bindAddress, port), receiver, events, threadFactory);
    }

    static UdpTransport open(InetAddress bindAddress, int port, List<BroadcastListener> broadcasts, Receiver receiver,
                             Events events, ThreadFactory threadFactory) throws IOException {
        Objects.requireNonNull(receiver, "receiver");
        Objects.requireNonNull(events, "events");
        DatagramChannel channel = DatagramChannel.open(StandardProtocolFamily.INET);
        UdpTransport t = null;
        try {
            channel.setOption(StandardSocketOptions.SO_BROADCAST, true);
            bind(channel, new InetSocketAddress(bindAddress, port), !broadcasts.isEmpty());
            InetSocketAddress local = (InetSocketAddress) channel.getLocalAddress();
            Set<InetAddress> addresses = bindAddress == null || bindAddress.isAnyLocalAddress()
                    ? allLocalIpv4() : Set.of(bindAddress);
            t = new UdpTransport(channel, local, addresses, MAX_DATAGRAM);
            t.readers.add(t.new Reader(channel, source -> true));
            if (!broadcasts.isEmpty()) {
                // A wildcard socket overlaps this one: both must allow reuse, only while it is bound.
                channel.setOption(StandardSocketOptions.SO_REUSEADDR, true);
                boolean complete = true;
                for (BroadcastListener b : broadcasts) {
                    complete &= t.listen(b, local.getPort(), events);
                }
                if (!complete) {
                    t.readers.forEach(r -> r.sources = source -> true);
                }
                channel.setOption(StandardSocketOptions.SO_REUSEADDR, false);
            }
            t.startReaders(receiver, events, threadFactory);
            return t;
        } catch (IOException | RuntimeException e) {
            if (t != null) {
                t.close();
            }
            channel.close();
            throw e;
        }
    }

    /**
     * Opens an IPv6 endpoint bound to {@code bindAddress}, which must be on an interface of this host, and joins
     * {@code group} on that interface. Datagrams up to {@link Bvlc6#MAX_DATAGRAM} octets.
     */
    public static UdpTransport openMulticast(InetAddress bindAddress, int port, InetAddress group, Receiver receiver,
                                             Events events, ThreadFactory threadFactory) throws IOException {
        Objects.requireNonNull(receiver, "receiver");
        Objects.requireNonNull(events, "events");
        NetworkInterface ni = NetworkInterface.getByInetAddress(bindAddress);
        if (ni == null) {
            throw new IOException("no interface holds " + bindAddress.getHostAddress());
        }
        DatagramChannel channel = DatagramChannel.open(StandardProtocolFamily.INET6);
        UdpTransport t = null;
        try {
            channel.setOption(StandardSocketOptions.SO_REUSEADDR, false);
            channel.bind(new InetSocketAddress(bindAddress, port));
            channel.setOption(StandardSocketOptions.IP_MULTICAST_IF, ni);
            InetSocketAddress local = (InetSocketAddress) channel.getLocalAddress();
            t = new UdpTransport(channel, local, Set.of(bindAddress), Bvlc6.MAX_DATAGRAM);
            t.readers.add(t.new Reader(channel, source -> true));
            if (System.getProperty("os.name", "").startsWith("Windows")) {
                channel.join(group, ni);
            } else {
                t.listenGroup(group, ni, local.getPort());
            }
            t.startReaders(receiver, events, threadFactory);
            return t;
        } catch (IOException | RuntimeException e) {
            if (t != null) {
                t.close();
            }
            channel.close();
            throw e;
        }
    }

    private void listenGroup(InetAddress group, NetworkInterface ni, int port) throws IOException {
        DatagramChannel socket = DatagramChannel.open(StandardProtocolFamily.INET6);
        try {
            // Nodes of one host share the group.
            socket.setOption(StandardSocketOptions.SO_REUSEADDR, true);
            // A link-local group is bound on one interface.
            socket.bind(new InetSocketAddress(Inet6Address.getByAddress(null, group.getAddress(), ni), port));
            socket.join(group, ni);
            readers.add(new Reader(socket, source -> true));
        } catch (IOException | RuntimeException e) {
            socket.close();
            throw e;
        }
    }

    private void startReaders(Receiver receiver, Events events, ThreadFactory threadFactory) {
        for (Reader r : readers) {
            r.thread = threadFactory.newThread(() -> receiveLoop(r, receiver, events));
            if (r.thread == null) {
                throw new IllegalStateException("thread factory returned null");
            }
        }
        readers.forEach(r -> r.thread.start());
    }

    /**
     * Binds the unicast socket. An address already in use fails, except that with {@code shared} a second try allows
     * reuse: the wildcard socket of a node on another interface of this host overlaps every address.
     */
    private static void bind(DatagramChannel channel, InetSocketAddress address, boolean shared) throws IOException {
        channel.setOption(StandardSocketOptions.SO_REUSEADDR, false);
        try {
            channel.bind(address);
        } catch (BindException e) {
            if (!shared) {
                throw e;
            }
            channel.setOption(StandardSocketOptions.SO_REUSEADDR, true);
            channel.bind(address);
            channel.setOption(StandardSocketOptions.SO_REUSEADDR, false);
        }
    }

    private boolean listen(BroadcastListener b, int port, Events events) throws IOException {
        DatagramChannel socket = DatagramChannel.open(StandardProtocolFamily.INET);
        try {
            // Nodes on two interfaces of one host both listen on the wildcard address.
            socket.setOption(StandardSocketOptions.SO_REUSEADDR, true);
            socket.bind(new InetSocketAddress(b.address(), port));
            readers.add(new Reader(socket, b.sources()));
        } catch (IOException | RuntimeException e) {
            socket.close();
            if (b.required()) {
                throw e;
            }
            events.onBroadcastsUnavailable(e instanceof IOException io ? io : new IOException(e));
            return false;
        }
        return true;
    }

    /** The broadcast addresses to listen on when bound to {@code bindAddress}; none when the system delivers them. */
    private static List<BroadcastListener> broadcastListeners(InetAddress bindAddress, int port)
            throws SocketException, UnknownHostException {
        if (bindAddress == null || bindAddress.isAnyLocalAddress() || port == 0
                || System.getProperty("os.name", "").startsWith("Windows")) {
            return List.of();
        }
        InterfaceAddress ia = interfaceAddressOf(bindAddress);
        if (ia == null || ia.getBroadcast() == null) {
            return List.of();
        }
        Predicate<InetAddress> inside = sameSubnet(bindAddress, ia.getNetworkPrefixLength());
        return List.of(new BroadcastListener(ia.getBroadcast(), inside.negate(), true),
                new BroadcastListener(InetAddress.getByAddress(new byte[4]), inside, false));
    }

    /** Whether an IPv4 address shares the first {@code prefixLength} bits of {@code own}. */
    static Predicate<InetAddress> sameSubnet(InetAddress own, int prefixLength) {
        int mask = prefixLength <= 0 ? 0 : -1 << (32 - Math.min(prefixLength, 32));
        int network = ByteBuffer.wrap(own.getAddress()).getInt() & mask;
        return source -> source.getAddress().length == 4
                && (ByteBuffer.wrap(source.getAddress()).getInt() & mask) == network;
    }

    private static InterfaceAddress interfaceAddressOf(InetAddress address) throws SocketException {
        NetworkInterface ni = NetworkInterface.getByInetAddress(address);
        if (ni != null) {
            for (InterfaceAddress ia : ni.getInterfaceAddresses()) {
                if (address.equals(ia.getAddress())) {
                    return ia;
                }
            }
        }
        return null;
    }

    private static Set<InetAddress> allLocalIpv4() throws SocketException {
        Set<InetAddress> out = new HashSet<>();
        for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
            for (InterfaceAddress ia : ni.getInterfaceAddresses()) {
                if (ia.getAddress() instanceof Inet4Address) {
                    out.add(ia.getAddress());
                }
            }
        }
        return Set.copyOf(out);
    }

    /** The directed broadcast address of the interface holding {@code address}, if one is known. */
    public static InetAddress broadcastAddressOf(InetAddress address) throws SocketException {
        InterfaceAddress ia = interfaceAddressOf(address);
        return ia == null ? null : ia.getBroadcast();
    }

    public InetSocketAddress localAddress() {
        return localAddress;
    }

    /**
     * Sends one datagram. An interrupted thread can send too, and keeps its interrupt status: the channel would
     * otherwise close, for every user of the socket, because one application task was cancelled.
     */
    public void send(byte[] datagram, InetSocketAddress destination) throws IOException {
        if (datagram.length > maxDatagram) {
            throw new IOException("datagram of " + datagram.length + " octets exceeds " + maxDatagram);
        }
        boolean interrupted = false;
        sendLock.lock();
        try {
            try {
                sendBuffer.clear();
                sendBuffer.put(datagram).flip();
                interrupted = Thread.interrupted(); // last, to leave the shortest time for another interrupt
                channel.send(sendBuffer, destination);
            } finally {
                sendBuffer.put(0, ZEROS, 0, datagram.length);
            }
        } finally {
            sendLock.unlock();
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }

    /** Test hook: a copy of both buffers' whole content (the unicast socket's receive buffer). */
    byte[][] bufferContents() {
        byte[] sent = new byte[sendBuffer.capacity()];
        sendLock.lock();
        try {
            sendBuffer.get(0, sent);
        } finally {
            sendLock.unlock();
        }
        ByteBuffer receiveBuffer = readers.get(0).buffer;
        byte[] received = new byte[receiveBuffer.capacity()];
        receiveBuffer.get(0, received);
        return new byte[][] {sent, received};
    }

    private boolean isOwn(InetSocketAddress source) {
        return source.getPort() == localAddress.getPort() && localAddresses.contains(source.getAddress());
    }

    private void receiveLoop(Reader reader, Receiver receiver, Events events) {
        ByteBuffer buffer = reader.buffer;
        while (!closed) {
            try {
                buffer.clear();
                InetSocketAddress source = (InetSocketAddress) reader.socket.receive(buffer);
                reader.failures = 0;
                if (source == null) {
                    continue;
                }
                int length = buffer.position();
                boolean wanted = reader.sources.test(source.getAddress());
                byte[] copy = null;
                if (wanted && length <= maxDatagram && !isOwn(source)) {
                    copy = new byte[length]; // the receiver's own copy; it may overwrite it
                    buffer.get(0, copy);
                }
                buffer.put(0, ZEROS, 0, length);
                if (wanted) {
                    deliver(source, copy, receiver, events);
                }
            } catch (ClosedChannelException e) {
                if (!closed) {
                    report(events, e); // not by close(): the application must know that nothing is received any more
                }
                return;
            } catch (IOException e) {
                if (closed) {
                    return;
                }
                report(events, e);
                if (closedDuring(retryDelayMillis(++reader.failures))) {
                    return;
                }
            } catch (RuntimeException e) {
                // The receiver isolates its own failures; this is a last guard so the loop never dies silently.
                report(events, new IOException("receive handler failed", e));
            }
        }
    }

    /**
     * The wait before the next receive, after {@code failures} failures in a row: none after the first, then from
     * 10 ms, doubled each time, to 1 s. A socket that keeps failing, on a broken interface for example, would
     * otherwise keep one processor busy.
     */
    static long retryDelayMillis(int failures) {
        return failures < 2 ? 0 : Math.min(1_000, 10L << Math.min(failures - 2, 7));
    }

    /** Waits {@code millis}, or less if the transport closes: returns whether it did. */
    private boolean closedDuring(long millis) {
        try {
            return closing.await(millis, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt(); // the next receive closes the channel and ends the loop
            return false;
        }
    }

    private void deliver(InetSocketAddress source, byte[] copy, Receiver receiver, Events events) {
        deliveryLock.lock();
        try {
            if (closed) {
                return;
            }
            if (isOwn(source)) {
                events.onOwnDatagramDropped();
            } else if (copy == null) {
                events.onOversizeDatagramDropped(source);
            } else {
                receiver.onDatagram(copy, copy.length, source);
            }
        } finally {
            deliveryLock.unlock();
        }
    }

    private void report(Events events, IOException e) {
        deliveryLock.lock();
        try {
            events.onReceiveError(e);
        } finally {
            deliveryLock.unlock();
        }
    }

    @Override
    public void close() {
        closed = true;
        closing.countDown();
        for (Reader r : readers) {
            try {
                r.socket.close();
            } catch (IOException e) {
                // Closing a datagram channel that is already broken: nothing else to release.
            }
        }
        if (deliveryLock.isHeldByCurrentThread()) {
            return; // closed from a receive thread: the others wait for this lock and see the closed flag
        }
        for (Reader r : readers) {
            if (r.thread != null && r.thread != Thread.currentThread()) {
                try {
                    r.thread.join(2_000);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
        }
    }
}
