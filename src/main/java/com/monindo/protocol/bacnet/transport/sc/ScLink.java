package com.monindo.protocol.bacnet.transport.sc;

import com.monindo.protocol.bacnet.BACnetAddress;
import com.monindo.protocol.bacnet.ErrorClass;
import com.monindo.protocol.bacnet.ErrorCode;
import com.monindo.protocol.bacnet.transport.Bvlc;
import com.monindo.protocol.bacnet.transport.BvlcCodec;
import com.monindo.protocol.bacnet.transport.Link;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.InstantSource;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadFactory;

/**
 * A {@link Link} over a BACnet/SC hub connection. Datagrams are built as BACnet/IP frames (BVLC function 0x0A unicast,
 * 0x0B broadcast): they are turned into Encapsulated-NPDU to the peer's VMAC, or to the broadcast VMAC, and the
 * Encapsulated-NPDUs received are handed up as BACnet/IP-framed datagrams from the originating VMAC. The node answers
 * Advertisement-Solicitation.
 *
 * <p>Direct connections (Annex AB.4) are off unless the settings turn them on. A node set to initiate sends a unicast
 * over the direct connection to its peer while one is up and through the hub otherwise; broadcasts always use the hub.
 * A node that accepts direct connections (the server sets this up) answers Address-Resolution with its URIs; any other
 * node refuses it with NAK OPTIONAL_FUNCTIONALITY_NOT_SUPPORTED.
 */
public final class ScLink implements Link, HubConnector.Listener {

    /** Receives each NPDU re-framed as a BACnet/IP datagram. Called on a connection thread. */
    @FunctionalInterface
    public interface Receiver {
        void onFrame(byte[] datagram, int length, BACnetAddress source);
    }

    /** Receives events of the link. */
    public interface Events {
        /** A connection attempt or connection failed; {@code errorCode} is -1 when none applies. */
        void onFailure(int errorCode, String detail);

        /** The hub connection status changed: 0 none, 1 primary, 2 failover. */
        void onHubStatus(int status);

        /** A message was dropped (wrong destination, no originating VMAC, ...). */
        void onDropped(String why);
    }

    private final ScSettings settings;
    private final Receiver receiver;
    private final Events events;
    private final HubConnector connector;
    private final DirectConnector direct;

    public ScLink(ScSettings settings, Receiver receiver, Events events, ThreadFactory threadFactory,
                  ScheduledExecutorService scheduler) {
        this(settings, receiver, events, threadFactory, scheduler, InstantSource.system());
    }

    /** As above with the wall clock that stamps the connection status (tests inject a fixed one). */
    public ScLink(ScSettings settings, Receiver receiver, Events events, ThreadFactory threadFactory,
                  ScheduledExecutorService scheduler, InstantSource wallClock) {
        this.settings = Objects.requireNonNull(settings, "settings");
        this.receiver = Objects.requireNonNull(receiver, "receiver");
        this.events = Objects.requireNonNull(events, "events");
        this.connector = new HubConnector(settings, this, threadFactory, scheduler, wallClock);
        this.direct = new DirectConnector(settings, connector, directListener, threadFactory, scheduler,
                System::nanoTime, wallClock);
    }

    /** Status of the primary hub connection (BACnetSCHubConnection). */
    public ScConnectionStatus primaryHubStatus() {
        return connector.primaryStatus();
    }

    /** Status of the failover hub connection, {@code null} when no failover hub is configured. */
    public ScConnectionStatus failoverHubStatus() {
        return connector.failoverStatus();
    }

    /** Status of the direct connections: live ones first, then recent ended ones and failed dials. */
    public List<ScPeerStatus> directConnectionStatus() {
        return direct.connectionStatus();
    }

    /** Failed connection requests of the direct-connection acceptor. */
    public ScFailedRequests directFailedRequests() {
        return direct.failedRequests();
    }

    /** The node switch: where a listener hands the direct connections it accepted. */
    public DirectConnector direct() {
        return direct;
    }

    /** Starts connecting to the hub; returns at once. */
    public ScLink start() {
        connector.start();
        return this;
    }

    /** The node's VMAC. */
    public byte[] vmac() {
        return connector.vmac();
    }

    /** 0 no hub connection, 1 primary, 2 failover. */
    public int hubStatus() {
        return connector.hubStatus();
    }

    // ---- Link ---------------------------------------------------------------------------------------------------

    @Override
    public void send(byte[] datagram, BACnetAddress destination) throws IOException {
        if (!destination.isSecureConnect()) {
            throw new ScTransportException(-1, "not a BACnet/SC address: " + destination);
        }
        transmit(datagram, destination.vmac(), false);
    }

    @Override
    public void broadcast(byte[] datagram) throws IOException {
        transmit(datagram, ScMessage.BROADCAST, true);
    }

    private void transmit(byte[] datagram, byte[] destination, boolean broadcast) throws IOException {
        if (datagram.length < 5 || (datagram[0] & 0xFF) != Bvlc.TYPE_BIP) {
            throw new ScTransportException(-1, "not a BACnet/IP-framed datagram");
        }
        int function = datagram[1] & 0xFF;
        boolean wantBroadcast = function == Bvlc.ORIGINAL_BROADCAST_NPDU;
        if (!wantBroadcast && function != Bvlc.ORIGINAL_UNICAST_NPDU) {
            throw new ScTransportException(-1, "BVLC function " + function + " has no BACnet/SC equivalent");
        }
        if (wantBroadcast != broadcast) {
            throw new ScTransportException(-1, "unicast/broadcast mismatch");
        }
        byte[] npdu = Arrays.copyOfRange(datagram, 4, datagram.length);
        try {
            if (!broadcast && direct.trySend(destination, npdu)) {
                return; // a direct connection to the peer is up
            }
            int max = connector.peerMaxNpdu();
            if (max > 0 && npdu.length > max) {
                throw new ScTransportException(-1, "NPDU of " + npdu.length + " octets exceeds the hub's maximum " + max);
            }
            connector.send(ScMessage.of(ScMessage.ENCAPSULATED_NPDU, connector.nextMessageId(), null, destination,
                    npdu));
            if (!broadcast) {
                direct.noteUnicast(destination); // may start a direct connection; this message already went by the hub
            }
        } finally {
            Arrays.fill(npdu, (byte) 0);
        }
    }

    @Override
    public void close() {
        direct.close();
        connector.close();
    }

    // ---- HubConnector.Listener ----------------------------------------------------------------------------------

    @Override
    public void onHubStatus(int status) {
        events.onHubStatus(status);
    }

    @Override
    public void onFailure(int errorCode, String detail) {
        events.onFailure(errorCode, detail);
    }

    @Override
    public void onMessage(ScMessage m) {
        byte[] own = connector.vmac();
        byte[] destination = m.destination();
        boolean broadcast = m.isBroadcast();
        if (destination != null && !broadcast && !Arrays.equals(destination, own)) {
            events.onDropped("destination VMAC is not ours");
            return;
        }
        switch (m.function()) {
            case ScMessage.ENCAPSULATED_NPDU -> {
                byte[] origin = m.originating();
                if (origin == null) {
                    events.onDropped("Encapsulated-NPDU without originating VMAC");
                    return;
                }
                deliver(m, origin, broadcast);
            }
            case ScMessage.ADVERTISEMENT_SOLICITATION -> {
                if (!broadcast) {
                    answerAdvertisement(m, viaHub, m.originating());
                }
            }
            case ScMessage.ADDRESS_RESOLUTION -> {
                if (!broadcast) {
                    answerAddressResolution(m, viaHub, m.originating());
                }
            }
            case ScMessage.PROPRIETARY_MESSAGE -> {
                if (!broadcast) {
                    nak(m, ErrorCode.BVLC_PROPRIETARY_FUNCTION_UNKNOWN, viaHub, m.originating());
                }
            }
            case ScMessage.ADDRESS_RESOLUTION_ACK -> direct.onResolved(m.originating(), m.messageId(),
                    ScCodec.uris(m));
            case ScMessage.BVLC_RESULT -> {
                ScCodec.Result r = ScCodec.result(m);
                if (r.nak() && r.resultFor() == ScMessage.ADDRESS_RESOLUTION) {
                    direct.onResolutionRefused(m.originating(), m.messageId());
                }
            }
            case ScMessage.ADVERTISEMENT -> {
                // nothing to learn: a peer's advertisement is not used
            }
            default -> events.onDropped("function " + m.function() + " not handled by a node");
        }
    }

    /** Hands an Encapsulated-NPDU up as a BACnet/IP-framed datagram from {@code origin}. */
    private void deliver(ScMessage m, byte[] origin, boolean broadcast) {
        byte[] npdu = m.payload();
        byte[] datagram = BvlcCodec.wrap(broadcast ? Bvlc.ORIGINAL_BROADCAST_NPDU : Bvlc.ORIGINAL_UNICAST_NPDU, npdu);
        Arrays.fill(npdu, (byte) 0);
        try {
            receiver.onFrame(datagram, datagram.length, BACnetAddress.sc(origin));
        } finally {
            Arrays.fill(datagram, (byte) 0);
        }
    }

    private void answerAdvertisement(ScMessage request, Sink sink, byte[] to) {
        answer(sink, request, ScMessage.ADVERTISEMENT, new ScCodec.Advertisement(connector.hubStatus(),
                direct.accepting(), settings.maxBvlc(), settings.maxNpdu()).encode(), true, to);
    }

    /** A node that accepts direct connections lists its URIs (AB.3.3); any other refuses. */
    private void answerAddressResolution(ScMessage request, Sink sink, byte[] to) {
        if (!direct.accepting()) {
            nak(request, ErrorCode.OPTIONAL_FUNCTIONALITY_NOT_SUPPORTED, sink, to);
            return;
        }
        StringBuilder uris = new StringBuilder();
        for (java.net.URI u : direct.acceptUris()) {
            if (uris.length() > 0) {
                uris.append(' ');
            }
            uris.append(u);
        }
        answer(sink, request, ScMessage.ADDRESS_RESOLUTION_ACK, uris.toString().getBytes(StandardCharsets.UTF_8), false,
                to);
    }

    private void nak(ScMessage request, ErrorCode code, Sink sink, byte[] to) {
        ScCodec.Result r = new ScCodec.Result(request.function(), true, 0, (int) ErrorClass.COMMUNICATION.value(),
                (int) code.value(), "");
        answer(sink, request, ScMessage.BVLC_RESULT, r.encode(), false, to);
    }

    /** Where an answer goes: back through the hub, or on the direct connection the request came from. */
    @FunctionalInterface
    private interface Sink {
        void send(ScMessage message) throws IOException;
    }

    private final Sink viaHub = this::sendViaHub;

    private void sendViaHub(ScMessage message) throws IOException {
        connector.send(message);
    }

    /** Sends {@code function} to {@code to} (the originator of {@code request}; {@code null} on a direct connection). */
    private void answer(Sink sink, ScMessage request, int function, byte[] payload, boolean freshId, byte[] to) {
        try {
            sink.send(ScMessage.of(function, freshId ? connector.nextMessageId() : request.messageId(), null, to,
                    payload));
        } catch (IOException e) {
            events.onDropped("answer not sent: " + ScErrors.describe(e));
        }
    }

    // ---- DirectConnector.Listener -------------------------------------------------------------------------------

    private final DirectConnector.Listener directListener = new DirectConnector.Listener() {
        @Override
        public void onDirectMessage(byte[] peerVmac, ScMessage m, DirectConnector.Reply reply) {
            Sink sink = reply::send;
            switch (m.function()) {
                case ScMessage.ENCAPSULATED_NPDU -> {
                    if (m.isBroadcast() || m.destination() != null) {
                        // only unicast with both VMAC fields absent goes over a direct connection
                        events.onDropped("broadcast or addressed message on a direct connection");
                        return;
                    }
                    deliver(m, peerVmac, false);
                }
                case ScMessage.ADVERTISEMENT_SOLICITATION -> answerAdvertisement(m, sink, null);
                case ScMessage.ADDRESS_RESOLUTION -> answerAddressResolution(m, sink, null);
                case ScMessage.PROPRIETARY_MESSAGE -> nak(m, ErrorCode.BVLC_PROPRIETARY_FUNCTION_UNKNOWN, sink, null);
                default -> events.onDropped("function " + m.function() + " ignored on a direct connection");
            }
        }

        @Override
        public void onFailure(int errorCode, String detail) {
            events.onFailure(errorCode, detail);
        }
    };
}
