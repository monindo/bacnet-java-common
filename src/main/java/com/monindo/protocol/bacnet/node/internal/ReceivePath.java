package com.monindo.protocol.bacnet.node.internal;

import com.monindo.protocol.bacnet.BACnetAddress;
import com.monindo.protocol.bacnet.apdu.Apdu;
import com.monindo.protocol.bacnet.apdu.ApduCodec;
import com.monindo.protocol.bacnet.apdu.ServiceChoice;
import com.monindo.protocol.bacnet.codec.ByteReader;
import com.monindo.protocol.bacnet.codec.DecodeException;
import com.monindo.protocol.bacnet.diagnostics.DiagnosticEvent.Kind;
import com.monindo.protocol.bacnet.network.Npdu;
import com.monindo.protocol.bacnet.network.NpduCodec;
import com.monindo.protocol.bacnet.support.FrameRedaction;
import com.monindo.protocol.bacnet.transport.Bvlc;
import com.monindo.protocol.bacnet.transport.BvlcCodec;
import com.monindo.protocol.bacnet.tsm.TransactionManager;
import java.net.InetSocketAddress;
import java.util.Arrays;

/**
 * The receive path of a node, shared by the client and the server: peer filter, BVLC, NPDU, APDU, then the role it is
 * for. Runs on the receive threads and never blocks them. Every datagram is overwritten once handled.
 */
final class ReceivePath {

    /** What the receive path reads of its node at each datagram. */
    interface Node {
        /** The server role, or {@code null}. */
        ServerRole server();

        /** The client role, or {@code null}. */
        NodeRole client();

        /** The role that answers for the node as a whole. */
        NodeRole primary();

        /** Whether DeviceCommunicationControl disabled communication. */
        boolean disabled();

        /** The local UDP address, or {@code null}. */
        InetSocketAddress boundAddress();

        /** The IP endpoint that sent a request, or {@code null}. */
        InetSocketAddress requesterAddress(BACnetAddress peer);

        /** The detail of a diagnostic event, with an anomaly report when the node makes them. */
        String reported(Kind kind, BACnetAddress peer, String detail, RuntimeException unexpected);
    }

    /** The parts of the node that stay the same for its life; {@code foreign} to {@code responder} can be null. */
    record Parts(NodeSettings settings, ForeignRegistration foreign, Bbmd bbmd, Router router,
                 boolean applicationLink, boolean virtual, NetworkLayer network, Responder responder,
                 BvlcRequests management, TransactionManager transactions, RepeatGate repeats, FrameReports reports) {
    }

    private final Node node;
    private final ForeignRegistration foreign;
    private final Bbmd bbmd;
    private final Router router;
    private final boolean applicationLink;
    private final boolean virtual;
    private final NetworkLayer network;
    private final Responder responder;
    private final BvlcRequests management;
    private final TransactionManager transactions;
    private final RepeatGate repeats;
    private final FrameReports reports;

    /** The data-link names of an anomaly report, worked out once: not at each datagram. */
    private final String udpDataLink;
    private final String framedDataLink;

    ReceivePath(Node node, Parts parts) {
        this.node = node;
        this.foreign = parts.foreign();
        this.bbmd = parts.bbmd();
        this.router = parts.router();
        this.applicationLink = parts.applicationLink();
        this.virtual = parts.virtual();
        this.network = parts.network();
        this.responder = parts.responder();
        this.management = parts.management();
        this.transactions = parts.transactions();
        this.repeats = parts.repeats();
        this.reports = parts.reports();
        this.udpDataLink = parts.settings().ipv6() ? "bip6" : "bip";
        this.framedDataLink = parts.settings().secureConnect() != null ? "sc" : "application";
    }

    /** Handles one UDP datagram on a receive thread. Never throws. */
    void onDatagram(byte[] data, int length, InetSocketAddress udpSource) {
        ServerRole s = node.server();
        // What the BBMD of a foreign device relays or answers is not a request of the BBMD itself: the server's peer
        // filter applies to the originator of a Forwarded-NPDU, not to the BBMD.
        int function = length > 1 ? data[1] & 0xFF : -1;
        boolean relayed = foreign != null && foreign.isBbmd(udpSource)
                && (function == Bvlc.FORWARDED_NPDU || function == Bvlc.RESULT);
        boolean served = relayed || s == null || s.peerAllowed(udpSource);
        if (!served && node.client() == null && bbmd == null && router == null) {
            s.datagramReceived();
            // not decoded: only a unicast is reported, a broadcast is counted
            refusePeer(s, BACnetAddress.ip(udpSource), function == Bvlc.ORIGINAL_UNICAST_NPDU);
            Arrays.fill(data, (byte) 0);
            return;
        }
        handle(data, length, BACnetAddress.ip(udpSource), served, true);
    }

    /**
     * Handles one BACnet/IP-framed datagram from a link that is not UDP, from {@code linkSource} (the BACnet/SC peer
     * whose NPDU the link re-framed). Never throws.
     */
    void onFrame(byte[] data, int length, BACnetAddress linkSource) {
        handle(data, length, linkSource, true, false, false);
    }

    /** The router delivers an NPDU of its virtual network to the node itself. */
    void deliverRouted(byte[] datagram, BACnetAddress routerAddress) {
        handle(datagram, datagram.length, routerAddress, true, false, true);
    }

    private void handle(byte[] data, int length, BACnetAddress linkSource, boolean served, boolean udp) {
        handle(data, length, linkSource, served, udp, false);
    }

    /** {@code routed}: the router delivers an NPDU of its virtual network to the node itself. */
    private void handle(byte[] data, int length, BACnetAddress linkSource, boolean served, boolean udp,
                        boolean routed) {
        NodeRole s = node.server();
        NodeRole c = node.client();
        if (s != null) {
            s.datagramReceived();
        }
        if (c != null) {
            c.datagramReceived();
        }
        FrameReports.Received previous = reports.enter(data, length, FrameRedaction.Layer.BVLC,
                udp ? udpDataLink : framedDataLink);
        try {
            receive(data, length, linkSource, served, udp, routed);
        } catch (DecodeException e) {
            node.primary().drop(Kind.MALFORMED_DATAGRAM, linkSource, e.getMessage());
        } catch (RuntimeException e) {
            // Defensive: a decoder bug must not kill the receive thread. Fuzz tests keep this path unused.
            node.primary().drop(Kind.MALFORMED_DATAGRAM, linkSource, node.reported(Kind.MALFORMED_DATAGRAM, linkSource,
                    "unexpected " + e.getClass().getSimpleName(), e));
        } finally {
            reports.leave(previous);
            // The decoded APDU holds its own copies.
            Arrays.fill(data, (byte) 0);
        }
    }

    /** One BACnet/IPv6 datagram: the context of the link's own reports. */
    void receive6(Bip6Link six, byte[] data, int length, InetSocketAddress source) {
        FrameReports.Received previous = reports.enter(data, length, FrameRedaction.Layer.BVLC6, "bip6");
        try {
            six.receive(data, length, source);
        } finally {
            reports.leave(previous);
        }
    }

    private void receive(byte[] data, int length, BACnetAddress linkSource, boolean served, boolean udp,
                         boolean routed) throws DecodeException {
        Bvlc bvlc;
        try {
            bvlc = BvlcCodec.decode(data, length);
        } catch (BvlcCodec.LengthMismatch e) {
            node.primary().drop(Kind.BVLC_LENGTH_MISMATCH, linkSource, e.getMessage());
            return;
        }
        if (udp && managementAnswer(bvlc, data, length, linkSource.socketAddress())) {
            return;
        }
        if (udp && bbmd != null) {
            if (!bbmd.receive(bvlc, data, length, linkSource.socketAddress())) {
                return; // handled, or not to be processed
            }
        } else {
            int nak = bvlc.nakForNonBbmd();
            if (nak >= 0) {
                if (node.disabled() || !served) {
                    node.primary().datagramDropped(); // no answer while disabled or to a peer not served
                } else {
                    node.primary().bvlcNak(nak, linkSource);
                }
                return;
            }
        }
        if (!bvlc.carriesNpdu()) {
            return; // nothing left to do with a BVLC message without NPDU
        }
        BACnetAddress origin = linkSource;
        if (bvlc.function() == Bvlc.FORWARDED_NPDU) {
            if (foreign != null && udp && !foreign.isBbmd(linkSource.socketAddress())) {
                node.primary().drop(Kind.UNTRUSTED_FORWARD, linkSource, "Forwarded-NPDU not from the BBMD");
                return;
            }
            InetSocketAddress forwarded = bvlc.originator(); // answers go to the originator
            origin = BACnetAddress.ip(forwarded);
            InetSocketAddress local = node.boundAddress();
            if (local != null && forwarded.getPort() == local.getPort()
                    && forwarded.getAddress().equals(local.getAddress())) {
                node.primary().datagramDropped(); // our own broadcast, forwarded back by a BBMD
                return;
            }
            ServerRole s = node.server();
            if (udp && served && s != null && !s.peerAllowed(forwarded)) {
                if (node.client() == null) {
                    node.primary().datagramDropped(); // a broadcast forwarded by a BBMD: counted, not reported
                    return;
                }
                served = false;
            }
        }
        ByteReader r = new ByteReader(data, bvlc.npduOffset(), bvlc.npduLength());
        Npdu npdu = NpduCodec.decode(r);
        if (router != null && !routed) {
            // A data link does not say whether what it delivers was a broadcast.
            boolean broadcast = applicationLink || bvlc.function() != Bvlc.ORIGINAL_UNICAST_NPDU;
            if (!router.fromReal(npdu, data, origin, broadcast)) {
                return; // routed or discarded
            }
            if (npdu.isNetworkMessage()) {
                router.networkMessageFromReal(npdu, data, origin, broadcast); // also while communication is disabled
            }
        }
        if (npdu.isNetworkMessage()) {
            if (node.disabled()) {
                node.primary().datagramDropped();
                return;
            }
            // A data link does not say whether what it delivers was a broadcast.
            boolean broadcast = applicationLink || bvlc.function() != Bvlc.ORIGINAL_UNICAST_NPDU;
            network.receive(npdu, data, origin, broadcast, served);
            return;
        }
        if (npdu.hasDestination() && npdu.destinationNet() != Npdu.GLOBAL_BROADCAST) {
            return; // for a remote network: not ours to route
        }
        BACnetAddress source;
        try {
            source = npdu.hasSource()
                    ? BACnetAddress.remote(origin, npdu.sourceNet(), npdu.sourceMac())
                    : origin;
        } catch (IllegalArgumentException e) {
            throw new DecodeException("bad source address");
        }
        // a request that the peer filter refuses is reported when it came alone, not in a broadcast
        boolean unicast = !applicationLink && bvlc.function() == Bvlc.ORIGINAL_UNICAST_NPDU;
        ServerRole filtered = node.server();
        if (served && filtered != null && filtered.filtersPeers() && (source.isRemote() || virtual)) {
            // the peer filter decides on the original requester; a peer without one is refused
            InetSocketAddress requester = node.requesterAddress(source);
            if (requester == null || !filtered.peerAllowed(requester)) {
                if (node.client() == null) {
                    refusePeer(filtered, source, unicast && isRequest(data, npdu));
                    return;
                }
                served = false;
            }
        }
        Apdu apdu = ApduCodec.decode(r);
        if (node.disabled() && !isDeviceControl(apdu)) {
            // only DeviceCommunicationControl and ReinitializeDevice are processed.
            node.primary().datagramDropped();
            return;
        }
        // A link of the application does not say whether what it delivers was a broadcast.
        boolean broadcast = npdu.hasDestination() || !applicationLink && !unicast;
        if (broadcast && apdu instanceof Apdu.ConfirmedRequest) {
            // A confirmed request is for one device: one that arrives in a broadcast gets no answer.
            node.primary().datagramDropped();
            return;
        }
        Reach reach = npdu.hasDestination() ? Reach.GLOBAL_BROADCAST : unicast ? Reach.UNICAST : Reach.BROADCAST;
        dispatch(source, apdu, served, unicast, reach);
    }

    /**
     * Counts a datagram that the server's peer filter refuses. A request sent to this node alone, not a broadcast, an
     * announcement or an answer, is also reported: once per peer and minute.
     */
    private void refusePeer(NodeRole role, BACnetAddress peer, boolean request) {
        if (request && repeats.due(Kind.PEER_REFUSED + " " + peer, System.nanoTime())) {
            role.drop(Kind.PEER_REFUSED, peer, peerRefusal(peer));
        } else {
            role.datagramDropped();
        }
    }

    /** Why the peer filter refuses {@code peer}: the detail of the event. */
    private String peerRefusal(BACnetAddress peer) {
        if (!peer.isRemote() && !virtual) {
            return "address not allowed by the peer filter";
        }
        InetSocketAddress requester = node.requesterAddress(peer);
        if (requester != null) {
            return "requester " + requester.getAddress().getHostAddress() + ":" + requester.getPort()
                    + " not allowed by the peer filter";
        }
        return (peer.isRemote() ? "routed from network " + peer.network() + ": " : "")
                + "no requester address, so the peer filter refuses it";
    }

    /**
     * Whether the APDU of {@code npdu} is a request that a server answers or executes: a confirmed request, or an
     * unconfirmed request other than I-Am, I-Have and the notifications. Not a network message or an answer.
     */
    private static boolean isRequest(byte[] data, Npdu npdu) {
        if (npdu.isNetworkMessage() || npdu.payloadLength() < 2) {
            return false;
        }
        int at = npdu.payloadOffset();
        int type = (data[at] & 0xF0) >> 4;
        int service = data[at + 1] & 0xFF;
        boolean announcement = service == ServiceChoice.I_AM || service == ServiceChoice.I_HAVE
                || service == ServiceChoice.UNCONFIRMED_COV_NOTIFICATION
                || service == ServiceChoice.UNCONFIRMED_EVENT_NOTIFICATION;
        return type == 0 || (type == 1 && !announcement);
    }

    /** Whether the datagram is the answer to something this node sent to a BBMD. */
    private boolean managementAnswer(Bvlc bvlc, byte[] data, int length, InetSocketAddress source) {
        switch (bvlc.function()) {
            case Bvlc.RESULT -> {
                boolean registration = foreign != null && foreign.awaiting(source, bvlc.resultCode());
                if (registration || !management.onResult(source, bvlc.resultCode())) {
                    if (foreign != null) {
                        foreign.onResult(source, bvlc.resultCode());
                    }
                }
                return true;
            }
            case Bvlc.READ_BDT_ACK, Bvlc.READ_FDT_ACK -> {
                management.onAck(source, bvlc.function(), data, length);
                return true;
            }
            default -> {
                return false;
            }
        }
    }

    private static boolean isDeviceControl(Apdu apdu) {
        return apdu instanceof Apdu.ConfirmedRequest c && !c.segmented()
                && (c.serviceChoice() == ServiceChoice.DEVICE_COMMUNICATION_CONTROL
                || c.serviceChoice() == ServiceChoice.REINITIALIZE_DEVICE);
    }

    /**
     * Routes one APDU. {@code served} is false when the server's peer filter refused the peer; {@code unicast} says
     * whether a request that it refuses is reported.
     */
    private void dispatch(BACnetAddress source, Apdu apdu, boolean served, boolean unicast, Reach reach) {
        ServerRole s = node.server();
        NodeRole c = node.client();
        switch (apdu) {
            case Apdu.ConfirmedRequest r -> {
                boolean notification = r.serviceChoice() == ServiceChoice.CONFIRMED_COV_NOTIFICATION
                        || r.serviceChoice() == ServiceChoice.CONFIRMED_EVENT_NOTIFICATION;
                if (c != null && r.serviceChoice() == ServiceChoice.CONFIRMED_EVENT_NOTIFICATION
                        && s != null && served && s.takesEventNotifications()) {
                    s.confirmedRequest(source, r); // the server answers, also a segmented one
                    if (!r.segmented()) {
                        c.unconfirmedRequest(source, new Apdu.UnconfirmedRequest(
                                ServiceChoice.UNCONFIRMED_EVENT_NOTIFICATION, r.parameters()));
                    }
                } else if (c != null && notification) {
                    c.confirmedRequest(source, r);
                } else if (s != null) {
                    if (served) {
                        s.confirmedRequest(source, r);
                    } else {
                        refusePeer(s, source, unicast);
                    }
                } else if (responder != null && (c == null || Responder.executes(r))) {
                    responder.confirmed(source, r);
                } else if (c != null) {
                    c.confirmedRequest(source, r);
                }
            }
            case Apdu.UnconfirmedRequest r -> {
                boolean forClient = r.serviceChoice() == ServiceChoice.I_AM
                        || r.serviceChoice() == ServiceChoice.I_HAVE
                        || r.serviceChoice() == ServiceChoice.UNCONFIRMED_COV_NOTIFICATION
                        || r.serviceChoice() == ServiceChoice.UNCONFIRMED_EVENT_NOTIFICATION;
                boolean discovery = r.serviceChoice() == ServiceChoice.WHO_IS
                        || r.serviceChoice() == ServiceChoice.WHO_HAS;
                if (c != null && forClient) {
                    if (s != null && served && (r.serviceChoice() == ServiceChoice.I_AM
                            || r.serviceChoice() == ServiceChoice.UNCONFIRMED_EVENT_NOTIFICATION
                            && s.takesEventNotifications())) {
                        // both roles look for the addresses of devices, and both can receive events
                        s.unconfirmedRequest(source, r, reach);
                    }
                    c.unconfirmedRequest(source, r);
                } else if (s != null) {
                    if (served) {
                        s.unconfirmedRequest(source, r, reach);
                    } else {
                        refusePeer(s, source, unicast && !forClient);
                    }
                } else if (responder != null && discovery) {
                    responder.unconfirmed(source, r);
                } else if (c != null) {
                    c.unconfirmedRequest(source, r);
                }
            }
            case Apdu.SegmentAck a when !a.fromServer() && s != null -> {
                if (served) {
                    s.segmentAck(source, a);
                }
            }
            case Apdu.Abort a when !a.fromServer() && s != null -> {
                if (served) {
                    s.requesterAbort(source, a.invokeId());
                }
            }
            default -> {
                // An answer to a request of ours. Without a client only served peers get through (above).
                if (served || c != null) {
                    transactions.onResponse(source, apdu);
                }
            }
        }
    }
}
