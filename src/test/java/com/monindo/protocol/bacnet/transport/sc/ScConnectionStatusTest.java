package com.monindo.protocol.bacnet.transport.sc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.monindo.protocol.bacnet.ErrorCode;
import com.monindo.protocol.bacnet.sctest.TestPki;
import com.monindo.protocol.bacnet.sctest.TestScHub;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import javax.net.ssl.SSLContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * The connection status the Network Port reports: hub connections, failed requests, error codes. The requirement
 * (REQ-SC-041) belongs to bacnet-server, which verifies the object; this checks the transport side that feeds it.
 */
class ScConnectionStatusTest {

    private static final TestPki PKI = TestPki.shared();
    private static final long NOW = Instant.parse("2026-12-09T10:30:15Z").toEpochMilli();
    private static final InstantSource CLOCK = InstantSource.fixed(Instant.ofEpochMilli(NOW));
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

    private static int closedPort() throws IOException {
        try (ServerSocket s = new ServerSocket(0)) {
            return s.getLocalPort();
        }
    }

    private static ScSettings settings(int primary, Integer failover) {
        return new ScSettings(URI.create("wss://127.0.0.1:" + primary),
                failover == null ? null : URI.create("wss://127.0.0.1:" + failover), UUID.randomUUID(), null, nodeTls,
                Duration.ofMillis(200), Duration.ofMillis(400), Duration.ofSeconds(3), Duration.ofSeconds(3),
                Duration.ofSeconds(30), 1600, 1497);
    }

    private ScLink node(ScSettings s) {
        ScLink.Receiver receiver = (datagram, length, source) -> { };
        ScLink.Events events = new ScLink.Events() {
            @Override
            public void onFailure(int errorCode, String detail) { }

            @Override
            public void onHubStatus(int status) { }

            @Override
            public void onDropped(String why) { }
        };
        return track(new ScLink(s, receiver, events, Thread.ofPlatform().daemon().factory(), scheduler, CLOCK).start());
    }

    private static void await(String what, BooleanSupplier c) throws InterruptedException {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (!c.getAsBoolean()) {
            if (System.nanoTime() > end) {
                throw new AssertionError("timed out waiting for " + what);
            }
            Thread.sleep(20);
        }
    }

    @Test
    void aConnectedPrimaryIsReportedWithTheConnectTime() throws Exception {
        TestScHub hub = track(new TestScHub(hubTls));
        ScLink link = node(settings(hub.port(), null));
        await("primary connected", () -> link.primaryHubStatus().state() == ScConnectionStatus.CONNECTED);
        ScConnectionStatus s = link.primaryHubStatus();
        assertThat(s.connectedAtMillis()).isEqualTo(NOW);
        assertThat(s.disconnectedAtMillis()).isEqualTo(ScConnectionStatus.NEVER);
        assertThat(s.errorCode()).isEqualTo(ScConnectionStatus.NO_ERROR);
        assertThat(s.errorDetails()).isEmpty();
        assertThat(link.failoverHubStatus()).as("no failover configured").isNull();
    }

    @Test
    void anUnreachablePrimaryFailsToConnectWithTheSpecificCodeWhileTheFailoverIsUsed() throws Exception {
        TestScHub failover = track(new TestScHub(hubTls));
        ScLink link = node(settings(closedPort(), failover.port()));
        await("failover connected", () -> link.failoverHubStatus().state() == ScConnectionStatus.CONNECTED);
        ScConnectionStatus primary = link.primaryHubStatus();
        assertThat(primary.state()).isEqualTo(ScConnectionStatus.FAILED_TO_CONNECT);
        assertThat(primary.errorCode()).isEqualTo((int) ErrorCode.TCP_CONNECTION_REFUSED.value());
        assertThat(primary.errorDetails()).isEqualTo("tcp-connection-refused");
        assertThat(primary.connectedAtMillis()).as("the attempt time (12.56.Y21)").isEqualTo(NOW);
        assertThat(link.hubStatus()).isEqualTo(2);
    }

    @Test
    void aLostHubConnectionBecomesDisconnectedWithErrors() throws Exception {
        TestScHub hub = track(new TestScHub(hubTls));
        ScLink link = node(settings(hub.port(), null));
        await("primary connected", () -> link.primaryHubStatus().state() == ScConnectionStatus.CONNECTED);
        hub.close();
        await("connection lost", () -> link.primaryHubStatus().state() != ScConnectionStatus.CONNECTED);
        ScConnectionStatus s = link.primaryHubStatus();
        assertThat(s.state()).isIn(ScConnectionStatus.DISCONNECTED_WITH_ERRORS, ScConnectionStatus.FAILED_TO_CONNECT);
        assertThat(s.disconnectedAtMillis()).isEqualTo(NOW);
        assertThat(s.errorCode()).isNotEqualTo(ScConnectionStatus.NO_ERROR);
    }

    @Test
    void errorDetailsAreBoundedAndEscaped() {
        ScConnectionStatus s = new ScConnectionStatus(ScConnectionStatus.FAILED_TO_CONNECT, NOW, NOW, 7,
                "x".repeat(500) + "\u001b[31m");
        assertThat(s.errorDetails()).hasSizeLessThanOrEqualTo(ScConnectionStatus.MAX_DETAILS);
        ScConnectionStatus escaped = new ScConnectionStatus(2, NOW, NOW, 7, "a\nb\u001b[0m");
        assertThat(escaped.errorDetails()).doesNotContain("\n", "\u001b");
        assertThatThrownBy(() -> new ScConnectionStatus(4, NOW, NOW, 7, "")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void theFailedRequestListKeepsOneEntryPerIpAndDropsTheOldestAtTheBound() {
        ScFailedRequests list = new ScFailedRequests();
        int duplicate = (int) ErrorCode.NODE_DUPLICATE_VMAC.value();
        for (int i = 0; i < 40; i++) {
            list.record(new ScFailedRequest(1_000 + i, ip(i), null, null, duplicate, "first"));
        }
        List<ScFailedRequest> all = list.snapshot();
        assertThat(all).hasSize(ScFailedRequests.MAX_ENTRIES);
        assertThat(all.get(0).atMillis()).as("newest first").isEqualTo(1_039);
        assertThat(all).as("the 8 oldest are gone").noneMatch(f -> f.atMillis() < 1_008);
        // the same IP overwrites its entry, whatever the port
        list.record(new ScFailedRequest(9_000, new ScHostPort(null, new byte[] {10, 0, 0, 20}, 9999), new byte[6],
                new byte[16], 184, "second"));
        List<ScFailedRequest> after = list.snapshot();
        assertThat(after).hasSize(ScFailedRequests.MAX_ENTRIES);
        assertThat(after.get(0).errorDetails()).isEqualTo("second");
        assertThat(after.stream().filter(f -> f.peer().ip()[3] == 20)).hasSize(1);
    }

    private static ScHostPort ip(int i) {
        return new ScHostPort(null, new byte[] {10, 0, 0, (byte) i}, 40000 + i);
    }

    @Test
    void theRecordsCopyTheirArraysAndAddressesMapToTheHostNPortForms() {
        byte[] vmac = {2, 0, 0, 0, 0, 1};
        ScFailedRequest f = new ScFailedRequest(1, ip(1), vmac, null, 151, "d");
        vmac[0] = 9;
        assertThat(f.vmac()[0]).isEqualTo((byte) 2);
        f.vmac()[0] = 7;
        assertThat(f.vmac()[0]).isEqualTo((byte) 2);
        ScHostPort v4 = ScHostPort.of(new InetSocketAddress("127.0.0.1", 50050));
        assertThat(v4.ip()).containsExactly(127, 0, 0, 1);
        assertThat(v4.name()).isNull();
        ScHostPort v6 = ScHostPort.of(new InetSocketAddress("::1", 50050));
        assertThat(v6.ip()).as("IPv6 is reported as a literal host name").isNull();
        assertThat(v6.name()).isNotBlank();
        assertThatThrownBy(() -> new ScHostPort("h", new byte[4], 1)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void closeStatusesMapToTheAnnexABCodes() {
        assertThat(ScErrors.closeCode(1000)).isEqualTo((int) ErrorCode.WEBSOCKET_CLOSED_BY_PEER.value());
        assertThat(ScErrors.closeCode(1006)).isEqualTo((int) ErrorCode.WEBSOCKET_CLOSED_ABNORMALLY.value());
        assertThat(ScErrors.closeCode(4000)).isEqualTo((int) ErrorCode.WEBSOCKET_ERROR.value());
        assertThat(ScErrors.normalise(-1)).isEqualTo((int) ErrorCode.OTHER.value());
        assertThat(ScErrors.detail(-1)).isEqualTo("connection failed");
    }
}
