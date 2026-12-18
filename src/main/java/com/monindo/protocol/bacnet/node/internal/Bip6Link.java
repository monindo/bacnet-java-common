package com.monindo.protocol.bacnet.node.internal;

import com.monindo.protocol.bacnet.BACnetAddress;
import com.monindo.protocol.bacnet.codec.DecodeException;
import com.monindo.protocol.bacnet.diagnostics.DiagnosticEvent.Kind;
import com.monindo.protocol.bacnet.support.RateLimiter;
import com.monindo.protocol.bacnet.transport.Bvlc;
import com.monindo.protocol.bacnet.transport.Bvlc6;
import com.monindo.protocol.bacnet.transport.Bvlc6Codec;
import com.monindo.protocol.bacnet.transport.BvlcCodec;
import com.monindo.protocol.bacnet.transport.IpLink;
import java.io.IOException;
import java.net.Inet6Address;
import java.net.InetSocketAddress;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * The BACnet/IPv6 link (Annex U). The node builds and receives BACnet/IP frames; this link translates them into
 * BACnet/IPv6 messages and back, and does what only BACnet/IPv6 has: virtual MAC addresses and their resolution. A
 * device is named by its B/IPv6 address; its virtual MAC stays in here.
 *
 * <p>Bounded: the address table, the datagrams held while a virtual MAC is resolved (in number and in time) and the
 * rate of answers. Held datagrams are overwritten: they can carry a password.
 */
final class Bip6Link implements IpLink {

    /** Addresses whose virtual MAC is kept; the least recently used is forgotten. */
    static final int MAX_ADDRESSES = 1024;
    /** Destinations with datagrams held. */
    static final int MAX_RESOLVING = 64;
    /** Datagrams held for one destination. */
    static final int MAX_HELD = 4;
    static final long HOLD_MILLIS = 5_000;
    /** Virtual MACs of nodes without a Device: the two high bits are 01. */
    private static final int RANDOM_VMAC_BASE = 0x400000;

    /** The sockets under the link. No call may block or throw. */
    interface Wire {
        void send(byte[] datagram, InetSocketAddress destination);

        /** To the multicast group. */
        void multicast(byte[] datagram);

        InetSocketAddress own();

        void close();
    }

    /** The node above the link. */
    interface Host {
        /** A BACnet/IP frame for the node, from {@code source}. The node overwrites it. */
        void deliver(byte[] frame, InetSocketAddress source);

        void report(Kind kind, InetSocketAddress peer, String detail);

        /** An unchecked exception escaped the handling of a datagram from {@code peer}. */
        default void reportUnexpected(Kind kind, InetSocketAddress peer, String detail, RuntimeException e) {
            report(kind, peer, detail);
        }

        /** Whether the node may answer now (DeviceCommunicationControl). */
        boolean answers();
    }

    private final Wire wire;
    private final Host host;
    private final ScheduledExecutorService scheduler;
    private final RateLimiter answers;
    /** The BBMD this node is a foreign device of, or {@code null}. */
    private final InetSocketAddress foreignBbmd;
    private final boolean randomVmac;
    private final SecureRandom random = new SecureRandom();
    private volatile int vmac;
    private volatile Bbmd6 bbmd;
    private volatile boolean closed;

    // Guarded by this.
    private final Map<InetSocketAddress, Integer> vmacs = new Addresses();
    private final Map<InetSocketAddress, List<byte[]>> held = new LinkedHashMap<>();

    private static final class Addresses extends LinkedHashMap<InetSocketAddress, Integer> {
        private static final long serialVersionUID = 1L;

        Addresses() {
            super(16, 0.75f, true);
        }

        @Override
        protected boolean removeEldestEntry(Map.Entry<InetSocketAddress, Integer> eldest) {
            return size() > MAX_ADDRESSES;
        }
    }

    /**
     * @param device      the Device instance, used as virtual MAC; negative for a node without one
     * @param foreignBbmd the BBMD of a foreign device, or {@code null}
     */
    Bip6Link(Wire wire, Host host, int device, InetSocketAddress foreignBbmd, ScheduledExecutorService scheduler,
             int maxAnswersPerSecond) {
        this.wire = wire;
        this.host = host;
        this.foreignBbmd = foreignBbmd;
        this.scheduler = scheduler;
        this.answers = new RateLimiter(maxAnswersPerSecond);
        this.randomVmac = device < 0;
        this.vmac = randomVmac ? drawVmac() : device;
    }

    /** Makes this node the BBMD of its network; before anything is received. */
    void bbmd(Bbmd6 function) {
        this.bbmd = function;
    }

    /** Asks whether another node has this node's random virtual MAC: an answer makes it draw another one. */
    void announce() {
        if (randomVmac) {
            wire.multicast(Bvlc6Codec.pair(Bvlc6.ADDRESS_RESOLUTION, vmac, vmac));
        }
    }

    int vmac() {
        return vmac;
    }

    private int drawVmac() {
        return RANDOM_VMAC_BASE | random.nextInt(RANDOM_VMAC_BASE);
    }

    @Override
    public InetSocketAddress localAddress() {
        return wire.own();
    }

    // ---- sending ------------------------------------------------------------------------------------------------

    @Override
    public void send(byte[] datagram, BACnetAddress destination) throws IOException {
        InetSocketAddress to = destination.socketAddress();
        if (to == null || !(to.getAddress() instanceof Inet6Address)) {
            throw new IOException("not a BACnet/IPv6 address: " + destination);
        }
        int function = function(datagram);
        if (function == Bvlc.REGISTER_FOREIGN_DEVICE) {
            int ttl = (datagram[Bvlc.HEADER_LENGTH] & 0xFF) << 8 | datagram[Bvlc.HEADER_LENGTH + 1] & 0xFF;
            wire.send(Bvlc6Codec.value(Bvlc6.REGISTER_FOREIGN_DEVICE, vmac, ttl), to);
            return;
        }
        if (function != Bvlc.ORIGINAL_UNICAST_NPDU && function != Bvlc.ORIGINAL_BROADCAST_NPDU) {
            throw new IOException("this frame has no equivalent on BACnet/IPv6");
        }
        Integer peer;
        synchronized (this) {
            peer = vmacs.get(to);
            if (peer == null) {
                hold(to, Arrays.copyOfRange(datagram, Bvlc.HEADER_LENGTH, datagram.length));
            }
        }
        if (peer == null) {
            wire.send(Bvlc6Codec.source(Bvlc6.VIRTUAL_ADDRESS_RESOLUTION, vmac), to);
        } else {
            unicast(datagram, Bvlc.HEADER_LENGTH, datagram.length - Bvlc.HEADER_LENGTH, peer, to);
        }
    }

    @Override
    public void broadcast(byte[] datagram) throws IOException {
        if (function(datagram) != Bvlc.ORIGINAL_BROADCAST_NPDU) {
            throw new IOException("this frame has no equivalent on BACnet/IPv6");
        }
        int length = datagram.length - Bvlc.HEADER_LENGTH;
        int function = foreignBbmd == null ? Bvlc6.ORIGINAL_BROADCAST_NPDU : Bvlc6.DISTRIBUTE_BROADCAST_TO_NETWORK;
        byte[] message = Bvlc6Codec.broadcast(function, vmac, datagram, Bvlc.HEADER_LENGTH, length);
        if (foreignBbmd == null) {
            wire.multicast(message);
        } else {
            wire.send(message, foreignBbmd);
        }
        Arrays.fill(message, (byte) 0);
        Bbmd6 b = bbmd;
        if (b != null) {
            byte[] npdu = Arrays.copyOfRange(datagram, Bvlc.HEADER_LENGTH, datagram.length);
            b.originated(vmac, npdu);
            Arrays.fill(npdu, (byte) 0);
        }
    }

    private static int function(byte[] datagram) throws IOException {
        if (datagram.length < Bvlc.HEADER_LENGTH || (datagram[0] & 0xFF) != Bvlc.TYPE_BIP) {
            throw new IOException("not a BACnet/IP frame");
        }
        return datagram[1] & 0xFF;
    }

    private void unicast(byte[] data, int offset, int length, int peer, InetSocketAddress to) {
        byte[] message = Bvlc6Codec.unicast(vmac, peer, data, offset, length);
        wire.send(message, to);
        Arrays.fill(message, (byte) 0);
    }

    /** Keeps an NPDU until {@code to} says its virtual MAC, or drops it when the bounds are reached. Holds the lock. */
    private void hold(InetSocketAddress to, byte[] npdu) {
        List<byte[]> waiting = held.get(to);
        if (waiting == null && held.size() < MAX_RESOLVING) {
            List<byte[]> fresh = new ArrayList<>(MAX_HELD);
            try {
                scheduler.schedule(() -> expire(to, fresh), HOLD_MILLIS, TimeUnit.MILLISECONDS);
                held.put(to, fresh);
                waiting = fresh;
            } catch (RejectedExecutionException e) {
                host.report(Kind.NETWORK_ERROR, to, "the scheduler refused an address resolution");
            }
        }
        if (waiting == null || waiting.size() >= MAX_HELD) {
            Arrays.fill(npdu, (byte) 0);
            host.report(Kind.OVERLOAD, to, "not held while its virtual MAC is unknown");
        } else {
            waiting.add(npdu);
        }
    }

    private synchronized void expire(InetSocketAddress to, List<byte[]> waiting) {
        if (held.remove(to, waiting)) {
            waiting.forEach(n -> Arrays.fill(n, (byte) 0));
        }
    }

    synchronized int heldDestinations() {
        return held.size();
    }

    synchronized int knownAddresses() {
        return vmacs.size();
    }

    // ---- receiving ----------------------------------------------------------------------------------------------

    /** One datagram from the UDP endpoint {@code source}, on a receive thread. Never throws; overwrites it. */
    void receive(byte[] data, int length, InetSocketAddress source) {
        try {
            if (!closed) {
                handle(Bvlc6Codec.decode(data, length), data, source);
            }
        } catch (DecodeException e) {
            host.report(Kind.MALFORMED_DATAGRAM, source, e.getMessage());
        } catch (RuntimeException e) {
            host.reportUnexpected(Kind.MALFORMED_DATAGRAM, source, "unexpected " + e.getClass().getSimpleName(), e);
        } finally {
            Arrays.fill(data, (byte) 0);
        }
    }

    private void handle(Bvlc6 m, byte[] data, InetSocketAddress source) {
        Bbmd6 b = bbmd;
        if (m.source() == vmac && !source.equals(wire.own())) {
            duplicate(source);
        }
        switch (m.function()) {
            case Bvlc6.ORIGINAL_UNICAST_NPDU -> {
                if (m.destination() == vmac) {
                    learn(source, m.source());
                    deliver(Bvlc.ORIGINAL_UNICAST_NPDU, m, data, source);
                }
            }
            case Bvlc6.ORIGINAL_BROADCAST_NPDU -> {
                learn(source, m.source());
                if (b != null) {
                    b.localBroadcast(m, data, source);
                }
                deliver(Bvlc.ORIGINAL_BROADCAST_NPDU, m, data, source);
            }
            case Bvlc6.FORWARDED_NPDU -> forwarded(m, data, source, b);
            case Bvlc6.DISTRIBUTE_BROADCAST_TO_NETWORK -> {
                if (b == null) {
                    nak(Bvlc6.NAK_DISTRIBUTE_BROADCAST, source);
                } else if (b.distribute(m, data, source, vmac)) {
                    learn(source, m.source());
                    deliver(Bvlc.ORIGINAL_BROADCAST_NPDU, m, data, source);
                }
            }
            case Bvlc6.REGISTER_FOREIGN_DEVICE -> {
                if (b == null) {
                    nak(Bvlc6.NAK_REGISTER_FOREIGN_DEVICE, source);
                } else {
                    b.register(m, source, vmac);
                }
            }
            case Bvlc6.DELETE_FDT_ENTRY -> {
                if (b == null) {
                    nak(Bvlc6.NAK_DELETE_FDT_ENTRY, source);
                } else {
                    b.delete(m, source, vmac);
                }
            }
            case Bvlc6.RESULT -> {
                // Only the answer of our own BBMD concerns the node.
                if (source.equals(foreignBbmd)) {
                    learn(source, m.source());
                    host.deliver(BvlcCodec.result(m.value()), source);
                }
            }
            case Bvlc6.ADDRESS_RESOLUTION -> {
                if (m.destination() == vmac) {
                    learn(source, m.source());
                    acknowledge(Bvlc6.ADDRESS_RESOLUTION_ACK, m.source(), source);
                } else if (b != null) {
                    b.resolve(m, source);
                }
            }
            case Bvlc6.FORWARDED_ADDRESS_RESOLUTION -> {
                if (m.destination() == vmac) {
                    // The answer goes to an address the message carries: the rate limit bounds a reflection.
                    acknowledge(Bvlc6.ADDRESS_RESOLUTION_ACK, m.source(), m.address());
                } else if (b != null) {
                    b.resolveForPeer(m, source);
                }
            }
            case Bvlc6.VIRTUAL_ADDRESS_RESOLUTION -> {
                learn(source, m.source());
                acknowledge(Bvlc6.VIRTUAL_ADDRESS_RESOLUTION_ACK, m.source(), source);
            }
            case Bvlc6.ADDRESS_RESOLUTION_ACK, Bvlc6.VIRTUAL_ADDRESS_RESOLUTION_ACK -> {
                if (m.destination() == vmac) {
                    learn(source, m.source());
                }
            }
            default -> {
                // Secure-BVLL: not used.
            }
        }
    }

    private void forwarded(Bvlc6 m, byte[] data, InetSocketAddress source, Bbmd6 b) {
        InetSocketAddress origin = m.address();
        if (foreignBbmd != null && !source.equals(foreignBbmd)) {
            host.report(Kind.UNTRUSTED_FORWARD, source, "Forwarded-NPDU not from the BBMD");
            return;
        }
        if (origin.equals(wire.own()) || b != null && !b.fromPeer(m, data, source)) {
            return;
        }
        learn(origin, m.source());
        deliver(Bvlc.ORIGINAL_BROADCAST_NPDU, m, data, origin);
    }

    private void duplicate(InetSocketAddress source) {
        if (randomVmac) {
            vmac = drawVmac();
            announce();
        }
        if (answers.tryAcquire()) {
            host.report(Kind.NETWORK_ERROR, source, randomVmac ? "virtual MAC in use: drew another one"
                    : "another node uses this Device instance");
        }
    }

    private void deliver(int function, Bvlc6 m, byte[] data, InetSocketAddress source) {
        byte[] npdu = Arrays.copyOfRange(data, m.npduOffset(), m.npduOffset() + m.npduLength());
        host.deliver(BvlcCodec.wrap(function, npdu), source);
        Arrays.fill(npdu, (byte) 0);
    }

    /** Remembers the virtual MAC of an address, and sends what was waiting for it. */
    private void learn(InetSocketAddress address, int peer) {
        List<byte[]> waiting;
        synchronized (this) {
            vmacs.put(address, peer);
            waiting = held.remove(address);
        }
        if (waiting != null) {
            waiting.forEach(npdu -> {
                unicast(npdu, 0, npdu.length, peer, address);
                Arrays.fill(npdu, (byte) 0);
            });
        }
    }

    private void acknowledge(int function, int peer, InetSocketAddress to) {
        if (answers.tryAcquire()) {
            wire.send(Bvlc6Codec.pair(function, vmac, peer), to);
        } else {
            host.report(Kind.RATE_LIMITED, to, "address resolution not answered");
        }
    }

    private void nak(int code, InetSocketAddress to) {
        if (host.answers() && answers.tryAcquire()) {
            wire.send(Bvlc6Codec.value(Bvlc6.RESULT, vmac, code), to);
        }
    }

    @Override
    public void close() {
        closed = true;
        synchronized (this) {
            held.values().forEach(list -> list.forEach(n -> Arrays.fill(n, (byte) 0)));
            held.clear();
        }
        wire.close();
    }
}
