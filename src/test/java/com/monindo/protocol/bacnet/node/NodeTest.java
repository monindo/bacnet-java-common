package com.monindo.protocol.bacnet.node;

import com.monindo.protocol.bacnet.apdu.DiscoveryCodec;
import com.monindo.protocol.bacnet.apdu.PropertyCodec;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.monindo.protocol.bacnet.BACnetAddress;
import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.CommunicationState;
import com.monindo.protocol.bacnet.DeviceIdentifier;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.ObjectType;
import com.monindo.protocol.bacnet.PropertyIdentifier;
import com.monindo.protocol.bacnet.PropertyReference;
import com.monindo.protocol.bacnet.Segmentation;
import com.monindo.protocol.bacnet.apdu.Apdu;
import com.monindo.protocol.bacnet.apdu.ApduCodec;
import com.monindo.protocol.bacnet.apdu.ServiceChoice;
import com.monindo.protocol.bacnet.codec.ByteReader;
import com.monindo.protocol.bacnet.codec.DecodeException;
import com.monindo.protocol.bacnet.codec.DecodeLimits;
import com.monindo.protocol.bacnet.kb.Requirement;
import com.monindo.protocol.bacnet.network.Npdu;
import com.monindo.protocol.bacnet.network.NpduCodec;
import com.monindo.protocol.bacnet.node.internal.DefaultBACnetNode;
import com.monindo.protocol.bacnet.node.internal.NodeRole;
import com.monindo.protocol.bacnet.node.internal.Reach;
import com.monindo.protocol.bacnet.node.internal.ServerRole;
import com.monindo.protocol.bacnet.support.AnomalyReports;
import com.monindo.protocol.bacnet.transport.Bvlc;
import com.monindo.protocol.bacnet.transport.BvlcCodec;
import com.monindo.protocol.bacnet.tsm.Frames;
import com.monindo.protocol.bacnet.tsm.TransactionManager;
import com.monindo.protocol.bacnet.tsm.TsmEvents;
import com.monindo.protocol.bacnet.SecureConnect;
import com.monindo.protocol.bacnet.BACnetTransportException;
import com.monindo.protocol.bacnet.node.internal.LinkOpener;
import com.monindo.protocol.bacnet.sctest.TestPki;
import com.monindo.protocol.bacnet.sctest.TestScHub;
import com.monindo.protocol.bacnet.transport.sc.ScSettings;
import com.monindo.protocol.bacnet.transport.sc.ScTls;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.SocketTimeoutException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.net.URI;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** One node: its lifecycle, the answers it gives without a server, and which role gets what. */
class NodeTest {

    private static final int INSTANCE = 77;
    private static final ObjectIdentifier SELF = ObjectIdentifier.of(ObjectType.DEVICE, INSTANCE);
    private static final DecodeLimits LIMITS = new DecodeLimits(32, 10_000);

    private DatagramSocket peer;
    private DefaultBACnetNode node;

    @BeforeEach
    void openPeer() throws Exception {
        peer = new DatagramSocket(0, InetAddress.getLoopbackAddress());
        peer.setSoTimeout(2_000);
    }

    @AfterEach
    void close() {
        if (node != null) {
            node.close();
        }
        peer.close();
    }

    private BACnetNode.Builder builder() {
        return BACnetNode.builder()
                .bindAddress(InetAddress.getLoopbackAddress())
                .port(0)
                .broadcastAddress(InetAddress.getLoopbackAddress())
                .broadcastPort(peer.getLocalPort())
                .apduTimeout(Duration.ofSeconds(5))
                .retries(0)
                .limits(NodeLimits.builder().maxRepliesPerSecond(1_000).build());
    }

    @Test
    void diagnosticEventsDroppedByTheRateLimitAreCounted() throws Exception {
        List<Object> delivered = new CopyOnWriteArrayList<>();
        start(builder().limits(NodeLimits.builder().maxDiagnosticEventsPerSecond(1).build())
                .diagnosticListener(delivered::add));
        assertThat(node.suppressedDiagnosticEvents()).isZero();
        for (int i = 0; i < 5; i++) {
            send(new byte[] {(byte) 0x81, 0x0A, 0x00, 0x20}); // announces more octets than it has
        }
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (delivered.size() + node.suppressedDiagnosticEvents() < 5 && System.nanoTime() < end) {
            Thread.sleep(10);
        }
        assertThat(delivered.size() + node.suppressedDiagnosticEvents()).isEqualTo(5);
        assertThat(node.suppressedDiagnosticEvents()).isPositive();
    }

    @Test
    void diagnosticEventsThatTheExecutorRefusesAreCounted() throws Exception {
        start(builder().callbackExecutor(task -> {
            throw new RejectedExecutionException("full");
        }));
        send(new byte[] {(byte) 0x81, 0x0A, 0x00, 0x20});
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (node.suppressedDiagnosticEvents() == 0 && System.nanoTime() < end) {
            Thread.sleep(10);
        }
        assertThat(node.suppressedDiagnosticEvents()).isEqualTo(1);
    }

    private BACnetNode.Builder identified() {
        return builder().device(INSTANCE, "node under test").vendor(999, "tests");
    }

    private void start(BACnetNode.Builder b) throws Exception {
        node = (DefaultBACnetNode) b.build();
        node.start();
    }

    private void send(byte[] datagram) throws Exception {
        peer.send(new DatagramPacket(datagram, datagram.length, node.localAddress().orElseThrow()));
    }

    private BACnetAddress nodeAddress() {
        return BACnetAddress.ip(node.localAddress().orElseThrow());
    }

    private void request(int invokeId, int service, byte[] parameters) throws Exception {
        send(Frames.unicast(nodeAddress(), true,
                new Apdu.ConfirmedRequest(false, false, false, 0, 5, invokeId, 0, 0, service, parameters)));
    }

    private void announce(int service, byte[] parameters) throws Exception {
        send(Frames.broadcast(false, new Apdu.UnconfirmedRequest(service, parameters)));
    }

    private Apdu receive() throws Exception {
        DatagramPacket p = new DatagramPacket(new byte[1600], 1600);
        peer.receive(p);
        return apdu(Arrays.copyOf(p.getData(), p.getLength()));
    }

    private static Apdu apdu(byte[] datagram) throws DecodeException {
        Bvlc bvlc = BvlcCodec.decode(datagram, datagram.length);
        Npdu npdu = NpduCodec.decode(new ByteReader(datagram, bvlc.npduOffset(), bvlc.npduLength()));
        return ApduCodec.decode(new ByteReader(datagram, npdu.payloadOffset(), npdu.payloadLength()));
    }

    private Apdu read(int invokeId, ObjectIdentifier object, PropertyReference reference) throws Exception {
        request(invokeId, ServiceChoice.READ_PROPERTY, PropertyCodec.encodeReadProperty(object, reference, 100));
        return receive();
    }

    private List<BACnetValue> value(PropertyIdentifier property) throws Exception {
        Apdu.ComplexAck ack = (Apdu.ComplexAck) read(1, SELF, PropertyReference.of(property));
        return PropertyCodec.decodeReadPropertyAck(ack.parameters(), LIMITS).values();
    }

    @Test
    void theBuilderChecksTheIdentity() {
        assertThatThrownBy(() -> builder().device(INSTANCE, "x").build()).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> builder().device(4_194_303, "x")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> builder().vendor(70_000, "x")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @Requirement("REQ-NODE-001")
    void startOpensOneSocketAndCloseEndsTheNode() throws Exception {
        node = (DefaultBACnetNode) identified().build();
        assertThat(node.isRunning()).isFalse();
        assertThat(node.localAddress()).isEmpty();
        assertThat(node.device()).contains(DeviceIdentifier.of(INSTANCE));
        node.start();
        InetSocketAddress bound = node.localAddress().orElseThrow();
        node.start();
        assertThat(node.localAddress()).contains(bound);
        node.close();
        node.close();
        assertThat(node.isRunning()).isFalse();
        assertThatThrownBy(node::start).isInstanceOf(IllegalStateException.class);
    }

    @Test
    @Requirement("REQ-NODE-002")
    void aNodeWithAnIdentityReadsItsDeviceObject() throws Exception {
        start(identified());
        Apdu.ComplexAck list = (Apdu.ComplexAck) read(1, SELF, PropertyReference.of(PropertyIdentifier.PROPERTY_LIST));
        assertThat(list.invokeId()).isEqualTo(1);
        assertThat(value(PropertyIdentifier.OBJECT_NAME))
                .containsExactly(BACnetValue.CharacterString.of("node under test"));
        assertThat(value(PropertyIdentifier.VENDOR_IDENTIFIER)).containsExactly(new BACnetValue.Unsigned(999));
        assertThat(value(PropertyIdentifier.OBJECT_LIST))
                .containsExactly(new BACnetValue.ObjectId(SELF));
        for (PropertyIdentifier p : List.of(PropertyIdentifier.OBJECT_IDENTIFIER, PropertyIdentifier.OBJECT_TYPE,
                PropertyIdentifier.SYSTEM_STATUS, PropertyIdentifier.PROTOCOL_SERVICES_SUPPORTED,
                PropertyIdentifier.PROTOCOL_OBJECT_TYPES_SUPPORTED, PropertyIdentifier.SEGMENTATION_SUPPORTED,
                PropertyIdentifier.MODEL_NAME, PropertyIdentifier.FIRMWARE_REVISION,
                PropertyIdentifier.MAX_APDU_LENGTH_ACCEPTED, PropertyIdentifier.DEVICE_ADDRESS_BINDING,
                PropertyIdentifier.DATABASE_REVISION)) {
            assertThat(value(p)).as(p.toString()).isNotNull();
        }
        String version = AnomalyReports.version(BACnetNode.class);
        assertThat(value(PropertyIdentifier.FIRMWARE_REVISION))
                .containsExactly(BACnetValue.CharacterString.of(version));
        assertThat(value(PropertyIdentifier.APPLICATION_SOFTWARE_VERSION))
                .containsExactly(BACnetValue.CharacterString.of(version));
        // Wildcard instance: answered with the node's own identifier.
        Apdu.ComplexAck wildcard = (Apdu.ComplexAck) read(2,
                ObjectIdentifier.of(ObjectType.DEVICE, ObjectIdentifier.WILDCARD_INSTANCE),
                PropertyReference.of(PropertyIdentifier.OBJECT_IDENTIFIER));
        assertThat(PropertyCodec.decodeReadPropertyAck(wildcard.parameters(), LIMITS).values())
                .containsExactly(new BACnetValue.ObjectId(SELF));
        Apdu.ComplexAck size = (Apdu.ComplexAck) read(3, SELF,
                PropertyReference.of(PropertyIdentifier.OBJECT_LIST, 0));
        assertThat(PropertyCodec.decodeReadPropertyAck(size.parameters(), LIMITS).values())
                .containsExactly(new BACnetValue.Unsigned(1));
        assertThat(read(4, SELF, PropertyReference.of(PropertyIdentifier.OBJECT_LIST, 1)))
                .isInstanceOf(Apdu.ComplexAck.class);
        assertThat(read(5, SELF, PropertyReference.of(PropertyIdentifier.OBJECT_LIST, 2)))
                .isInstanceOf(Apdu.Error.class);
        assertThat(read(6, SELF, PropertyReference.of(PropertyIdentifier.OBJECT_NAME, 1)))
                .isInstanceOf(Apdu.Error.class);
        assertThat(read(7, SELF, PropertyReference.of(PropertyIdentifier.PRESENT_VALUE)))
                .isInstanceOf(Apdu.Error.class);
        assertThat(read(8, ObjectIdentifier.of(ObjectType.ANALOG_INPUT, 1),
                PropertyReference.of(PropertyIdentifier.PRESENT_VALUE))).isInstanceOf(Apdu.Error.class);
    }

    @Test
    @Requirement("REQ-NODE-002")
    void aNodeWithAnIdentityAnswersDiscoveryAndRejectsTheRest() throws Exception {
        start(identified());
        announce(ServiceChoice.WHO_IS, DiscoveryCodec.encodeWhoIs(-1, -1));
        Apdu.UnconfirmedRequest iAm = (Apdu.UnconfirmedRequest) receive();
        assertThat(iAm.serviceChoice()).isEqualTo(ServiceChoice.I_AM);
        assertThat(DiscoveryCodec.decodeIAm(iAm.parameters(), LIMITS).device().instance()).isEqualTo(INSTANCE);

        announce(ServiceChoice.WHO_HAS, DiscoveryCodec.encodeWhoHas(SELF, null, 100));
        assertThat(((Apdu.UnconfirmedRequest) receive()).serviceChoice()).isEqualTo(ServiceChoice.I_HAVE);
        announce(ServiceChoice.WHO_HAS,
                DiscoveryCodec.encodeWhoHas(null, BACnetValue.CharacterString.of("node under test"), 100));
        assertThat(((Apdu.UnconfirmedRequest) receive()).serviceChoice()).isEqualTo(ServiceChoice.I_HAVE);

        request(9, ServiceChoice.WRITE_PROPERTY, new byte[0]);
        assertThat(receive()).isInstanceOf(Apdu.Reject.class);
        request(10, ServiceChoice.READ_PROPERTY, new byte[] {1});
        assertThat(receive()).isInstanceOf(Apdu.Reject.class);
        // Out of range and malformed discovery are not answered; the next request still is.
        announce(ServiceChoice.WHO_IS, DiscoveryCodec.encodeWhoIs(1000, 2000));
        announce(ServiceChoice.WHO_IS, new byte[] {0x09});
        assertThat(value(PropertyIdentifier.OBJECT_TYPE)).isNotNull();
    }

    @Test
    @Requirement("REQ-NODE-002")
    void aNodeWithoutIdentityAnswersNothing() throws Exception {
        start(builder());
        peer.setSoTimeout(200);
        announce(ServiceChoice.WHO_IS, DiscoveryCodec.encodeWhoIs(-1, -1));
        request(1, ServiceChoice.READ_PROPERTY, PropertyCodec.encodeReadProperty(SELF,
                PropertyReference.of(PropertyIdentifier.OBJECT_NAME), 100));
        assertThatThrownBy(this::receive).isInstanceOf(SocketTimeoutException.class);
    }

    @Test
    void eachRoleGetsItsOwnTraffic() throws Exception {
        start(identified());
        Recorder client = new Recorder();
        Recorder server = new Recorder();
        node.attachClient(client);
        node.attachServer(server);
        assertThatThrownBy(() -> node.attachClient(new Recorder())).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> node.attachServer(new Recorder())).isInstanceOf(IllegalStateException.class);

        announce(ServiceChoice.I_AM, new byte[0]);
        announce(ServiceChoice.UNCONFIRMED_COV_NOTIFICATION, new byte[0]);
        announce(ServiceChoice.WHO_IS, new byte[0]);
        request(1, ServiceChoice.CONFIRMED_COV_NOTIFICATION, new byte[0]);
        request(2, ServiceChoice.READ_PROPERTY, new byte[0]);
        send(Frames.unicast(nodeAddress(), false, new Apdu.SegmentAck(false, false, 3, 0, 1)));
        send(Frames.unicast(nodeAddress(), false, new Apdu.Abort(false, 4, 0)));
        send(Frames.unicast(nodeAddress(), false, new Apdu.SimpleAck(5, 15)));
        await(client, 3);
        await(server, 5);
        await(client.events, 1);
        assertThat(client.seen).containsExactly("unconfirmed " + ServiceChoice.I_AM,
                "unconfirmed " + ServiceChoice.UNCONFIRMED_COV_NOTIFICATION,
                "confirmed " + ServiceChoice.CONFIRMED_COV_NOTIFICATION);
        assertThat(server.seen).containsExactly("unconfirmed " + ServiceChoice.I_AM,
                "unconfirmed " + ServiceChoice.WHO_IS, "confirmed " + ServiceChoice.READ_PROPERTY, "segment-ack 3",
                "abort 4");

        // A peer the server does not serve still reaches the client, and its own answers still count.
        server.served = false;
        announce(ServiceChoice.WHO_IS, new byte[0]);
        request(6, ServiceChoice.READ_PROPERTY, new byte[0]);
        announce(ServiceChoice.I_AM, new byte[0]);
        await(client, 4);
        assertThat(server.seen).hasSize(5);
        node.detach(client);
        announce(ServiceChoice.I_AM, new byte[0]);
        server.served = true;
        announce(ServiceChoice.WHO_IS, new byte[0]);
        await(server, 7);
        assertThat(client.seen).hasSize(4);
    }

    /** A server that takes event notifications answers the confirmed ones; the client receives every one. */
    @Test
    void bothRolesReceiveEventNotifications() throws Exception {
        start(identified());
        Recorder client = new Recorder();
        Recorder server = new Recorder();
        node.attachClient(client);
        node.attachServer(server);
        request(1, ServiceChoice.CONFIRMED_EVENT_NOTIFICATION, new byte[0]);
        announce(ServiceChoice.UNCONFIRMED_EVENT_NOTIFICATION, new byte[0]);
        await(client, 2);
        assertThat(client.seen).containsExactly("confirmed " + ServiceChoice.CONFIRMED_EVENT_NOTIFICATION,
                "unconfirmed " + ServiceChoice.UNCONFIRMED_EVENT_NOTIFICATION);
        assertThat(server.seen).isEmpty();

        server.takesEvents = true;
        request(2, ServiceChoice.CONFIRMED_EVENT_NOTIFICATION, new byte[0]);
        announce(ServiceChoice.UNCONFIRMED_EVENT_NOTIFICATION, new byte[0]);
        await(client, 4);
        await(server, 2);
        assertThat(client.seen.subList(2, 4)).containsOnly(
                "unconfirmed " + ServiceChoice.UNCONFIRMED_EVENT_NOTIFICATION);
        assertThat(server.seen).containsExactly("confirmed " + ServiceChoice.CONFIRMED_EVENT_NOTIFICATION,
                "unconfirmed " + ServiceChoice.UNCONFIRMED_EVENT_NOTIFICATION);

        server.served = false;
        request(3, ServiceChoice.CONFIRMED_EVENT_NOTIFICATION, new byte[0]);
        await(client, 5);
        assertThat(client.seen.get(4)).startsWith("confirmed");
        assertThat(server.seen).hasSize(2);
    }

    @Test
    void theServerLearnsHowFarARequestWasSent() throws Exception {
        start(identified());
        Recorder server = new Recorder();
        node.attachServer(server);
        Apdu apdu = new Apdu.UnconfirmedRequest(ServiceChoice.WHO_IS, new byte[0]);
        send(Frames.unicast(nodeAddress(), false, apdu));
        send(Frames.broadcast(false, apdu));
        send(Frames.broadcast(true, apdu));
        await(server.reached, 3);
        assertThat(server.reached).containsExactly("UNICAST", "BROADCAST", "GLOBAL_BROADCAST");
    }

    /** A confirmed request is for one device: one that arrives in a broadcast goes to no role and gets no answer. */
    @Test
    @Requirement("REQ-TSM-005")
    void aConfirmedRequestInABroadcastGetsNoAnswer() throws Exception {
        start(identified());
        byte[] read = PropertyCodec.encodeReadProperty(SELF, PropertyReference.of(PropertyIdentifier.OBJECT_NAME), 100);
        // Without a role the node answers a read of its Device object, but not one that came in a broadcast.
        send(Frames.broadcast(false, confirmed(1, ServiceChoice.READ_PROPERTY, read)));
        send(Frames.broadcast(true, confirmed(2, ServiceChoice.READ_PROPERTY, read)));
        request(3, ServiceChoice.READ_PROPERTY, read);
        assertThat(receive().invokeId()).isEqualTo(3);

        Recorder client = new Recorder();
        Recorder server = new Recorder();
        node.attachClient(client);
        node.attachServer(server);
        for (boolean global : new boolean[] {false, true}) {
            send(Frames.broadcast(global, confirmed(4, ServiceChoice.READ_PROPERTY, read)));
            send(Frames.broadcast(global, confirmed(5, ServiceChoice.CONFIRMED_COV_NOTIFICATION, new byte[0])));
            // the first segment of a segmented request
            send(Frames.broadcast(global, new Apdu.ConfirmedRequest(true, true, false, 0, 5, 6, 0, 4,
                    ServiceChoice.WRITE_PROPERTY_MULTIPLE, new byte[10])));
        }
        request(7, ServiceChoice.READ_PROPERTY, read);
        request(8, ServiceChoice.CONFIRMED_COV_NOTIFICATION, new byte[0]);
        await(server, 1);
        await(client, 1);
        assertThat(server.seen).containsExactly("confirmed " + ServiceChoice.READ_PROPERTY);
        assertThat(client.seen).containsExactly("confirmed " + ServiceChoice.CONFIRMED_COV_NOTIFICATION);
        assertThat(server.droppedDatagrams.get() + client.droppedDatagrams.get()).isEqualTo(6);
    }

    private static Apdu confirmed(int invokeId, int service, byte[] parameters) {
        return new Apdu.ConfirmedRequest(false, false, false, 0, 5, invokeId, 0, 0, service, parameters);
    }

    @Test
    @Requirement("REQ-NODE-003")
    void disabledCommunicationLetsOnlyDeviceControlThrough() throws Exception {
        start(identified());
        Recorder server = new Recorder();
        node.attachServer(server);
        CompletableFuture<TransactionManager.Ack> pending = node.submit(BACnetAddress.ip(
                InetAddress.getLoopbackAddress(), peer.getLocalPort()), ServiceChoice.READ_PROPERTY, new byte[0], 480,
                Segmentation.UNKNOWN, false, server.tsmEvents());
        node.communication(CommunicationState.DISABLED);
        assertThat(pending).failsWithin(Duration.ofSeconds(5));
        assertThat(node.communicationState()).isEqualTo(CommunicationState.DISABLED);

        announce(ServiceChoice.WHO_IS, new byte[0]);
        request(1, ServiceChoice.READ_PROPERTY, new byte[0]);
        request(2, ServiceChoice.DEVICE_COMMUNICATION_CONTROL, new byte[0]);
        request(3, ServiceChoice.REINITIALIZE_DEVICE, new byte[0]);
        await(server, 2);
        assertThat(server.seen).containsExactly("confirmed " + ServiceChoice.DEVICE_COMMUNICATION_CONTROL,
                "confirmed " + ServiceChoice.REINITIALIZE_DEVICE);
        node.detach(server);
        assertThat(node.communicationState()).isEqualTo(CommunicationState.ENABLED);
    }

    @Test
    void framesThatAreNotForTheNodeAreDropped() throws Exception {
        start(identified());
        Recorder server = new Recorder();
        node.attachServer(server);
        send(new byte[] {1, 2, 3});
        send(new byte[] {(byte) 0x81, 0x0A, 0, 99, 1, 0});
        send(new byte[] {(byte) 0x81, 0x05, 0, 6, 0, 60}); // Register-Foreign-Device: we are no BBMD
        send(new byte[] {(byte) 0x81, 0x0A, 0, 7, 1, (byte) 0x80, 0}); // network message
        announce(ServiceChoice.WHO_IS, new byte[0]);
        await(server, 2);
        assertThat(server.seen).containsExactly("nak 48", "unconfirmed " + ServiceChoice.WHO_IS);
        assertThat(server.dropped).hasSize(2);
    }

    @Test
    void closingTheNodeClosesItsRoles() throws Exception {
        start(builder());
        Recorder client = new Recorder();
        Recorder server = new Recorder();
        node.attachClient(client);
        node.attachServer(server);
        node.close();
        assertThat(client.seen).containsExactly("closing");
        assertThat(server.seen).containsExactly("closing");
        assertThatThrownBy(() -> node.attachClient(new Recorder())).isInstanceOf(IllegalStateException.class);
    }

    @Test
    @Requirement("REQ-NODE-001")
    void aBacnetScNodeConnectsToItsHubAndAServerMayOpenItsLink() throws Exception {
        TestPki pki = TestPki.shared();
        TestPki.Identity hubId = pki.valid("hub");
        TestPki.Identity nodeId = pki.valid("node");
        try (TestScHub hub = new TestScHub(ScTls.context(hubId.cert(), hubId.key(), List.of(pki.ca()), null, null))) {
            SecureConnect sc = SecureConnect.builder(URI.create("wss://127.0.0.1:" + hub.port()), UUID.randomUUID())
                    .credentials(nodeId.cert(), nodeId.key(), List.of(pki.ca())).build();
            node = (DefaultBACnetNode) BACnetNode.builder().secureConnect(sc).build();
            AtomicReference<Object> prepared = new AtomicReference<>();
            ScSettings settings = ScSettings.from(sc);
            LinkOpener opener = n -> n.openSecureLink(settings, prepared::set);
            LinkOpener other = n -> null;
            node.linkOpener(opener);
            assertThatThrownBy(() -> node.linkOpener(other)).hasMessageContaining("already has a server");
            node.releaseLinkOpener(other);
            assertThatThrownBy(() -> node.linkOpener(other)).isInstanceOf(IllegalStateException.class);

            node.start();

            assertThat(node.link()).isNotNull().isSameAs(prepared.get());
            assertThatThrownBy(() -> node.linkOpener(opener)).hasMessageContaining("already started");
            node.releaseLinkOpener(opener);
            node.stop();
            node.start(); // the node's own link again
            assertThat(node.link()).isNotNull().isNotSameAs(prepared.get());

            node.stop();
            assertThatThrownBy(() -> node.openSecureLink(settings, link -> {
                throw new BACnetTransportException("no listener", null);
            })).hasMessage("no listener");
        }
    }

    private static void await(Recorder role, int size) throws InterruptedException {
        await(role.seen, size);
    }

    private static void await(List<String> list, int size) throws InterruptedException {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (list.size() < size && System.nanoTime() < end) {
            TimeUnit.MILLISECONDS.sleep(2);
        }
        assertThat(list).hasSizeGreaterThanOrEqualTo(size);
    }

    /** A role that records what the node hands it. */
    private static final class Recorder implements ServerRole, NodeRole {
        final List<String> seen = new CopyOnWriteArrayList<>();
        final List<String> events = new CopyOnWriteArrayList<>();
        final List<String> dropped = new ArrayList<>();
        final List<String> reached = new CopyOnWriteArrayList<>();
        final AtomicInteger droppedDatagrams = new AtomicInteger();
        volatile boolean served = true;
        volatile boolean takesEvents;

        @Override
        public boolean takesEventNotifications() {
            return takesEvents;
        }

        @Override
        public void unconfirmedRequest(BACnetAddress source, Apdu.UnconfirmedRequest r, Reach reach) {
            reached.add(reach.name());
            unconfirmedRequest(source, r);
        }

        @Override
        public void datagramReceived() {
        }

        @Override
        public void datagramDropped() {
            droppedDatagrams.incrementAndGet();
        }

        @Override
        public void drop(com.monindo.protocol.bacnet.diagnostics.DiagnosticEvent.Kind kind, BACnetAddress from,
                         String detail) {
            dropped.add(detail);
        }

        @Override
        public void networkError(BACnetAddress from, String detail) {
        }

        @Override
        public void openFailed() {
        }

        @Override
        public void stateChanged(String detail) {
        }

        @Override
        public void bvlcNak(int code, BACnetAddress to) {
            seen.add("nak " + code);
        }

        @Override
        public boolean peerAllowed(InetSocketAddress source) {
            return served;
        }

        @Override
        public void confirmedRequest(BACnetAddress source, Apdu.ConfirmedRequest r) {
            seen.add("confirmed " + r.serviceChoice());
        }

        @Override
        public void unconfirmedRequest(BACnetAddress source, Apdu.UnconfirmedRequest r) {
            seen.add("unconfirmed " + r.serviceChoice());
        }

        @Override
        public void segmentAck(BACnetAddress source, Apdu.SegmentAck ack) {
            seen.add("segment-ack " + ack.invokeId());
        }

        @Override
        public void requesterAbort(BACnetAddress source, int invokeId) {
            seen.add("abort " + invokeId);
        }

        @Override
        public TsmEvents tsmEvents() {
            return new TsmEvents() {
                @Override
                public void retry(BACnetAddress p, int attempt) {
                }

                @Override
                public void timeout(BACnetAddress p) {
                }

                @Override
                public void unsolicitedResponse(BACnetAddress p, String what) {
                    events.add(what);
                }

                @Override
                public void serviceMismatch(BACnetAddress p, int expected, int received) {
                }

                @Override
                public void segmentationFailure(BACnetAddress p, String what) {
                }

                @Override
                public void breaker(BACnetAddress p, boolean open) {
                }

                @Override
                public void overload(BACnetAddress p, String what) {
                }

                @Override
                public void sent() {
                }

                @Override
                public void sendFailed(BACnetAddress p, Exception e) {
                }
            };
        }

        @Override
        public void nodeClosing() {
            seen.add("closing");
        }
    }
}
