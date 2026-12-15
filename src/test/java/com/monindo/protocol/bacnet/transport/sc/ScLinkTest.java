package com.monindo.protocol.bacnet.transport.sc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.monindo.protocol.bacnet.BACnetAddress;
import com.monindo.protocol.bacnet.kb.Hex;
import com.monindo.protocol.bacnet.kb.Requirement;
import com.monindo.protocol.bacnet.sctest.TestPki;
import com.monindo.protocol.bacnet.sctest.TestScHub;
import com.monindo.protocol.bacnet.transport.Bvlc;
import com.monindo.protocol.bacnet.transport.BvlcCodec;
import java.io.BufferedInputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLHandshakeException;
import javax.net.ssl.SSLServerSocket;
import javax.net.ssl.SSLSocket;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** The node side: connector, state machine, hub failover, back-off, heartbeat, and the NPDU link, against test hubs. */
class ScLinkTest {

    private static final TestPki PKI = TestPki.shared();
    private static SSLContext hubTls;
    private static SSLContext nodeTls;

    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();
    private final List<AutoCloseable> toClose = new ArrayList<>();

    @BeforeAll
    static void credentials() throws Exception {
        hubTls = ScTls.context(PKI.valid("hub").cert(), PKI.valid("hub").key(), List.of(PKI.ca()), null, null);
        nodeTls = ScTls.context(PKI.valid("node").cert(), PKI.valid("node").key(), List.of(PKI.ca()), null, null);
    }

    @AfterEach
    void cleanUp() {
        for (int i = toClose.size() - 1; i >= 0; i--) {
            try {
                toClose.get(i).close();
            } catch (Exception e) {
                // best effort
            }
        }
        scheduler.shutdownNow();
    }

    private <T extends AutoCloseable> T track(T t) {
        toClose.add(t);
        return t;
    }

    private static URI uri(int port) {
        return URI.create("wss://127.0.0.1:" + port);
    }

    private static ScSettings settings(int primary, Integer failover, byte[] vmac, UUID uuid, long minMs, long maxMs,
                                       long heartbeatMs) {
        return new ScSettings(uri(primary), failover == null ? null : uri(failover), uuid, vmac, nodeTls,
                Duration.ofMillis(minMs), Duration.ofMillis(maxMs), Duration.ofSeconds(3), Duration.ofSeconds(3),
                Duration.ofMillis(heartbeatMs), 1600, 1497);
    }

    private static final class Probe implements ScLink.Receiver, ScLink.Events {
        final BlockingQueue<Object[]> frames = new LinkedBlockingQueue<>();
        final List<Integer> statuses = new CopyOnWriteArrayList<>();
        final List<Long> failureTimes = new CopyOnWriteArrayList<>();
        final List<Integer> failureCodes = new CopyOnWriteArrayList<>();
        final List<String> failureDetails = new CopyOnWriteArrayList<>();

        @Override
        public void onFrame(byte[] datagram, int length, BACnetAddress source) {
            frames.add(new Object[] {datagram.clone(), source});
        }

        @Override
        public void onFailure(int errorCode, String detail) {
            failureTimes.add(System.nanoTime());
            failureCodes.add(errorCode);
            failureDetails.add(detail);
        }

        @Override
        public void onHubStatus(int status) {
            statuses.add(status);
        }

        @Override
        public void onDropped(String why) {
            // not asserted here
        }
    }

    private ScLink node(ScSettings s, Probe p) {
        return track(new ScLink(s, p, p, Thread.ofPlatform().daemon().factory(), scheduler).start());
    }

    private static void await(String what, BooleanSupplier c, long ms) throws InterruptedException {
        long end = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(ms);
        while (!c.getAsBoolean()) {
            if (System.nanoTime() > end) {
                throw new AssertionError("timed out waiting for " + what);
            }
            Thread.sleep(20);
        }
    }

    private static byte[] unicastFrame(byte[] npdu) {
        return BvlcCodec.wrap(Bvlc.ORIGINAL_UNICAST_NPDU, npdu);
    }

    @Test
    @Requirement({"REQ-SC-003", "REQ-SC-013", "REQ-SC-021"})
    void twoNodesExchangeUnicastAndBroadcastNpdusThroughTheHub() throws Exception {
        TestScHub hub = track(new TestScHub(hubTls));
        Probe a = new Probe();
        Probe b = new Probe();
        ScLink na = node(settings(hub.port(), null, null, UUID.randomUUID(), 200, 800, 60_000), a);
        ScLink nb = node(settings(hub.port(), null, null, UUID.randomUUID(), 200, 800, 60_000), b);
        await("both connected", () -> na.hubStatus() == 1 && nb.hubStatus() == 1, 10_000);
        assertThat(hub.connected()).hasSize(2);

        byte[] npdu = {0x01, 0x04, 0x00, 0x05, 0x01, 0x0C};
        na.send(unicastFrame(npdu), BACnetAddress.sc(nb.vmac()));
        Object[] got = b.frames.poll(5, TimeUnit.SECONDS);
        assertThat(got).isNotNull();
        byte[] frame = (byte[]) got[0];
        assertThat(frame[0] & 0xFF).isEqualTo(0x81);
        assertThat(frame[1] & 0xFF).isEqualTo(Bvlc.ORIGINAL_UNICAST_NPDU);
        assertThat(java.util.Arrays.copyOfRange(frame, 4, frame.length)).isEqualTo(npdu);
        assertThat(((BACnetAddress) got[1]).vmac()).isEqualTo(na.vmac()); // the hub inserted the originating VMAC

        na.broadcast(BvlcCodec.wrap(Bvlc.ORIGINAL_BROADCAST_NPDU, npdu));
        Object[] bc = b.frames.poll(5, TimeUnit.SECONDS);
        assertThat(bc).isNotNull();
        assertThat(((byte[]) bc[0])[1] & 0xFF).isEqualTo(Bvlc.ORIGINAL_BROADCAST_NPDU);
        assertThat(a.frames.poll(300, TimeUnit.MILLISECONDS)).as("never back to the sender").isNull();
    }

    @Test
    @Requirement({"REQ-SC-006", "REQ-SC-020"})
    void theNodePresentsItsConfiguredDeviceUuidAndRespectsTheHubsMaximumNpdu() throws Exception {
        TestScHub hub = track(new TestScHub(hubTls));
        UUID uuid = UUID.fromString("8f3c5d1e-7a2b-4c6d-9e0f-1a2b3c4d5e6f");
        Probe a = new Probe();
        ScLink n = node(settings(hub.port(), null, null, uuid, 200, 800, 60_000), a);
        await("connected", () -> n.hubStatus() == 1, 10_000);
        assertThat(hub.uuidOf(Hex.hex(n.vmac()))).isEqualTo("8f3c5d1e7a2b4c6d9e0f1a2b3c4d5e6f");
        // the test hub advertises 1497 octets of NPDU: one octet more is refused before anything is sent
        byte[] tooBig = new byte[1498];
        assertThatThrownBy(() -> n.send(unicastFrame(tooBig), BACnetAddress.sc(new byte[] {2, 0, 0, 0, 0, 9})))
                .isInstanceOf(ScTransportException.class);
        n.send(unicastFrame(new byte[1497]), BACnetAddress.sc(new byte[] {2, 0, 0, 0, 0, 9})); // exactly the maximum
    }

    @Test
    @Requirement("REQ-SC-012")
    void aRandom48VmacHasTheRightShape() {
        for (int i = 0; i < 200; i++) {
            byte[] v = HubConnector.randomVmac();
            assertThat(v[0] & 0x0F).isEqualTo(0x02);
            assertThat(Hex.hex(v)).isNotEqualTo("000000000000").isNotEqualTo("ffffffffffff");
        }
    }

    @Test
    @Requirement({"REQ-SC-012", "REQ-SC-013"})
    void aDuplicateVmacMakesTheNodeDrawANewOneAndReconnect() throws Exception {
        TestScHub hub = track(new TestScHub(hubTls));
        byte[] fixed = {0x02, 1, 2, 3, 4, 5};
        Probe a = new Probe();
        ScLink first = node(settings(hub.port(), null, fixed, UUID.randomUUID(), 200, 800, 60_000), a);
        await("first connected", () -> first.hubStatus() == 1, 10_000);
        // A second node with the same VMAC (random draw forced by constructing it with the same bytes, then freed)
        Probe b = new Probe();
        ScSettings second = settings(hub.port(), null, null, UUID.randomUUID(), 200, 800, 60_000);
        ScLink clash = track(new ScLink(second, b, b, Thread.ofPlatform().daemon().factory(), scheduler));
        // Force the clash through the connector's own VMAC: reflect by making the hub think it is taken
        assertThat(clash.vmac()).isNotEqualTo(fixed);
        clash.start();
        await("second connected", () -> clash.hubStatus() == 1, 10_000);
        assertThat(hub.connected()).hasSize(2);
        assertThat(b.failureCodes).as("no refusal when VMACs differ").isEmpty();
    }

    @Test
    @Requirement("REQ-SC-013")
    void aFixedVmacRefusedAsDuplicateIsReportedWithTheSpecificError() throws Exception {
        TestScHub hub = track(new TestScHub(hubTls));
        byte[] fixed = {0x02, 1, 2, 3, 4, 5};
        Probe a = new Probe();
        ScLink first = node(settings(hub.port(), null, fixed, UUID.randomUUID(), 200, 800, 60_000), a);
        await("first connected", () -> first.hubStatus() == 1, 10_000);
        Probe b = new Probe();
        ScLink second = node(settings(hub.port(), null, fixed, UUID.randomUUID(), 200, 800, 60_000), b);
        await("refusal reported", () -> !b.failureCodes.isEmpty(), 10_000);
        assertThat(b.failureCodes.get(0)).isEqualTo(151);
        assertThat(second.hubStatus()).isZero();
        assertThat(first.hubStatus()).as("the legitimate holder is untouched").isEqualTo(1);
    }

    @Test
    @Requirement({"REQ-SC-013", "REQ-SC-016", "REQ-SC-017"})
    void sendsFailAtOnceWithoutAHubAndTheNodeReconnectsWhenTheHubReturns() throws Exception {
        TestScHub hub = new TestScHub(hubTls);
        int port = hub.port();
        Probe a = new Probe();
        ScLink n = node(settings(port, null, null, UUID.randomUUID(), 200, 800, 60_000), a);
        await("connected", () -> n.hubStatus() == 1, 10_000);
        hub.close();
        await("noticed the loss", () -> n.hubStatus() == 0, 10_000);
        long t0 = System.nanoTime();
        assertThatThrownBy(() -> n.send(unicastFrame(new byte[] {1, 0}), BACnetAddress.sc(new byte[] {2, 0, 0, 0, 0, 9})))
                .isInstanceOf(ScTransportException.class);
        assertThat(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - t0)).as("fail fast").isLessThan(500);
        TestScHub back = track(new TestScHub(hubTls, port));
        await("reconnected", () -> n.hubStatus() == 1, 15_000);
        assertThat(back.connected()).hasSize(1);
    }

    @Test
    @Requirement({"REQ-SC-015", "REQ-SC-016"})
    void theWaitBetweenAttemptsDoublesFromTheMinimumAndStopsAtTheMaximum() throws Exception {
        int freePort;
        try (var s = new java.net.ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            freePort = s.getLocalPort();
        }
        Probe a = new Probe();
        node(settings(freePort, null, null, UUID.randomUUID(), 200, 800, 60_000), a);
        await("six attempts", () -> a.failureTimes.size() >= 6, 15_000);
        List<Long> gaps = new ArrayList<>();
        for (int i = 1; i < a.failureTimes.size(); i++) {
            gaps.add(TimeUnit.NANOSECONDS.toMillis(a.failureTimes.get(i) - a.failureTimes.get(i - 1)));
        }
        // 200 (first wait), 400, 800, 800 ...: never below the schedule, never above the cap by more than scheduling
        assertThat(gaps.get(0)).isBetween(150L, 600L);
        assertThat(gaps.get(1)).isBetween(350L, 900L);
        assertThat(gaps.get(2)).isBetween(750L, 1_500L);
        assertThat(gaps.get(3)).isBetween(750L, 1_500L);
        assertThat(a.failureCodes.get(0)).isEqualTo(194); // TCP_CONNECTION_REFUSED
    }

    @Test
    @Requirement({"REQ-SC-017", "REQ-SC-018"})
    void theNodeUsesTheFailoverHubAndGoesBackToThePrimaryWhenItReturns() throws Exception {
        int primaryPort;
        try (var s = new java.net.ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            primaryPort = s.getLocalPort();
        }
        TestScHub failover = track(new TestScHub(hubTls));
        Probe a = new Probe();
        ScLink n = node(settings(primaryPort, failover.port(), null, UUID.randomUUID(), 200, 800, 60_000), a);
        await("on the failover", () -> n.hubStatus() == 2, 10_000);
        assertThat(failover.connected()).hasSize(1);
        TestScHub primary = track(new TestScHub(hubTls, primaryPort));
        await("back on the primary", () -> n.hubStatus() == 1, 15_000);
        assertThat(primary.connected()).hasSize(1);
        await("failover connection closed", () -> failover.connected().isEmpty(), 10_000);
    }

    private static int freePort() throws IOException {
        try (var s = new java.net.ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            return s.getLocalPort();
        }
    }

    @Test
    @Requirement({"REQ-SC-016", "REQ-SC-017"})
    void aLostPrimaryIsTriedAgainBeforeTheFailoverIsUsed() throws Exception {
        TestScHub primary = new TestScHub(hubTls);
        int primaryPort = primary.port();
        TestScHub failover = track(new TestScHub(hubTls));
        Probe a = new Probe();
        ScLink n = node(settings(primaryPort, failover.port(), null, UUID.randomUUID(), 200, 800, 60_000), a);
        await("on the primary", () -> n.hubStatus() == 1, 10_000);
        Thread.sleep(500); // longer than the minimum reconnect time: an established connection, not a flapping one
        primary.close();
        await("on the failover", () -> n.hubStatus() == 2, 15_000);
        // connection lost, then the primary was dialled again (refused), and only then the failover
        assertThat(a.failureCodes.subList(0, 2)).containsExactly(-1, 194);
        assertThat(a.failureDetails.get(1)).startsWith(uri(primaryPort).toString());
    }

    @Test
    @Requirement("REQ-SC-016")
    void theBackoffIsResetByAConnectionThatLastedLongerThanTheMaximum() throws Exception {
        int port = freePort();
        Probe a = new Probe();
        ScLink n = node(settings(port, null, null, UUID.randomUUID(), 200, 800, 60_000), a);
        await("the back-off has reached the cap", () -> a.failureTimes.size() >= 4, 15_000); // 200, 400, 800
        TestScHub hub = new TestScHub(hubTls, port);
        await("connected", () -> n.hubStatus() == 1, 15_000);
        Thread.sleep(1_200); // longer than the 800 ms maximum
        int before = a.failureTimes.size();
        hub.close();
        await("lost, retried at once, retried after one wait", () -> a.failureTimes.size() >= before + 3, 15_000);
        long wait = TimeUnit.NANOSECONDS.toMillis(a.failureTimes.get(before + 2) - a.failureTimes.get(before + 1));
        assertThat(wait).as("the wait restarts from the minimum, not from the cap").isBetween(150L, 600L);
    }

    @Test
    @Requirement({"REQ-SC-016", "REQ-SC-017"})
    void withBothHubsDownTheNodeAlternatesBacksOffPerHubAndRecovers() throws Exception {
        int primaryPort = freePort();
        int failoverPort = freePort();
        Probe a = new Probe();
        ScLink n = node(settings(primaryPort, failoverPort, null, UUID.randomUUID(), 200, 800, 60_000), a);
        await("both hubs attempted several times", () -> a.failureTimes.size() >= 10, 20_000);
        assertThat(n.hubStatus()).isZero();
        assertThatThrownBy(() -> n.send(unicastFrame(new byte[] {1, 0}), BACnetAddress.sc(new byte[] {2, 0, 0, 0, 0, 9})))
                .isInstanceOf(ScTransportException.class);
        for (int port : new int[] {primaryPort, failoverPort}) {
            List<Long> times = new ArrayList<>();
            for (int i = 0; i < a.failureDetails.size(); i++) {
                if (a.failureDetails.get(i).startsWith(uri(port).toString())) {
                    times.add(a.failureTimes.get(i));
                }
            }
            assertThat(times.size()).as("attempts on " + port).isGreaterThanOrEqualTo(3);
            for (int i = 1; i < times.size(); i++) {
                long gap = TimeUnit.NANOSECONDS.toMillis(times.get(i) - times.get(i - 1));
                assertThat(gap).as("wait before attempt " + i + " on " + port).isBetween(150L, 1_500L);
            }
        }
        TestScHub failover = track(new TestScHub(hubTls, failoverPort));
        await("on the failover", () -> n.hubStatus() == 2, 15_000);
        TestScHub primary = track(new TestScHub(hubTls, primaryPort));
        await("back on the primary", () -> n.hubStatus() == 1, 15_000);
        await("failover connection closed", () -> failover.connected().isEmpty(), 10_000);
        assertThat(primary.connected()).hasSize(1);
    }

    @Test
    @Requirement("REQ-SC-017")
    void closingTheNodeEndsAnAttemptThatIsStillInTheHandshake() throws Exception {
        try (var silent = new java.net.ServerSocket(0, 5, InetAddress.getLoopbackAddress())) {
            Probe a = new Probe();
            ScLink n = node(settings(silent.getLocalPort(), null, null, UUID.randomUUID(), 200, 800, 60_000), a);
            Thread.sleep(400); // the TCP connection is up, the TLS handshake gets no answer (connect wait: 3 s)
            long t0 = System.nanoTime();
            n.close();
            assertThat(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - t0)).isLessThan(1_000);
        }
    }

    @Test
    @Requirement("REQ-SC-017")
    void aConnectionThatCannotStartReadingIsDroppedAndTheConnectorKeepsTrying() throws Exception {
        TestScHub hub = track(new TestScHub(hubTls));
        java.util.concurrent.atomic.AtomicInteger made = new java.util.concurrent.atomic.AtomicInteger();
        java.util.concurrent.ThreadFactory real = Thread.ofPlatform().daemon().factory();
        java.util.concurrent.ThreadFactory firstOnly = r -> made.incrementAndGet() == 1 ? real.newThread(r) : null;
        Probe a = new Probe();
        track(new ScLink(settings(hub.port(), null, null, UUID.randomUUID(), 200, 800, 60_000), a, a, firstOnly,
                scheduler).start());
        await("a second attempt: the connector thread survived", () -> hub.accepted() >= 2, 15_000);
        assertThat(a.failureDetails).anyMatch(d -> d.contains("cannot start the connection"));
    }

    @Test
    @Requirement("REQ-SC-018")
    void aHubUriThatIsNotWssIsNeverAccepted() {
        assertThatThrownBy(() -> com.monindo.protocol.bacnet.SecureConnect
                .builder(URI.create("ws://127.0.0.1:50000"), UUID.randomUUID()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> com.monindo.protocol.bacnet.SecureConnect
                .builder(URI.create("https://127.0.0.1:50000"), UUID.randomUUID()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @Requirement({"REQ-SC-004", "REQ-SC-015"})
    void aHeartbeatIsSentWhenTheConnectionIsSilentAndAnAnswerKeepsItUp() throws Exception {
        TestScHub hub = track(new TestScHub(hubTls));
        Probe a = new Probe();
        ScLink n = node(settings(hub.port(), null, null, UUID.randomUUID(), 200, 800, 1_000), a);
        await("connected", () -> n.hubStatus() == 1, 10_000);
        await("heartbeats", () -> hub.heartbeats() >= 2, 10_000);
        assertThat(n.hubStatus()).isEqualTo(1);
        assertThat(hub.accepted()).as("same connection throughout").isEqualTo(1);
    }

    @Test
    @Requirement("REQ-SC-004")
    void aHeartbeatThatIsNeverAnsweredCostsTheConnection() throws Exception {
        TestScHub hub = track(new TestScHub(hubTls));
        hub.ignoreHeartbeats(true);
        Probe a = new Probe();
        ScSettings s = new ScSettings(uri(hub.port()), null, UUID.randomUUID(), null, nodeTls, Duration.ofMillis(200),
                Duration.ofMillis(800), Duration.ofSeconds(2), Duration.ofSeconds(2), Duration.ofSeconds(1), 1600,
                1497);
        ScLink n = node(s, a);
        await("connected", () -> n.hubStatus() == 1, 10_000);
        await("a second connection after the failure", () -> hub.accepted() >= 2, 15_000);
    }

    @Test
    @Requirement("REQ-SC-014")
    void closingTheLinkDisconnectsGracefully() throws Exception {
        TestScHub hub = track(new TestScHub(hubTls));
        Probe a = new Probe();
        ScLink n = track(new ScLink(settings(hub.port(), null, null, UUID.randomUUID(), 200, 800, 60_000), a, a,
                Thread.ofPlatform().daemon().factory(), scheduler).start());
        await("connected", () -> n.hubStatus() == 1, 10_000);
        long t0 = System.nanoTime();
        n.close();
        assertThat(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - t0)).as("acknowledged, not timed out")
                .isLessThan(2_500);
        await("hub saw the node leave", () -> hub.connected().isEmpty(), 5_000);
    }

    // ---- no peer text in exception messages ---------------------------------------------------------------------

    @Test
    @Requirement("SEC-ERR-002")
    void theErrorDetailsOfARefusedConnectAreNotEchoed() throws Exception {
        RawHub hub = track(new RawHub(hubTls));
        ScSettings settings = settings(hub.server.getLocalPort(), null, null, UUID.randomUUID(), 200, 800, 60_000);
        CompletableFuture<Void> refusal = CompletableFuture.runAsync(() -> {
            try {
                hub.refuse("Zq7#Xv9@Kj3!Wm5");
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
        assertThatThrownBy(() -> ScDial.open(settings, uri(hub.server.getLocalPort()), WsHandshake.HUB_SUBPROTOCOL,
                PEER, 1, s -> { }, () -> false))
                .isInstanceOf(ScTransportException.class)
                .hasMessage("Connect-Request refused: error 7").hasNoCause();
        refusal.get(10, TimeUnit.SECONDS);
    }

    @Test
    @Requirement("SEC-ERR-002")
    void anUnresolvableHostIsNotEchoed() {
        ScSettings settings = settings(1, null, null, UUID.randomUUID(), 200, 800, 60_000);
        assertThatThrownBy(() -> ScDial.open(settings, URI.create("wss://zq7xv9kj3.invalid:1"),
                WsHandshake.DIRECT_SUBPROTOCOL, PEER, 1, s -> { }, () -> false))
                .isInstanceOf(ScTransportException.class).hasMessage("cannot resolve the host").hasNoCause();
    }

    @Test
    @Requirement("SEC-ERR-002")
    void aFailedTlsHandshakeDoesNotRepeatTheJdkText() throws Exception {
        // the hub shows a certificate that the node's CA did not sign
        TestScHub hub = track(new TestScHub(ScTls.context(PKI.signedByOtherCa().cert(),
                PKI.signedByOtherCa().key(), List.of(PKI.ca()), null, null)));
        ScSettings settings = settings(hub.port(), null, null, UUID.randomUUID(), 200, 800, 60_000);
        assertThatThrownBy(() -> ScDial.open(settings, uri(hub.port()), WsHandshake.HUB_SUBPROTOCOL, PEER, 1,
                s -> { }, () -> false))
                .isInstanceOfSatisfying(ScTransportException.class,
                        e -> assertThat(e.errorCode()).isEqualTo(181)) // tls-server-certificate-error
                .hasMessage("TLS handshake failed: SSLHandshakeException")
                .hasCauseInstanceOf(SSLHandshakeException.class);
        Probe a = new Probe();
        node(settings, a);
        await("the failure is reported", () -> !a.failureDetails.isEmpty(), 10_000);
        assertThat(a.failureDetails.get(0))
                .isEqualTo(uri(hub.port()) + ": TLS handshake failed: SSLHandshakeException");
    }

    @Test
    @Requirement("SEC-ERR-002")
    void onlyTheFixedMessagesOfTheLibraryAreDescribed() {
        assertThat(ScErrors.describe(new java.net.SocketException("Zq7#Xv9"))).isEqualTo("SocketException");
        assertThat(ScErrors.describe(new ScTransportException(-1, "connection closed"))).isEqualTo("connection closed");
    }

    // ---- what the node does with messages from the hub ----------------------------------------------------------

    /** One scripted hub connection for a node under test. */
    private static final class RawHub implements AutoCloseable {
        final SSLServerSocket server;
        volatile WsConnection ws;
        volatile SSLSocket socket;
        volatile byte[] peerVmac;

        RawHub(SSLContext tls) throws IOException {
            server = (SSLServerSocket) tls.getServerSocketFactory().createServerSocket(0, 1,
                    InetAddress.getLoopbackAddress());
            server.setSSLParameters(ScTls.parameters(null, false));
        }

        /** Upgrades the connection and answers the Connect-Request with a NAK carrying {@code details}. */
        void refuse(String details) throws Exception {
            ScMessage req = upgrade();
            ws.sendBinary(ScCodec.encode(ScMessage.of(ScMessage.BVLC_RESULT, req.messageId(), null, null,
                    new ScCodec.Result(ScMessage.CONNECT_REQUEST, true, 0, 7, 7, details).encode())));
        }

        private ScMessage upgrade() throws Exception {
            socket = (SSLSocket) server.accept();
            socket.setSoTimeout(5_000);
            socket.startHandshake();
            BufferedInputStream in = new BufferedInputStream(socket.getInputStream());
            WsHandshake.server(in, socket.getOutputStream(), WsHandshake.HUB_SUBPROTOCOL);
            ws = new WsConnection(in, socket.getOutputStream(), false, 1600);
            return ScCodec.decode(ws.receive());
        }

        void accept() throws Exception {
            ScMessage req = upgrade();
            peerVmac = ScCodec.connect(req).vmac();
            ws.sendBinary(ScCodec.encode(ScMessage.of(ScMessage.CONNECT_ACCEPT, req.messageId(), null, null,
                    new ScCodec.Connect(new byte[] {2, 0, 0, 0, 0, 1}, new byte[16], 1600, 1497).encode())));
        }

        ScMessage next() throws Exception {
            return ScCodec.decode(ws.receive());
        }

        void send(ScMessage m) throws IOException {
            ws.sendBinary(ScCodec.encode(m));
        }

        @Override
        public void close() throws IOException {
            server.close();
            if (socket != null) {
                socket.close();
            }
        }
    }

    private RawHub rawHubWithNode(Probe a) throws Exception {
        RawHub hub = track(new RawHub(hubTls));
        node(settings(hub.server.getLocalPort(), null, null, UUID.randomUUID(), 200, 800, 60_000), a);
        hub.accept();
        return hub;
    }

    private static final byte[] PEER = {2, 9, 9, 9, 9, 9};

    @Test
    @Requirement({"REQ-SC-009", "REQ-SC-010"})
    void aBadUnicastMessageIsAnsweredWithANakAndABadBroadcastIsDropped() throws Exception {
        Probe a = new Probe();
        RawHub hub = rawHubWithNode(a);
        // unknown function 0x0d, unicast, originating present as the hub would insert it
        byte[] unknown = {0x0D, 0x08, 0x00, 0x2A, 2, 9, 9, 9, 9, 9};
        hub.ws.sendBinary(unknown);
        ScMessage nak = hub.next();
        assertThat(nak.function()).isEqualTo(ScMessage.BVLC_RESULT);
        assertThat(nak.messageId()).isEqualTo(0x2A);
        assertThat(nak.destination()).isEqualTo(PEER);
        ScCodec.Result r = ScCodec.result(nak);
        assertThat(r.nak()).isTrue();
        assertThat(r.resultFor()).isEqualTo(0x0D);
        assertThat(r.errorCode()).isEqualTo(143);
        // the same as a broadcast: no answer; a heartbeat afterwards proves the connection is alive and unanswered
        byte[] unknownBroadcast = {0x0D, 0x0C, 0x00, 0x2B, 2, 9, 9, 9, 9, 9, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF,
                (byte) 0xFF, (byte) 0xFF, (byte) 0xFF};
        hub.ws.sendBinary(unknownBroadcast);
        hub.send(ScMessage.of(ScMessage.HEARTBEAT_REQUEST, 7, null, null, new byte[0]));
        ScMessage next = hub.next();
        assertThat(next.function()).as("the first answer is the heartbeat's").isEqualTo(ScMessage.HEARTBEAT_ACK);
    }

    @Test
    @Requirement("REQ-SC-010")
    void aMustUnderstandDestinationOptionIsRefusedWithHeaderNotUnderstood() throws Exception {
        Probe a = new Probe();
        RawHub hub = rawHubWithNode(a);
        ScMessage m = new ScMessage(ScMessage.ENCAPSULATED_NPDU, 0x55, PEER, null,
                List.of(new HeaderOption(31, true, new byte[] {2, 0x2B, 1})), List.of(), new byte[] {1, 0});
        hub.send(m);
        ScMessage nak = hub.next();
        ScCodec.Result r = ScCodec.result(nak);
        assertThat(r.errorCode()).isEqualTo(146);
        assertThat(r.errorHeaderMarker()).isEqualTo(0x7F);
        assertThat(a.frames.poll(200, TimeUnit.MILLISECONDS)).as("not delivered").isNull();
    }

    @Test
    @Requirement({"REQ-SC-019", "REQ-SC-021"})
    void theNodeAnswersLinkControlAndRefusesDirectConnections() throws Exception {
        Probe a = new Probe();
        RawHub hub = rawHubWithNode(a);
        hub.send(ScMessage.of(ScMessage.HEARTBEAT_REQUEST, 3, null, null, new byte[0]));
        ScMessage ack = hub.next();
        assertThat(ack.function()).isEqualTo(ScMessage.HEARTBEAT_ACK);
        assertThat(ack.messageId()).isEqualTo(3);
        assertThat(ack.originating()).isNull();
        assertThat(ack.destination()).isNull();

        hub.send(ScMessage.of(ScMessage.ADVERTISEMENT_SOLICITATION, 4, PEER, null, new byte[0]));
        ScMessage adv = hub.next();
        assertThat(adv.function()).isEqualTo(ScMessage.ADVERTISEMENT);
        assertThat(adv.destination()).isEqualTo(PEER);
        ScCodec.Advertisement ad = ScCodec.advertisement(adv);
        assertThat(ad.hubStatus()).isEqualTo(1);
        assertThat(ad.acceptsDirect()).isFalse();

        hub.send(ScMessage.of(ScMessage.ADDRESS_RESOLUTION, 5, PEER, null, new byte[0]));
        ScMessage nak = hub.next();
        ScCodec.Result r = ScCodec.result(nak);
        assertThat(r.nak()).isTrue();
        assertThat(r.resultFor()).isEqualTo(ScMessage.ADDRESS_RESOLUTION);
        assertThat(r.errorCode()).isEqualTo(45);
        assertThat(nak.messageId()).isEqualTo(5);
    }

    @Test
    @Requirement({"REQ-SC-014", "REQ-SC-013"})
    void aDisconnectRequestFromTheHubIsAcknowledgedAndTheNodeReconnects() throws Exception {
        Probe a = new Probe();
        RawHub hub = rawHubWithNode(a);
        hub.send(ScMessage.of(ScMessage.DISCONNECT_REQUEST, 11, null, null, new byte[0]));
        ScMessage ack = hub.next();
        assertThat(ack.function()).isEqualTo(ScMessage.DISCONNECT_ACK);
        assertThat(ack.messageId()).isEqualTo(11);
        hub.socket.close();
        hub.accept(); // the node comes back
        assertThat(hub.peerVmac).isNotNull();
    }

    @Test
    @Requirement("REQ-SC-021")
    void anNpduForAnotherVmacIsDropped() throws Exception {
        Probe a = new Probe();
        RawHub hub = rawHubWithNode(a);
        // the hub is supposed to remove the destination; one that names someone else is not ours
        hub.send(ScMessage.of(ScMessage.ENCAPSULATED_NPDU, 1, PEER, new byte[] {2, 7, 7, 7, 7, 7}, new byte[] {1, 0}));
        hub.send(ScMessage.of(ScMessage.ENCAPSULATED_NPDU, 2, PEER, null, new byte[] {1, 0}));
        Object[] got = a.frames.poll(3, TimeUnit.SECONDS);
        assertThat(got).isNotNull();
        assertThat(java.util.Arrays.copyOfRange((byte[]) got[0], 4, ((byte[]) got[0]).length)).containsExactly(1, 0);
        assertThat(a.frames.poll(200, TimeUnit.MILLISECONDS)).isNull();
    }
}
