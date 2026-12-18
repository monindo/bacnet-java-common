package com.monindo.protocol.bacnet.node;

import static org.assertj.core.api.Assertions.assertThat;

import com.monindo.protocol.bacnet.anomaly.AnomalyLog;
import com.monindo.protocol.bacnet.anomaly.AnomalyReplay;
import com.monindo.protocol.bacnet.anomaly.AnomalyReport;
import com.monindo.protocol.bacnet.diagnostics.DiagnosticEvent;
import com.monindo.protocol.bacnet.kb.Hex;
import com.monindo.protocol.bacnet.kb.Requirement;
import com.monindo.protocol.bacnet.node.internal.DefaultBACnetNode;
import com.monindo.protocol.bacnet.support.FrameRedaction;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** A node with anomaly reports: what it logs for a malformed frame, and what it logs without them. */
@Requirement("SEC-ERR-003")
class NodeAnomalyReportTest {

    /** A Who-Is whose NPDU claims protocol version 2. */
    private static final byte[] BAD_VERSION = Hex.bytes("810a0008" + "0200" + "1008");
    /** A BVLC that announces more octets than the datagram has. */
    private static final byte[] BAD_LENGTH = Hex.bytes("810a0020" + "0100" + "1008");

    private final List<DiagnosticEvent> events = new CopyOnWriteArrayList<>();
    private AnomalyLog log;
    private DatagramSocket peer;
    private BACnetNode node;

    @BeforeEach
    void setUp() throws Exception {
        log = AnomalyLog.capture();
        peer = new DatagramSocket(0, InetAddress.getLoopbackAddress());
    }

    @AfterEach
    void tearDown() {
        if (node != null) {
            node.close();
        }
        peer.close();
        log.close();
    }

    @Test
    void aMalformedFrameIsLoggedAsAReportThatTheEventNames() throws Exception {
        start(true);
        send(BAD_VERSION);
        String line = log.line(0);
        AnomalyReport report = AnomalyLog.parse(line);
        waitFor(() -> !events.isEmpty());
        DiagnosticEvent event = events.get(0);
        assertThat(event.kind()).isEqualTo(DiagnosticEvent.Kind.MALFORMED_DATAGRAM);
        assertThat(event.detail()).endsWith("(report " + report.id() + ")");
        assertThat(line).contains("https://github.com/monindo/bacnet-java-common/issues/new?");
        assertThat(report.role()).isEqualTo("node");
        assertThat(report.dataLink()).isEqualTo("bip");
        assertThat(report.event().stage()).isEqualTo("npdu");
        assertThat(report.frameAtFault().octets()).isEqualTo(BAD_VERSION);
        assertThat(line).contains("\"address\":\"192.0.2.10:" + peer.getLocalPort() + "\"");
        AnomalyReplay.Outcome outcome = AnomalyReplay.replay(report);
        assertThat(outcome).isInstanceOf(AnomalyReplay.Outcome.Refused.class);
        assertThat(outcome.stage()).isEqualTo("npdu");
    }

    @Test
    void aBvlcLengthMismatchIsReported() throws Exception {
        start(true);
        send(BAD_LENGTH);
        AnomalyReport report = log.report(0);
        assertThat(report.event().kind()).isEqualTo("BVLC_LENGTH_MISMATCH");
        assertThat(report.event().stage()).isEqualTo("bvlc");
    }

    @Test
    void withoutTheOptionNothingIsLoggedAndTheEventIsUnchanged() throws Exception {
        start(false);
        send(BAD_VERSION);
        waitFor(() -> !events.isEmpty());
        assertThat(events.get(0).detail()).doesNotContain("(report");
        Thread.sleep(100);
        assertThat(log.lines()).isEmpty();
    }

    @Test
    void parametersDecodedOffTheReceiveThreadAreReportedAlone() throws Exception {
        start(true);
        DefaultBACnetNode n = (DefaultBACnetNode) node;
        String detail = n.reportedParameters(DiagnosticEvent.Kind.MALFORMED_DATAGRAM, null,
                "read-property: tag 4 length 4 exceeds the 1 octets left", FrameRedaction.ServicePdu.COMPLEX_ACK, 12,
                Hex.bytes("0c02000008" + "1955" + "3e4442"));
        assertThat(detail).contains("(report ");
        AnomalyReport report = log.report(0);
        assertThat(report.frameAtFault().layer()).isEqualTo("service");
        assertThat(report.dataLink()).isEqualTo("bip");
        // other kinds of event are no anomaly of the peer
        assertThat(n.reportedParameters(DiagnosticEvent.Kind.RATE_LIMITED, null, "limit",
                FrameRedaction.ServicePdu.COMPLEX_ACK, 12, Hex.bytes("0c"))).isEqualTo("limit");
    }

    @Test
    void withoutTheOptionParametersAreNotReported() throws Exception {
        start(false);
        assertThat(((DefaultBACnetNode) node).reportedParameters(DiagnosticEvent.Kind.MALFORMED_DATAGRAM, null,
                "bad", FrameRedaction.ServicePdu.COMPLEX_ACK, 12, Hex.bytes("0c"))).isEqualTo("bad");
    }

    private void start(boolean reports) throws Exception {
        node = BACnetNode.builder()
                .bindAddress(InetAddress.getLoopbackAddress())
                .port(0)
                .broadcastAddress(InetAddress.getLoopbackAddress())
                .broadcastPort(peer.getLocalPort())
                .apduTimeout(Duration.ofSeconds(5))
                .diagnosticListener(events::add)
                .anomalyReports(reports)
                .build();
        node.start();
    }

    private void send(byte[] datagram) throws Exception {
        peer.send(new DatagramPacket(datagram, datagram.length, node.localAddress().orElseThrow()));
    }

    private static void waitFor(BooleanSupplier condition) throws InterruptedException {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (!condition.getAsBoolean() && System.nanoTime() < end) {
            Thread.sleep(10);
        }
        assertThat(condition.getAsBoolean()).as("in time").isTrue();
    }
}
