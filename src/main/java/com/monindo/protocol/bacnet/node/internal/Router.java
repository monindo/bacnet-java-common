package com.monindo.protocol.bacnet.node.internal;

import com.monindo.protocol.bacnet.BACnetAddress;
import com.monindo.protocol.bacnet.codec.ByteReader;
import com.monindo.protocol.bacnet.codec.ByteWriter;
import com.monindo.protocol.bacnet.codec.DecodeException;
import com.monindo.protocol.bacnet.codec.EncodeException;
import com.monindo.protocol.bacnet.link.DataLink;
import com.monindo.protocol.bacnet.network.Npdu;
import com.monindo.protocol.bacnet.network.NpduCodec;
import com.monindo.protocol.bacnet.support.RateLimiter;
import com.monindo.protocol.bacnet.transport.Bvlc;
import com.monindo.protocol.bacnet.transport.BvlcCodec;
import com.monindo.protocol.bacnet.transport.Link;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.IntPredicate;

/**
 * The router of a gateway node (clause 6): port 1 is the node's own link, port 2 its virtual network. It forwards
 * NPDUs between them, answers the network messages addressed to a router, keeps the table of the networks learned
 * behind port 1, and paces the I-Am and I-Have answers that leave the virtual network.
 *
 * <p>Called on the receive thread of port 1, on the delivery lane of the router's station on port 2, and on the
 * threads of the gateway node's own application. Every NPDU it sends is a new array; the received buffers are not
 * kept.
 */
final class Router {

    /** Networks learned behind port 1. */
    static final int MAX_LEARNED = 1024;
    /** Answers to network messages, per port and second. */
    static final int ANSWERS_PER_SECOND = 10;
    /** The largest NPDU that the router sends on either port. */
    static final int MAX_NPDU = DataLink.MAX_NPDU_LENGTH;
    /** The I-Am budget is spent in steps of this period. */
    static final long PACING_PERIOD_MS = 10;
    private static final int REAL_PORT = 1;
    private static final int VIRTUAL_PORT = 2;
    private static final int REJECT_NOT_REACHABLE = 1;
    private static final int REJECT_BUSY = 2;
    private static final int REJECT_UNKNOWN_TYPE = 3;
    private static final int REJECT_TOO_LONG = 4;

    /** What the router needs from the gateway node. */
    interface Host {

        /** The node's own link (port 1), or {@code null} while stopped. */
        Link realLink();

        /** The configured number of port 1's network. */
        int realNetwork();

        /** SADR for a station of port 1: empty when it has no MAC that fits an NPDU. */
        byte[] realMac(BACnetAddress station);

        /** The station of port 1 named by a DADR, or {@code null}. */
        BACnetAddress realAddress(byte[] mac);

        /** Whether port 1 is BACnet/IP (IPv4): its MACs are IP address and UDP port. */
        boolean realIsIpv4();

        /** Processes an NPDU from the virtual network as the node's own (its SNET is the virtual network). */
        void deliverLocal(byte[] npdu, boolean broadcast);

        /** The instance of the gateway node's own Device, or -1. */
        int deviceInstance();

        /** Counts a message that the router discarded, and reports it once per peer and reason and minute. */
        void discarded(BACnetAddress peer, String detail);

        /** Counts and reports a malformed message received on port 1. */
        void malformed(BACnetAddress peer, String detail);

        /** Counts and reports a send on port 1 that failed. */
        void sendFailed(BACnetAddress peer, String detail);

        java.util.concurrent.ScheduledExecutorService scheduler();
    }

    /** One network learned behind a router of port 1. */
    record Route(int network, BACnetAddress nextHop, boolean busy) {
    }

    private record Paced(byte[] npdu, BACnetAddress to) {
    }

    private final Host host;
    private final DefaultVirtualNetwork network;
    private final int virtualNumber;
    private final Map<Integer, Route> learned = new LinkedHashMap<>();
    private final RateLimiter realAnswers = new RateLimiter(ANSWERS_PER_SECOND);
    private final RateLimiter virtualAnswers = new RateLimiter(ANSWERS_PER_SECOND);
    private final ArrayDeque<Paced> paced = new ArrayDeque<>();
    private final int pacedCapacity;
    private final int iAmPerSecond;
    private double credit;
    private long lastTick;
    private long pacedDropped;
    private volatile DefaultVirtualNetwork.Station station;
    private ScheduledFuture<?> ticker;

    Router(Host host, DefaultVirtualNetwork network) {
        this.host = host;
        this.network = network;
        this.virtualNumber = network.networkNumber();
        this.iAmPerSecond = network.maxIAmPerSecond();
        this.pacedCapacity = network.maxDevices() + 64;
    }

    int virtualNetwork() {
        return virtualNumber;
    }

    int realNetwork() {
        return host.realNetwork();
    }

    boolean realIsIpv4() {
        return host.realIsIpv4();
    }

    DefaultVirtualNetwork network() {
        return network;
    }

    /** Joins the virtual network and announces both ports. */
    void start() throws IOException {
        station = network.attachRouter(this, host.deviceInstance(), this::fromVirtual);
        synchronized (paced) {
            lastTick = System.nanoTime();
            credit = 0;
            ticker = host.scheduler().scheduleAtFixedRate(this::tick, PACING_PERIOD_MS, PACING_PERIOD_MS,
                    TimeUnit.MILLISECONDS);
        }
        int real = host.realNetwork();
        sendReal(null, iAmRouter(List.of(virtualNumber)));
        sendReal(null, networkNumberIs(real));
        sendVirtual(null, iAmRouter(List.of(real)));
        sendVirtual(null, networkNumberIs(virtualNumber));
    }

    void stop() {
        DefaultVirtualNetwork.Station s = station;
        station = null;
        if (s != null) {
            network.detach(s);
        }
        synchronized (paced) {
            if (ticker != null) {
                ticker.cancel(false);
                ticker = null;
            }
            paced.forEach(p -> Arrays.fill(p.npdu(), (byte) 0));
            paced.clear();
        }
    }

    /** The networks learned behind port 1. */
    List<Route> routes() {
        synchronized (learned) {
            return List.copyOf(learned.values());
        }
    }

    /** I-Am and I-Have answers dropped because the pacing queue was full. */
    long pacedDropped() {
        synchronized (paced) {
            return pacedDropped;
        }
    }

    // ---- port 1 -------------------------------------------------------------------------------------------------

    /**
     * One NPDU received on port 1 from {@code origin}. Routes it when it names another network.
     *
     * @return whether the node processes it as its own as well: no DNET, or a global broadcast
     */
    boolean fromReal(Npdu n, byte[] data, BACnetAddress origin, boolean broadcast) {
        int real = host.realNetwork();
        if (n.hasSource()) {
            if (n.sourceNet() == real || n.sourceNet() == virtualNumber) {
                host.discarded(origin, "SNET " + n.sourceNet() + " is a network of this router: a loop, or a forged "
                        + "source");
                return false;
            }
            learn(n.sourceNet(), origin, false);
        }
        if (!n.hasDestination()) {
            return true;
        }
        if (n.isNetworkMessage() && (n.messageType() == Npdu.WHAT_IS_NETWORK_NUMBER
                || n.messageType() == Npdu.NETWORK_NUMBER_IS)) {
            return false; // never routed, and ignored with a DNET (6.4.19, 6.4.20)
        }
        int dnet = n.destinationNet();
        int hop = n.hopCount() - 1;
        int snet = n.hasSource() ? n.sourceNet() : real;
        byte[] sadr = n.hasSource() ? n.sourceMac() : host.realMac(origin);
        if (dnet == Npdu.GLOBAL_BROADCAST) {
            if (hop > 0 && sadr.length > 0) {
                byte[] out = encode(n, data, Npdu.GLOBAL_BROADCAST, new byte[0], snet, sadr, hop);
                if (out.length > 0) {
                    toVirtual(out, null, whoIsRange(n, data));
                }
            }
            return true;
        }
        if (dnet == virtualNumber) {
            if (hop <= 0) {
                host.discarded(origin, "hop count reached 0 on the way to network " + dnet);
                return false;
            }
            if (sadr.length == 0) {
                host.discarded(origin, "the source has no MAC that an answer from network " + dnet + " can use");
                return false;
            }
            byte[] out = encode(n, data, -1, null, snet, sadr, 0);
            if (out.length == 0) {
                reject(REAL_PORT, origin, n, REJECT_TOO_LONG, dnet, broadcast);
            } else {
                byte[] dadr = n.destinationMac();
                if (!toVirtual(out, dadr.length == 0 ? null : dadr, whoIsRange(n, data))) {
                    host.discarded(origin, noDevice(dadr));
                }
            }
            return false;
        }
        if (dnet == real || route(dnet) != null) {
            host.discarded(origin, "network " + dnet + " is on the port that the message came from");
            return false;
        }
        reject(REAL_PORT, origin, n, REJECT_NOT_REACHABLE, dnet, broadcast);
        return false;
    }

    /** A network message received on port 1 without DNET, or as a global broadcast. */
    void networkMessageFromReal(Npdu n, byte[] data, BACnetAddress origin, boolean broadcast) {
        try {
            ByteReader r = new ByteReader(data, n.payloadOffset(), n.payloadLength());
            switch (n.messageType()) {
                case Npdu.WHO_IS_ROUTER_TO_NETWORK -> {
                    int asked = r.remaining() >= 2 ? r.u16() : -1;
                    if ((asked < 0 || asked == virtualNumber) && realAnswers.tryAcquire()) {
                        sendReal(null, iAmRouter(List.of(virtualNumber)));
                    }
                }
                case Npdu.I_AM_ROUTER_TO_NETWORK -> {
                    for (int net : NetworkLayer.decodeNetworks(r)) {
                        learn(net, origin, true);
                    }
                }
                case Npdu.ROUTER_BUSY_TO_NETWORK, Npdu.ROUTER_AVAILABLE_TO_NETWORK ->
                        busy(origin, networks(r), n.messageType() == Npdu.ROUTER_BUSY_TO_NETWORK);
                case Npdu.INITIALIZE_ROUTING_TABLE -> {
                    if (realAnswers.tryAcquire()) {
                        answer(REAL_PORT, origin, n, Npdu.INITIALIZE_ROUTING_TABLE_ACK, table());
                    }
                }
                default -> {
                    if (n.messageType() >= Npdu.FIRST_RESERVED_MESSAGE_TYPE && !broadcast) {
                        reject(REAL_PORT, origin, n, REJECT_UNKNOWN_TYPE, 0, false);
                    }
                }
            }
        } catch (DecodeException e) {
            host.malformed(origin, "malformed network message: " + e.getMessage());
        }
    }

    // ---- port 2 -------------------------------------------------------------------------------------------------

    /** One NPDU delivered to the router's station by a station of the virtual network. */
    void fromVirtual(byte[] npdu, byte[] source, boolean broadcast) {
        BACnetAddress peer = BACnetAddress.link(source);
        Npdu n;
        try {
            n = NpduCodec.decode(new ByteReader(npdu));
        } catch (DecodeException e) {
            host.discarded(peer, "malformed NPDU from a device of virtual network " + virtualNumber);
            return;
        }
        if (n.hasSource()) {
            host.discarded(peer, "SNET from a device of virtual network " + virtualNumber);
            return;
        }
        if (!n.hasDestination()) {
            if (n.isNetworkMessage()) {
                networkMessageFromVirtual(n, npdu, source, broadcast);
            } else {
                local(n, npdu, -1, source, broadcast);
            }
            return;
        }
        int dnet = n.destinationNet();
        int hop = n.hopCount() - 1;
        if (dnet == Npdu.GLOBAL_BROADCAST) {
            if (!n.isNetworkMessage()) {
                local(n, npdu, Npdu.GLOBAL_BROADCAST, source, true);
            }
            if (hop > 0) {
                byte[] out = encode(n, npdu, Npdu.GLOBAL_BROADCAST, new byte[0], virtualNumber, source, hop);
                if (out.length > 0) {
                    toReal(out, null, n, npdu);
                }
            }
            return;
        }
        if (hop <= 0) {
            host.discarded(peer, "hop count reached 0 on the way to network " + dnet);
            return;
        }
        if (dnet == virtualNumber) {
            host.discarded(peer, "network " + dnet + " is the network that the message came from");
            return;
        }
        int real = host.realNetwork();
        if (dnet == real) {
            byte[] dadr = n.destinationMac();
            BACnetAddress to = null;
            if (dadr.length > 0) {
                to = host.realAddress(dadr);
                if (to == null) {
                    host.discarded(peer, "DADR is no address of network " + real);
                    return;
                }
            }
            byte[] out = encode(n, npdu, -1, null, virtualNumber, source, 0);
            if (out.length == 0) {
                rejectVirtual(source, n, REJECT_TOO_LONG, dnet, broadcast);
            } else {
                toReal(out, to, n, npdu);
            }
            return;
        }
        Route r = route(dnet);
        if (r == null) {
            rejectVirtual(source, n, REJECT_NOT_REACHABLE, dnet, broadcast);
            if (realAnswers.tryAcquire()) { // look for the network on port 1 (6.5.4)
                sendReal(null, networkMessage(Npdu.WHO_IS_ROUTER_TO_NETWORK, u16(dnet)));
            }
            return;
        }
        if (r.busy()) {
            rejectVirtual(source, n, REJECT_BUSY, dnet, broadcast);
            return;
        }
        byte[] out = encode(n, npdu, dnet, n.destinationMac(), virtualNumber, source, hop);
        if (out.length == 0) {
            rejectVirtual(source, n, REJECT_TOO_LONG, dnet, broadcast);
        } else {
            toReal(out, r.nextHop(), n, npdu);
        }
    }

    private void networkMessageFromVirtual(Npdu n, byte[] npdu, byte[] source, boolean broadcast) {
        try {
            ByteReader r = new ByteReader(npdu, n.payloadOffset(), n.payloadLength());
            switch (n.messageType()) {
                case Npdu.WHO_IS_ROUTER_TO_NETWORK -> {
                    int asked = r.remaining() >= 2 ? r.u16() : -1;
                    List<Integer> nets = new ArrayList<>();
                    if (asked < 0 || asked == host.realNetwork()) {
                        nets.add(host.realNetwork());
                    }
                    for (Route route : routes()) {
                        if (!route.busy() && (asked < 0 || asked == route.network())) {
                            nets.add(route.network());
                        }
                    }
                    if (!nets.isEmpty() && virtualAnswers.tryAcquire()) {
                        sendVirtual(null, iAmRouter(nets));
                    }
                }
                case Npdu.WHAT_IS_NETWORK_NUMBER -> {
                    if (virtualAnswers.tryAcquire()) {
                        sendVirtual(null, networkNumberIs(virtualNumber));
                    }
                }
                case Npdu.INITIALIZE_ROUTING_TABLE -> {
                    if (virtualAnswers.tryAcquire()) {
                        sendVirtual(source, networkMessage(Npdu.INITIALIZE_ROUTING_TABLE_ACK, table()));
                    }
                }
                default -> {
                    if (n.messageType() >= Npdu.FIRST_RESERVED_MESSAGE_TYPE && !broadcast) {
                        rejectVirtual(source, n, REJECT_UNKNOWN_TYPE, 0, false);
                    }
                }
            }
        } catch (DecodeException e) {
            host.discarded(BACnetAddress.link(source), "malformed network message from a device of virtual network "
                    + virtualNumber);
        }
    }

    // ---- the gateway node's own application ---------------------------------------------------------------------

    /**
     * A frame that the gateway node's own application sends to the virtual network (DNET = the virtual network, or
     * a global broadcast): it arrives there as from the router's station, without SNET, so the answers come back to
     * the router and to the node.
     */
    void fromGateway(byte[] datagram, boolean broadcast) throws IOException {
        Npdu n;
        try {
            n = NpduCodec.decode(new ByteReader(datagram, 4, datagram.length - 4));
        } catch (DecodeException e) {
            throw new IOException("malformed frame of the node's own application", e);
        }
        if (!n.hasDestination()) {
            return;
        }
        int dnet = n.destinationNet();
        byte[] out = dnet == Npdu.GLOBAL_BROADCAST
                ? encode(n, datagram, Npdu.GLOBAL_BROADCAST, new byte[0], -1, null, 255)
                : encode(n, datagram, -1, null, -1, null, 0);
        if (out.length == 0) {
            throw new IOException("NPDU longer than " + MAX_NPDU + " octets");
        }
        byte[] dadr = n.destinationMac();
        if (!toVirtual(out, dnet == Npdu.GLOBAL_BROADCAST || dadr.length == 0 ? null : dadr,
                whoIsRange(n, datagram))) {
            host.discarded(null, noDevice(dadr));
        }
    }

    // ---- table --------------------------------------------------------------------------------------------------

    private void learn(int net, BACnetAddress via, boolean announced) {
        if (net == host.realNetwork() || net == virtualNumber || net == 0 || net == Npdu.GLOBAL_BROADCAST
                || via.isRemote()) {
            return; // a directly connected network never moves
        }
        synchronized (learned) {
            Route old = learned.get(net);
            if (old == null && learned.size() >= MAX_LEARNED) {
                return;
            }
            if (old == null || announced || !old.nextHop().equals(via)) {
                learned.put(net, new Route(net, via, old != null && old.nextHop().equals(via) && old.busy()));
            }
        }
    }

    private Route route(int net) {
        synchronized (learned) {
            return learned.get(net);
        }
    }

    private void busy(BACnetAddress router, List<Integer> nets, boolean busy) {
        synchronized (learned) {
            for (Route r : List.copyOf(learned.values())) {
                if (r.nextHop().equals(router) && (nets.isEmpty() || nets.contains(r.network()))) {
                    learned.put(r.network(), new Route(r.network(), r.nextHop(), busy));
                }
            }
        }
    }

    private static List<Integer> networks(ByteReader r) throws DecodeException {
        List<Integer> nets = new ArrayList<>();
        while (r.remaining() >= 2 && nets.size() < NetworkLayer.MAX_NETWORKS) {
            nets.add(r.u16());
        }
        return nets;
    }

    /** Initialize-Routing-Table-Ack payload: the two directly connected networks, ports 1 and 2, no port info. */
    private byte[] table() {
        int real = host.realNetwork();
        return new byte[] {2, (byte) (real >> 8), (byte) real, REAL_PORT, 0,
                (byte) (virtualNumber >> 8), (byte) virtualNumber, VIRTUAL_PORT, 0};
    }

    // ---- sending ------------------------------------------------------------------------------------------------

    /** Delivers an NPDU from the virtual network to the gateway node itself, with SNET = the virtual network. */
    private void local(Npdu n, byte[] npdu, int dnet, byte[] source, boolean broadcast) {
        byte[] out = encode(n, npdu, dnet, dnet < 0 ? null : new byte[0], virtualNumber, source,
                dnet < 0 ? 0 : Math.max(1, n.hopCount()));
        if (out.length > 0) {
            host.deliverLocal(out, broadcast);
        }
    }

    /**
     * Sends to port 2: broadcast when {@code dadr} is {@code null}. A frame that a full queue drops is counted by the
     * network.
     *
     * @return {@code false} when no station has the MAC {@code dadr}
     */
    private boolean toVirtual(byte[] npdu, byte[] dadr, IntPredicate instances) {
        DefaultVirtualNetwork.Station s = station;
        boolean found = true;
        if (s != null) {
            if (dadr == null) {
                network.broadcast(s, npdu, 0, npdu.length, instances);
            } else if (network.has(dadr)) {
                network.unicast(s, dadr, npdu, 0, npdu.length);
            } else {
                found = false;
            }
        }
        Arrays.fill(npdu, (byte) 0);
        return found;
    }

    private String noDevice(byte[] dadr) {
        return "no device with MAC " + HexFormat.of().formatHex(dadr) + " on virtual network " + virtualNumber;
    }

    /** Sends to port 1; an I-Am or I-Have waits for the budget of the virtual network. */
    private void toReal(byte[] npdu, BACnetAddress to, Npdu header, byte[] received) {
        if (!header.isNetworkMessage() && isAnswerToDiscovery(received, header.payloadOffset(),
                header.payloadLength())) {
            synchronized (paced) {
                if (paced.size() < pacedCapacity) {
                    paced.add(new Paced(npdu, to));
                    return;
                }
                pacedDropped++;
            }
            network.dropped();
            Arrays.fill(npdu, (byte) 0);
            host.discarded(to, "the I-Am queue of virtual network " + virtualNumber + " is full");
            return;
        }
        transmit(npdu, to);
    }

    /** Spends the I-Am budget: never more than the rate over any period of the pacing step. */
    private void tick() {
        List<Paced> due = new ArrayList<>();
        synchronized (paced) {
            long now = System.nanoTime();
            credit = Math.min(Math.max(1.0, iAmPerSecond * PACING_PERIOD_MS / 1000.0),
                    credit + (now - lastTick) * iAmPerSecond / 1e9);
            lastTick = now;
            while (credit >= 1 && !paced.isEmpty()) {
                due.add(paced.poll());
                credit -= 1;
            }
            if (paced.isEmpty() && credit > 1) {
                credit = 1;
            }
        }
        due.forEach(p -> transmit(p.npdu(), p.to()));
    }

    private void transmit(byte[] npdu, BACnetAddress to) {
        Link link = host.realLink();
        try {
            if (link == null) {
                return;
            }
            byte[] datagram = BvlcCodec.wrap(to == null ? Bvlc.ORIGINAL_BROADCAST_NPDU : Bvlc.ORIGINAL_UNICAST_NPDU,
                    npdu);
            try {
                if (to == null) {
                    link.broadcast(datagram);
                } else {
                    link.send(datagram, to);
                }
            } finally {
                Arrays.fill(datagram, (byte) 0);
            }
        } catch (IOException | RuntimeException e) {
            host.sendFailed(to, "send on network " + host.realNetwork() + " failed: " + e.getClass().getSimpleName());
        } finally {
            Arrays.fill(npdu, (byte) 0);
        }
    }

    /** A local network message on port 1: broadcast, or unicast to {@code to}. */
    private void sendReal(BACnetAddress to, byte[] npdu) {
        transmit(npdu, to);
    }

    /** A local network message on port 2: broadcast, or unicast to the station {@code mac}. */
    private void sendVirtual(byte[] mac, byte[] npdu) {
        toVirtual(npdu, mac, i -> true);
    }

    /**
     * Reject-Message-To-Network to the originator of {@code n} received on port 1: to {@code origin}, through it when
     * the message carried SNET/SADR. Not to a broadcast.
     */
    private void reject(int port, BACnetAddress origin, Npdu n, int reason, int dnet, boolean broadcast) {
        if (broadcast || !realAnswers.tryAcquire()) {
            return;
        }
        answer(port, origin, n, Npdu.REJECT_MESSAGE_TO_NETWORK,
                new byte[] {(byte) reason, (byte) (dnet >> 8), (byte) dnet});
    }

    private void answer(int port, BACnetAddress origin, Npdu n, int type, byte[] payload) {
        ByteWriter w = new ByteWriter(MAX_NPDU);
        if (n.hasSource()) {
            NpduCodec.encodeHeader(w, false, 0, n.sourceNet(), n.sourceMac(), -1, null, 255, type, 0);
        } else {
            NpduCodec.encodeHeader(w, false, 0, -1, null, -1, null, 0, type, 0);
        }
        w.bytes(payload);
        if (port == REAL_PORT) {
            sendReal(origin, w.toByteArray());
        }
    }

    private void rejectVirtual(byte[] source, Npdu n, int reason, int dnet, boolean broadcast) {
        if (broadcast || !virtualAnswers.tryAcquire()) {
            return;
        }
        sendVirtual(source, networkMessage(Npdu.REJECT_MESSAGE_TO_NETWORK,
                new byte[] {(byte) reason, (byte) (dnet >> 8), (byte) dnet}));
    }

    private static byte[] iAmRouter(List<Integer> nets) {
        byte[] payload = new byte[nets.size() * 2];
        for (int i = 0; i < nets.size(); i++) {
            payload[2 * i] = (byte) (nets.get(i) >> 8);
            payload[2 * i + 1] = nets.get(i).byteValue();
        }
        return networkMessage(Npdu.I_AM_ROUTER_TO_NETWORK, payload);
    }

    private static byte[] networkNumberIs(int number) {
        return networkMessage(Npdu.NETWORK_NUMBER_IS, new byte[] {(byte) (number >> 8), (byte) number, 1});
    }

    private static byte[] u16(int v) {
        return new byte[] {(byte) (v >> 8), (byte) v};
    }

    /** A local network message: NPDU only, without BVLC. */
    private static byte[] networkMessage(int type, byte[] payload) {
        ByteWriter w = new ByteWriter(MAX_NPDU);
        NpduCodec.encodeHeader(w, false, 0, -1, null, -1, null, 0, type, 0);
        w.bytes(payload);
        return w.toByteArray();
    }

    /**
     * The NPDU of {@code n} with a new header: DNET {@code dnet} (none when &lt; 0) and {@code dadr}, SNET
     * {@code snet} (none when &lt; 0) and {@code sadr}, hop count {@code hop}. Empty when it is longer than
     * {@value #MAX_NPDU} octets.
     */
    private static byte[] encode(Npdu n, byte[] data, int dnet, byte[] dadr, int snet, byte[] sadr, int hop) {
        ByteWriter w = new ByteWriter(MAX_NPDU);
        try {
            NpduCodec.encodeHeader(w, n.expectingReply(), n.priority(), dnet, dadr, snet, sadr, hop,
                    n.messageType(), n.vendorId());
            w.bytes(data, n.payloadOffset(), n.payloadLength());
        } catch (EncodeException | IllegalArgumentException e) {
            w.wipe();
            return new byte[0];
        }
        byte[] out = w.toByteArray();
        w.wipe();
        return out;
    }

    // ---- APDU checks --------------------------------------------------------------------------------------------

    /** Whether the APDU is an I-Am or an I-Have (unconfirmed request, service 0 or 1). */
    private static boolean isAnswerToDiscovery(byte[] data, int offset, int length) {
        return length >= 2 && (data[offset] & 0xF0) == 0x10 && (data[offset + 1] == 0 || data[offset + 1] == 1);
    }

    private static IntPredicate whoIsRange(Npdu n, byte[] data) {
        return n.isNetworkMessage() ? i -> true : whoIsApdu(data, n.payloadOffset(), n.payloadLength());
    }

    /**
     * For a frame (BVLC header of {@code offset} octets, then the NPDU): the device instances that a Who-Is in it
     * asks for; every instance for any other frame.
     */
    static IntPredicate whoIsRange(byte[] frame, int offset, int length) {
        try {
            Npdu n = NpduCodec.decode(new ByteReader(frame, offset, length));
            return whoIsRange(n, frame);
        } catch (DecodeException e) {
            return i -> true;
        }
    }

    /** The instance range of a Who-Is APDU (both limits, context tags 0 and 1), or every instance. */
    private static IntPredicate whoIsApdu(byte[] data, int offset, int length) {
        if (length < 2 || (data[offset] & 0xF0) != 0x10 || data[offset + 1] != 8 || length == 2) {
            return i -> true;
        }
        int[] limits = new int[2];
        int p = offset + 2;
        int end = offset + length;
        for (int tag = 0; tag < 2; tag++) {
            if (p >= end) {
                return i -> true;
            }
            int t = data[p] & 0xFF;
            int len = t & 0x07;
            if ((t >> 4) != tag || (t & 0x08) == 0 || len < 1 || len > 4 || p + 1 + len > end) {
                return i -> true;
            }
            int v = 0;
            for (int k = 0; k < len; k++) {
                v = (v << 8) | (data[p + 1 + k] & 0xFF);
            }
            limits[tag] = v;
            p += 1 + len;
        }
        int low = limits[0];
        int high = limits[1];
        return i -> i >= low && i <= high;
    }
}
