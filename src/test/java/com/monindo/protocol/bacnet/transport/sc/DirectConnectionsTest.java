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
import java.net.ServerSocket;
import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLServerSocket;
import javax.net.ssl.SSLSocket;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Direct connections (Annex AB.4) between library nodes over loopback with real TLS and WebSocket: path selection, hub
 * fallback, Address-Resolution outcomes, the accepting peer's cases A, B and C, and the limits.
 */
class DirectConnectionsTest {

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

    // ---- helpers ------------------------------------------------------------------------------------------------

    private static URI uri(int port) {
        return URI.create("wss://127.0.0.1:" + port);
    }

    private static ScSettings.Direct none() {
        return ScSettings.Direct.NONE;
    }

    private static ScSettings.Direct initiate(int max, Duration idle, Map<String, List<URI>> peers) {
        return new ScSettings.Direct(true, max, idle, peers, null, 0);
    }

    private static ScSettings settings(int hubPort, byte[] vmac, UUID uuid, ScSettings.Direct direct) {
        return new ScSettings(uri(hubPort), null, uuid, vmac, nodeTls, Duration.ofMillis(200), Duration.ofMillis(800),
                Duration.ofSeconds(3), Duration.ofSeconds(3), Duration.ofSeconds(60), 1600, 1497, direct);
    }

    /** The direct-connection listener of a node: TLS, WebSocket upgrade with {@code dc.bsc.bacnet.org}, then the node. */
    private final class Listener implements AutoCloseable {
        final SSLServerSocket server;
        final AtomicReference<ScLink> target = new AtomicReference<>();

        Listener() throws IOException {
            server = (SSLServerSocket) nodeTls.getServerSocketFactory().createServerSocket(0, 50,
                    InetAddress.getLoopbackAddress());
            server.setSSLParameters(ScTls.parameters(null, false));
            Thread t = new Thread(this::acceptLoop, "test-dc-listener");
            t.setDaemon(true);
            t.start();
        }

        int port() {
            return server.getLocalPort();
        }

        URI uri() {
            return DirectConnectionsTest.uri(port());
        }

        private void acceptLoop() {
            while (!server.isClosed()) {
                try {
                    SSLSocket s = (SSLSocket) server.accept();
                    Thread t = new Thread(() -> serve(s), "test-dc-conn");
                    t.setDaemon(true);
                    t.start();
                } catch (IOException e) {
                    return;
                }
            }
        }

        private void serve(SSLSocket s) {
            try {
                s.setSoTimeout(10_000);
                s.startHandshake();
                BufferedInputStream in = new BufferedInputStream(s.getInputStream());
                WsHandshake.server(in, s.getOutputStream(), WsHandshake.DIRECT_SUBPROTOCOL);
                WsConnection ws = new WsConnection(in, s.getOutputStream(), false, 1600);
                ScLink link = target.get();
                if (link == null) {
                    s.close();
                    return;
                }
                link.direct().accept(ws, s);
            } catch (IOException e) {
                try {
                    s.close();
                } catch (IOException ignored) {
                    // closed
                }
            }
        }

        @Override
        public void close() throws IOException {
            server.close();
        }
    }

    private static final class Probe implements ScLink.Receiver, ScLink.Events {
        final BlockingQueue<Object[]> frames = new LinkedBlockingQueue<>();
        final List<String> failures = new CopyOnWriteArrayList<>();
        final List<String> drops = new CopyOnWriteArrayList<>();

        @Override
        public void onFrame(byte[] datagram, int length, BACnetAddress source) {
            frames.add(new Object[] {datagram.clone(), source});
        }

        @Override
        public void onFailure(int errorCode, String detail) {
            failures.add(detail);
        }

        @Override
        public void onHubStatus(int status) {
            // not asserted here
        }

        @Override
        public void onDropped(String why) {
            drops.add(why);
        }

        /** The NPDU and the source VMAC of the next frame, or {@code null} when none comes in time. */
        Object[] next(long ms) throws InterruptedException {
            Object[] f = frames.poll(ms, TimeUnit.MILLISECONDS);
            if (f == null) {
                return null;
            }
            byte[] d = (byte[]) f[0];
            return new Object[] {Arrays.copyOfRange(d, 4, d.length), ((BACnetAddress) f[1]).vmac()};
        }
    }

    private ScLink node(ScSettings s, Probe p, Listener l) {
        ScLink link = track(new ScLink(s, p, p, Thread.ofPlatform().daemon().factory(), scheduler).start());
        if (l != null) {
            l.target.set(link);
        }
        return link;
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

    private static byte[] unicast(byte[] npdu) {
        return BvlcCodec.wrap(Bvlc.ORIGINAL_UNICAST_NPDU, npdu);
    }

    private static byte[] broadcast(byte[] npdu) {
        return BvlcCodec.wrap(Bvlc.ORIGINAL_BROADCAST_NPDU, npdu);
    }

    private static final byte[] N1 = {1, 0, 0x10, 1};
    private static final byte[] N2 = {1, 0, 0x10, 2};
    private static final byte[] N3 = {1, 0, 0x10, 3};

    private static void expect(Probe p, byte[] npdu, byte[] fromVmac) throws InterruptedException {
        Object[] f = p.next(5_000);
        assertThat(f).as("a frame arrives").isNotNull();
        assertThat((byte[]) f[0]).isEqualTo(npdu);
        assertThat((byte[]) f[1]).isEqualTo(fromVmac);
    }

    private static int npdus(TestScHub hub) {
        return hub.forwarded(ScMessage.ENCAPSULATED_NPDU);
    }

    // ---- path selection and fallback ----------------------------------------------------------------------------

    @Test
    @Requirement({"REQ-SC-028", "REQ-SC-029", "REQ-SC-030", "REQ-SC-032"})
    void unicastGoesDirectOnceResolvedBroadcastStaysOnTheHubAndTheHubIsTheFallback() throws Exception {
        TestScHub hub = track(new TestScHub(hubTls));
        Listener l = track(new Listener());
        Probe a = new Probe();
        Probe b = new Probe();
        ScLink nb = node(settings(hub.port(), null, UUID.randomUUID(), none().accepting(List.of(l.uri()), 4)), b, l);
        ScLink na = node(settings(hub.port(), null, UUID.randomUUID(),
                initiate(4, Duration.ofSeconds(600), Map.of())), a, null);
        await("both on the hub", () -> na.hubStatus() == 1 && nb.hubStatus() == 1, 10_000);
        byte[] av = na.vmac();
        byte[] bv = nb.vmac();

        // the first unicast goes by the hub; it starts the resolution through the hub and then the dial
        na.send(unicast(N1), BACnetAddress.sc(bv));
        expect(b, N1, av);
        await("direct connection up on both sides", () -> na.direct().connections() == 1
                && nb.direct().connections() == 1, 10_000);
        assertThat(hub.forwarded(ScMessage.ADDRESS_RESOLUTION)).isEqualTo(1);
        assertThat(hub.forwarded(ScMessage.ADDRESS_RESOLUTION_ACK)).isEqualTo(1);
        assertThat(nb.direct().accepting()).isTrue();

        // the status of the live connection, as the Network Port reports it (REQ-SC-041): the initiator knows the URI
        // it dialled, the acceptor reports an empty URI (12.56.Y22); both know the peer's address, VMAC and UUID
        ScPeerStatus initiated = na.directConnectionStatus().get(0);
        assertThat(na.directConnectionStatus()).hasSize(1);
        assertThat(initiated.status().state()).isEqualTo(ScConnectionStatus.CONNECTED);
        assertThat(initiated.status().connectedAtMillis()).isPositive();
        assertThat(initiated.status().disconnectedAtMillis()).isEqualTo(ScConnectionStatus.NEVER);
        assertThat(initiated.uri()).isEqualTo(l.uri().toString());
        assertThat(initiated.peer().ip()).containsExactly(127, 0, 0, 1);
        assertThat(initiated.peer().port()).isEqualTo(l.port());
        assertThat(initiated.vmac()).isEqualTo(bv);
        assertThat(initiated.uuid()).hasSize(16);
        ScPeerStatus accepted = nb.directConnectionStatus().get(0);
        assertThat(accepted.status().state()).isEqualTo(ScConnectionStatus.CONNECTED);
        assertThat(accepted.uri()).isEmpty();
        assertThat(accepted.vmac()).isEqualTo(av);

        // unicast in both directions now bypasses the hub
        int relayed = npdus(hub);
        na.send(unicast(N2), BACnetAddress.sc(bv));
        expect(b, N2, av);
        nb.send(unicast(N3), BACnetAddress.sc(av));
        expect(a, N3, bv);
        assertThat(npdus(hub)).as("no NPDU went through the hub").isEqualTo(relayed);

        // a broadcast always uses the hub
        na.broadcast(broadcast(N1));
        expect(b, N1, av);
        assertThat(npdus(hub)).isEqualTo(relayed + 1);

        // the direct connection ends: unicast continues through the hub
        nb.direct().close();
        await("direct connection gone", () -> na.direct().connections() == 0, 10_000);
        ScPeerStatus ended = na.directConnectionStatus().get(0);
        assertThat(ended.status().state()).as("an ended connection stays in the list")
                .isIn(ScConnectionStatus.NOT_CONNECTED, ScConnectionStatus.DISCONNECTED_WITH_ERRORS);
        assertThat(ended.status().disconnectedAtMillis()).isPositive();
        assertThat(ended.status().connectedAtMillis()).isEqualTo(initiated.status().connectedAtMillis());
        relayed = npdus(hub);
        na.send(unicast(N2), BACnetAddress.sc(bv));
        expect(b, N2, av);
        assertThat(npdus(hub)).as("the hub carried it").isEqualTo(relayed + 1);
    }

    @Test
    void aNodeWhoseListenerIsGoneAdvertisesNoDirectConnections() throws Exception {
        TestScHub hub = track(new TestScHub(hubTls));
        Probe b = new Probe();
        ScLink nb = node(settings(hub.port(), null, UUID.randomUUID(), none().accepting(List.of(uri(1)), 4)), b, null);
        assertThat(nb.direct().accepting()).isTrue();

        nb.direct().stopAccepting();

        assertThat(nb.direct().accepting()).isFalse();
    }

    @Test
    @Requirement({"REQ-SC-030", "REQ-SC-032"})
    void aPeerThatDoesNotAcceptDirectConnectionsIsAskedOnceAndTrafficStaysOnTheHub() throws Exception {
        TestScHub hub = track(new TestScHub(hubTls));
        Probe a = new Probe();
        Probe b = new Probe();
        ScLink nb = node(settings(hub.port(), null, UUID.randomUUID(), none()), b, null);
        ScLink na = node(settings(hub.port(), null, UUID.randomUUID(),
                initiate(4, Duration.ofSeconds(600), Map.of())), a, null);
        await("both on the hub", () -> na.hubStatus() == 1 && nb.hubStatus() == 1, 10_000);

        na.send(unicast(N1), BACnetAddress.sc(nb.vmac()));
        expect(b, N1, na.vmac());
        await("the NAK came back through the hub", () -> hub.forwarded(ScMessage.BVLC_RESULT) == 1, 10_000);
        for (int i = 0; i < 3; i++) {
            na.send(unicast(N2), BACnetAddress.sc(nb.vmac()));
            expect(b, N2, na.vmac());
        }
        assertThat(hub.forwarded(ScMessage.ADDRESS_RESOLUTION)).as("asked once, then a negative entry").isEqualTo(1);
        assertThat(na.direct().connections()).isZero();
        assertThat(nb.direct().accepting()).isFalse();
    }

    @Test
    @Requirement("REQ-SC-030")
    void aPeerThatAcceptsButKnowsNoUriGetsNoDirectConnection() throws Exception {
        TestScHub hub = track(new TestScHub(hubTls));
        Probe a = new Probe();
        Probe b = new Probe();
        ScLink nb = node(settings(hub.port(), null, UUID.randomUUID(), none().accepting(List.of(), 4)), b, null);
        ScLink na = node(settings(hub.port(), null, UUID.randomUUID(),
                initiate(4, Duration.ofSeconds(600), Map.of())), a, null);
        await("both on the hub", () -> na.hubStatus() == 1 && nb.hubStatus() == 1, 10_000);

        na.send(unicast(N1), BACnetAddress.sc(nb.vmac()));
        expect(b, N1, na.vmac());
        await("the empty answer came back", () -> hub.forwarded(ScMessage.ADDRESS_RESOLUTION_ACK) == 1, 10_000);
        na.send(unicast(N2), BACnetAddress.sc(nb.vmac()));
        expect(b, N2, na.vmac());
        assertThat(hub.forwarded(ScMessage.ADDRESS_RESOLUTION)).isEqualTo(1);
        assertThat(na.direct().connections()).isZero();
    }

    @Test
    @Requirement({"REQ-SC-028", "REQ-SC-032", "SEC-ERR-002"})
    void aListenerThatCannotBeReachedLeavesTheHubPathWorking() throws Exception {
        TestScHub hub = track(new TestScHub(hubTls));
        int dead;
        try (ServerSocket s = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            dead = s.getLocalPort();
        }
        Probe a = new Probe();
        Probe b = new Probe();
        // ws:// is never dialled; the wss:// one is refused: the hub is all that is left
        ScLink nb = node(settings(hub.port(), null, UUID.randomUUID(),
                none().accepting(List.of(URI.create("ws://127.0.0.1:" + dead), uri(dead)), 4)), b, null);
        ScLink na = node(settings(hub.port(), null, UUID.randomUUID(),
                initiate(4, Duration.ofSeconds(600), Map.of())), a, null);
        await("both on the hub", () -> na.hubStatus() == 1 && nb.hubStatus() == 1, 10_000);

        na.send(unicast(N1), BACnetAddress.sc(nb.vmac()));
        expect(b, N1, na.vmac());
        await("the failed dial is reported", () -> !a.failures.isEmpty(), 10_000);
        na.send(unicast(N2), BACnetAddress.sc(nb.vmac()));
        expect(b, N2, na.vmac());
        assertThat(na.direct().connections()).isZero();
        assertThat(a.failures).anyMatch(f -> f.contains("direct connection to"));
        assertThat(a.failures).as("no URI: the peer advertised it").noneMatch(f -> f.contains("wss://"));
        // the failed dial is listed with the URI, the specific code and no peer fields (12.56.Y22)
        assertThat(na.directConnectionStatus()).singleElement().satisfies(f -> {
            assertThat(f.status().state()).isEqualTo(ScConnectionStatus.FAILED_TO_CONNECT);
            assertThat(f.status().errorCode()).isEqualTo(194); // tcp-connection-refused
            assertThat(f.status().errorDetails()).isEqualTo("tcp-connection-refused");
            assertThat(f.uri()).isEqualTo(uri(dead).toString());
            assertThat(f.peer()).isNull();
            assertThat(f.vmac()).isNull();
            assertThat(f.uuid()).isNull();
        });
    }

    @Test
    @Requirement("REQ-SC-028")
    void configuredUrisAreUsedWithoutAddressResolutionAndBeforeTheOnesAPeerAdvertises() throws Exception {
        TestScHub hub = track(new TestScHub(hubTls));
        Listener l = track(new Listener());
        byte[] bv = {2, 0, 0, 0, 0, 0x0B};
        Probe a = new Probe();
        Probe b = new Probe();
        // B advertises a dead URI; A is configured with the live one
        ScLink nb = node(settings(hub.port(), bv, UUID.randomUUID(),
                none().accepting(List.of(uri(1)), 4)), b, l);
        ScLink na = node(settings(hub.port(), null, UUID.randomUUID(),
                initiate(4, Duration.ofSeconds(600), Map.of(Hex.hex(bv), List.of(l.uri())))), a, null);
        await("both on the hub", () -> na.hubStatus() == 1 && nb.hubStatus() == 1, 10_000);

        na.send(unicast(N1), BACnetAddress.sc(bv));
        expect(b, N1, na.vmac());
        await("direct connection up", () -> na.direct().connections() == 1, 10_000);
        assertThat(hub.forwarded(ScMessage.ADDRESS_RESOLUTION)).as("no resolution needed").isZero();
    }

    // ---- limits and idle close ----------------------------------------------------------------------------------

    @Test
    @Requirement("REQ-SC-028")
    void theNumberOfDirectConnectionsTheNodeOpensIsBounded() throws Exception {
        TestScHub hub = track(new TestScHub(hubTls));
        Listener lb = track(new Listener());
        Listener lc = track(new Listener());
        Probe a = new Probe();
        Probe b = new Probe();
        Probe c = new Probe();
        ScLink nb = node(settings(hub.port(), null, UUID.randomUUID(), none().accepting(List.of(lb.uri()), 4)), b, lb);
        ScLink nc = node(settings(hub.port(), null, UUID.randomUUID(), none().accepting(List.of(lc.uri()), 4)), c, lc);
        ScLink na = node(settings(hub.port(), null, UUID.randomUUID(),
                initiate(1, Duration.ofSeconds(600), Map.of())), a, null);
        await("all on the hub", () -> na.hubStatus() == 1 && nb.hubStatus() == 1 && nc.hubStatus() == 1, 10_000);

        na.send(unicast(N1), BACnetAddress.sc(nb.vmac()));
        expect(b, N1, na.vmac());
        await("first direct connection", () -> na.direct().connections() == 1, 10_000);
        na.send(unicast(N2), BACnetAddress.sc(nc.vmac()));
        expect(c, N2, na.vmac());
        Thread.sleep(500);
        assertThat(na.direct().connections()).as("the limit of one").isEqualTo(1);
        assertThat(nc.direct().connections()).isZero();
        assertThat(hub.forwarded(ScMessage.ADDRESS_RESOLUTION)).as("no resolution past the limit").isEqualTo(1);
    }

    @Test
    @Requirement("REQ-SC-032")
    void anIdleDirectConnectionIsClosedAndTheNextUnicastOpensItAgain() throws Exception {
        TestScHub hub = track(new TestScHub(hubTls));
        Listener l = track(new Listener());
        Probe a = new Probe();
        Probe b = new Probe();
        ScLink nb = node(settings(hub.port(), null, UUID.randomUUID(), none().accepting(List.of(l.uri()), 4)), b, l);
        ScLink na = node(settings(hub.port(), null, UUID.randomUUID(),
                initiate(4, Duration.ofSeconds(1), Map.of())), a, null);
        await("both on the hub", () -> na.hubStatus() == 1 && nb.hubStatus() == 1, 10_000);

        na.send(unicast(N1), BACnetAddress.sc(nb.vmac()));
        expect(b, N1, na.vmac());
        await("direct connection up", () -> na.direct().connections() == 1, 10_000);
        await("idle close", () -> na.direct().connections() == 0 && nb.direct().connections() == 0, 15_000);
        assertThat(a.failures).as("an idle close is not a failure").noneMatch(f -> f.contains("lost"));

        na.send(unicast(N2), BACnetAddress.sc(nb.vmac())); // by the hub; resolved already, so it dials again
        expect(b, N2, na.vmac());
        await("direct connection again", () -> na.direct().connections() == 1, 10_000);
    }

    // ---- the accepting peer: cases A, B and C -------------------------------------------------------------------

    private ScDial.Opened raw(Listener l, byte[] vmac, UUID uuid) throws IOException {
        ScSettings s = settings(1, null, uuid, none());
        return ScDial.open(s, l.uri(), WsHandshake.DIRECT_SUBPROTOCOL, vmac, 1, sock -> { }, () -> false);
    }

    private static int errorOf(ScTransportException e) {
        return e.errorCode();
    }

    @Test
    @Requirement("REQ-SC-031")
    void theAcceptingPeerAppliesCasesAAndBAndCAndTheConnectionLimit() throws Exception {
        TestScHub hub = track(new TestScHub(hubTls));
        Listener l = track(new Listener());
        Probe p = new Probe();
        ScLink n = node(settings(hub.port(), null, UUID.randomUUID(), none().accepting(List.of(l.uri()), 2)), p, l);
        UUID u1 = UUID.randomUUID();
        UUID u2 = UUID.randomUUID();
        byte[] v1 = {2, 1, 1, 1, 1, 1};
        byte[] v1b = {2, 1, 1, 1, 1, 9};
        byte[] v2 = {2, 2, 2, 2, 2, 2};

        // case A: a new UUID and a free VMAC are accepted; the Accept carries the node's own VMAC
        ScDial.Opened first = raw(l, v1, u1);
        assertThat(first.peer().vmac()).isEqualTo(n.vmac());
        await("one connection", () -> n.direct().connections() == 1, 5_000);

        // case B: the same UUID again, with another VMAC, replaces the old connection, which gets a Disconnect-Request
        ScDial.Opened second = raw(l, v1b, u1);
        ScMessage bye = ScCodec.decode(first.ws().receive());
        assertThat(bye.function()).isEqualTo(ScMessage.DISCONNECT_REQUEST);
        first.ws().sendBinary(ScCodec.encode(ScMessage.of(ScMessage.DISCONNECT_ACK, bye.messageId(), null, null,
                new byte[0])));
        await("the old connection is gone", () -> n.direct().connections() == 1, 5_000);

        // case C: another UUID with a VMAC that is in use, and the node's own VMAC, are refused with 151
        assertThatThrownBy(() -> raw(l, v1b, u2)).isInstanceOfSatisfying(ScTransportException.class,
                e -> assertThat(errorOf(e)).isEqualTo(151));
        assertThatThrownBy(() -> raw(l, n.vmac(), u2)).isInstanceOfSatisfying(ScTransportException.class,
                e -> assertThat(errorOf(e)).isEqualTo(151));
        assertThat(n.direct().connections()).as("a refusal touches only the refused connection").isEqualTo(1);
        // both refusals came from 127.0.0.1: one entry, overwritten by the latest (12.56.Y23); the node's own VMAC
        assertThat(n.directFailedRequests().snapshot()).singleElement().satisfies(f -> {
            assertThat(f.errorCode()).isEqualTo(151);
            assertThat(f.errorDetails()).isEqualTo("node-duplicate-vmac");
            assertThat(f.peer().ip()).containsExactly(127, 0, 0, 1);
            assertThat(f.vmac()).isEqualTo(n.vmac());
            assertThat(f.uuid()).hasSize(16);
            assertThat(f.atMillis()).isPositive();
        });

        // UUID of one connection, VMAC of another: refused, neither is touched
        ScDial.Opened other = raw(l, v2, u2);
        await("two connections", () -> n.direct().connections() == 2, 5_000);
        assertThatThrownBy(() -> raw(l, v2, u1)).isInstanceOfSatisfying(ScTransportException.class,
                e -> assertThat(errorOf(e)).isEqualTo(151));
        assertThat(n.direct().connections()).isEqualTo(2);

        // the limit of two: a third node is closed without an answer
        assertThatThrownBy(() -> raw(l, new byte[] {2, 3, 3, 3, 3, 3}, UUID.randomUUID()))
                .as("closed without an answer, not a duplicate-VMAC refusal").isInstanceOf(IOException.class)
                .isNotInstanceOf(ScTransportException.class);
        assertThat(n.direct().connections()).isEqualTo(2);
        ScDial.closeQuietly(second.socket());
        ScDial.closeQuietly(other.socket());
    }

    // ---- traffic on a direct connection -------------------------------------------------------------------------

    @Test
    @Requirement({"REQ-SC-029", "REQ-SC-030"})
    void onlyUnicastWithNoVmacsIsDeliveredOnADirectConnectionAndTheSourceIsTheConnectionPeer() throws Exception {
        TestScHub hub = track(new TestScHub(hubTls));
        Listener l = track(new Listener());
        Probe p = new Probe();
        ScLink n = node(settings(hub.port(), null, UUID.randomUUID(), none().accepting(List.of(l.uri()), 2)), p, l);
        byte[] v = {2, 7, 7, 7, 7, 7};
        ScDial.Opened o = raw(l, v, UUID.randomUUID());
        await("connected", () -> n.direct().connections() == 1, 5_000);

        // a broadcast, and a message addressed to some VMAC, are discarded (AB.4.2)
        o.ws().sendBinary(ScCodec.encode(ScMessage.of(ScMessage.ENCAPSULATED_NPDU, 1, null,
                ScMessage.broadcastVmac(), N1)));
        o.ws().sendBinary(ScCodec.encode(ScMessage.of(ScMessage.ENCAPSULATED_NPDU, 2, null,
                new byte[] {2, 9, 9, 9, 9, 9}, N1)));
        // a unicast carrying someone else's originating VMAC is delivered as from the connection's peer
        o.ws().sendBinary(ScCodec.encode(ScMessage.of(ScMessage.ENCAPSULATED_NPDU, 3,
                new byte[] {2, 6, 6, 6, 6, 6}, null, N2)));
        expect(p, N2, v);
        assertThat(p.frames).as("nothing else was delivered").isEmpty();
        assertThat(p.drops).hasSize(2);

        // Address-Resolution on the direct connection is answered with the node's URIs
        o.ws().sendBinary(ScCodec.encode(ScMessage.of(ScMessage.ADDRESS_RESOLUTION, 4, null, null, new byte[0])));
        ScMessage answer = ScCodec.decode(o.ws().receive());
        assertThat(answer.function()).isEqualTo(ScMessage.ADDRESS_RESOLUTION_ACK);
        assertThat(answer.messageId()).isEqualTo(4);
        assertThat(ScCodec.uris(answer)).containsExactly(l.uri().toString());
        ScDial.closeQuietly(o.socket());
    }

    @Test
    @Requirement("REQ-SC-029")
    void aNodeThatDoesNotAcceptDirectConnectionsClosesOneThatIsHandedToIt() throws Exception {
        TestScHub hub = track(new TestScHub(hubTls));
        Listener l = track(new Listener());
        Probe p = new Probe();
        ScLink n = node(settings(hub.port(), null, UUID.randomUUID(), none()), p, l);
        assertThatThrownBy(() -> raw(l, new byte[] {2, 4, 4, 4, 4, 4}, UUID.randomUUID()))
                .isInstanceOf(IOException.class);
        assertThat(n.direct().connections()).isZero();
    }
}
