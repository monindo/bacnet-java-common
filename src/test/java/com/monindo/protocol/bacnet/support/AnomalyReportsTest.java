package com.monindo.protocol.bacnet.support;

import static com.monindo.protocol.bacnet.support.FrameRedactionTest.bvlc;
import static org.assertj.core.api.Assertions.assertThat;

import com.monindo.protocol.bacnet.BACnetAddress;
import com.monindo.protocol.bacnet.anomaly.AnomalyReplay;
import com.monindo.protocol.bacnet.anomaly.AnomalyReport;
import com.monindo.protocol.bacnet.diagnostics.DiagnosticEvent.Kind;
import com.monindo.protocol.bacnet.kb.Hex;
import com.monindo.protocol.bacnet.kb.Requirement;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/** The anomaly report lines: their text, their JSON, and their bounds. */
@Requirement("SEC-ERR-003")
class AnomalyReportsTest {

    /** A ReadProperty-ACK cut inside its value. */
    private static final byte[] CUT_ACK = bvlc("0100" + "30010c" + "0c02000008" + "1955" + "3e4442");
    private static final String DETAIL = "read-property: tag 4 length 4 exceeds the 1 octets left";
    private static final Pattern ID = Pattern.compile("\\(report ([0-9a-f]{8})\\)$");

    private final List<String> lines = new CopyOnWriteArrayList<>();
    private final AtomicLong clock = new AtomicLong(1_000_000_000L);
    private final AnomalyReports reports = new AnomalyReports(Runnable::run, lines::add,
            Map.of("decodeMaxDepth", 32, "decodeMaxValues", 10_000), clock::get);

    @Test
    void aReportIsOneLineThatAsksForAnIssueThenHoldsAValidReport() throws Exception {
        String detail = report("client", peer("10.1.2.3"), DETAIL, null, CUT_ACK);
        String id = id(detail);
        assertThat(detail).startsWith(DETAIL);
        assertThat(lines).hasSize(1);
        String line = lines.get(0);
        assertThat(line).doesNotContain("\n", "\r", "10.1.2.3")
                .startsWith("BACnet anomaly report " + id + " (MALFORMED_DATAGRAM). Please report it: open "
                        + "https://github.com/monindo/bacnet-java-client/issues/new?template=protocol-anomaly.yml"
                        + "&title=Protocol+anomaly+service%2FMALFORMED_DATAGRAM%2Fread-property%2F")
                .contains(" and paste this whole line (passwords, texts and addresses are removed). {");
        AnomalyReport r = parse(line);
        assertThat(r.id()).isEqualTo(id);
        assertThat(r.security()).isFalse();
        assertThat(r.role()).isEqualTo("client");
        assertThat(r.dataLink()).isEqualTo("bip");
        assertThat(r.event().stage()).isEqualTo("service");
        assertThat(r.event().pduType()).hasValue("complex-ack");
        assertThat(r.event().service()).hasValue("read-property");
        assertThat(r.event().message()).isEqualTo(DETAIL);
        assertThat(r.frameAtFault().octets()).isEqualTo(CUT_ACK);
        assertThat(r.settings()).containsEntry("decodeMaxDepth", 32L);
        assertThat(json(line)).contains("\"peer\":{\"address\":\"192.0.2.10:47808\"}");
        // the maintainers' replay of the logged frame stops where the report says
        AnomalyReplay.Outcome outcome = AnomalyReplay.replay(r);
        assertThat(outcome).isInstanceOf(AnomalyReplay.Outcome.Refused.class);
        assertThat(outcome.stage()).isEqualTo(r.event().stage());
    }

    @Test
    void theLinkGoesToTheRepositoryOfTheRole() throws Exception {
        report("server", peer("10.1.2.3"), "a", null, CUT_ACK);
        report("node", peer("10.1.2.3"), "b", null, CUT_ACK);
        assertThat(lines.get(0)).contains("https://github.com/monindo/bacnet-java-server/issues/new?");
        assertThat(lines.get(1)).contains("https://github.com/monindo/bacnet-java-common/issues/new?");
    }

    @Test
    void anExceptionThatEscapedADecoderIsReportedPrivately() throws Exception {
        String detail = report("client", peer("10.1.2.3"), "unexpected IllegalStateException", failure(), CUT_ACK);
        String line = lines.get(0);
        assertThat(line).startsWith("BACnet anomaly report " + id(detail) + " (MALFORMED_DATAGRAM): possible security"
                        + " issue in the library. Do not open a public issue: send this whole line privately, as "
                        + "https://github.com/monindo/bacnet-java-client/security/policy says. {")
                .doesNotContain("issues/new");
        AnomalyReport r = parse(line);
        assertThat(r.security()).isTrue();
        assertThat(r.event().site()).hasValue("AnomalyReportsTest.failure");
        assertThat(json(line)).contains("\"stack\":[\"com.monindo.protocol.bacnet.support.AnomalyReportsTest.failure:");
    }

    @Test
    void theSameAnomalyIsLoggedOnceThenAgainAfterAnHourWithItsCount() throws Exception {
        String first = report("client", peer("10.1.2.3"), DETAIL, null, CUT_ACK);
        String second = report("client", peer("10.1.2.4"), DETAIL.replace("1 octets", "2 octets"), null, CUT_ACK);
        assertThat(lines).hasSize(1);
        assertThat(id(second)).isEqualTo(id(first));
        clock.addAndGet(TimeUnit.HOURS.toNanos(1));
        String third = report("client", peer("10.1.2.3"), DETAIL, null, CUT_ACK);
        assertThat(lines).hasSize(2);
        assertThat(id(third)).isNotEqualTo(id(first));
        assertThat(json(lines.get(1))).endsWith(",\"occurrences\":3}");
    }

    @Test
    void eachVendorGetsItsOwnReportWithTheIdentityOfItsDevice() throws Exception {
        BACnetAddress a = peer("10.1.2.3");
        BACnetAddress b = peer("10.1.2.4");
        reports.identities(p -> p.equals(a)
                ? new AnomalyReports.PeerIdentity(8, 5, 1476, "both", 22, "Example\u001b[31m", "EX-100",
                "4.2.1", "x".repeat(100))
                : new AnomalyReports.PeerIdentity(9, 7, -1, null, -1, null, null, null, null));
        report("client", a, DETAIL, null, CUT_ACK);
        report("client", b, DETAIL, null, CUT_ACK);
        report("client", a, DETAIL, null, CUT_ACK);
        assertThat(lines).hasSize(2);
        assertThat(json(lines.get(0))).contains("\"peer\":{\"address\":\"192.0.2.10:47808\",\"deviceInstance\":8,"
                + "\"vendorId\":5,\"maxApduAccepted\":1476,\"segmentation\":\"both\",\"protocolRevision\":22,"
                + "\"vendorName\":\"Example?[31m\",\"modelName\":\"EX-100\",\"firmwareRevision\":\"4.2.1\","
                + "\"applicationSoftwareVersion\":\"" + "x".repeat(64) + "\"}");
        assertThat(json(lines.get(1))).contains("\"peer\":{\"address\":\"192.0.2.10:47808\",\"deviceInstance\":9,"
                + "\"vendorId\":7}");
        parse(lines.get(0));
        parse(lines.get(1));
    }

    @Test
    void atMostTenReportsAreLoggedInAMinute() throws Exception {
        String[] words = {"a", "b", "c", "d", "e", "f", "g", "h", "i", "j", "k"};
        String last = null;
        for (String w : words) {
            last = report("client", peer("10.1.2.3"), "bad " + w, null, CUT_ACK);
        }
        assertThat(lines).hasSize(AnomalyReports.REPORTS_PER_MINUTE);
        assertThat(last).isEqualTo("bad k");
        clock.addAndGet(TimeUnit.SECONDS.toNanos(61));
        assertThat(report("client", peer("10.1.2.3"), "bad k", null, CUT_ACK)).matches("bad k \\(report \\w{8}\\)");
    }

    @Test
    void theNumberOfSignaturesIsBounded() throws Exception {
        for (int i = 0; i < AnomalyReports.MAX_SIGNATURES; i++) {
            if (i % AnomalyReports.REPORTS_PER_MINUTE == 0) {
                clock.addAndGet(TimeUnit.SECONDS.toNanos(61));
            }
            report("client", peer("10.1.2.3"), "bad " + Character.toString('a' + i / 26)
                    + Character.toString('a' + i % 26), null, CUT_ACK);
        }
        clock.addAndGet(TimeUnit.SECONDS.toNanos(61));
        int logged = lines.size();
        assertThat(report("client", peer("10.1.2.3"), "one more", null, CUT_ACK)).isEqualTo("one more");
        assertThat(lines).hasSize(logged);
    }

    @Test
    void aPasswordNeverReachesTheLine() throws Exception {
        String secret = FrameRedactionTest.HexFormatted.of("secret");
        report("server", peer("10.1.2.3"), "device-communication-control: bad", null,
                bvlc("0104" + "00050111" + "1901" + "2d0700" + secret));
        assertThat(lines.get(0)).doesNotContain("secret").doesNotContain(secret);
        parse(lines.get(0));
    }

    @Test
    void nothingIsLoggedWithoutAFrameOrWhenTheExecutorRefuses() throws Exception {
        assertThat(reports.report(Kind.MALFORMED_DATAGRAM, "client", peer("10.1.2.3"), DETAIL, null, new byte[0], 0,
                FrameRedaction.Layer.BVLC, "bip")).isEqualTo(DETAIL);
        AnomalyReports refusing = new AnomalyReports(task -> {
            throw new RejectedExecutionException("full");
        }, lines::add, Map.of(), clock::get);
        assertThat(refusing.report(Kind.MALFORMED_DATAGRAM, "client", peer("10.1.2.3"), DETAIL, null, CUT_ACK,
                CUT_ACK.length, FrameRedaction.Layer.BVLC, "bip")).isEqualTo(DETAIL);
        assertThat(lines).isEmpty();
    }

    @Test
    void theCallersArrayIsCopiedBeforeTheCallReturns() throws Exception {
        java.util.List<Runnable> later = new CopyOnWriteArrayList<>();
        AnomalyReports deferred = new AnomalyReports(later::add, lines::add, Map.of(), clock::get);
        byte[] frame = CUT_ACK.clone();
        deferred.report(Kind.MALFORMED_DATAGRAM, "client", peer("10.1.2.3"), DETAIL, null, frame, frame.length,
                FrameRedaction.Layer.BVLC, "bip");
        java.util.Arrays.fill(frame, (byte) 0); // the receive path overwrites its buffer
        later.forEach(Runnable::run);
        assertThat(parse(lines.get(0)).frameAtFault().octets()).isEqualTo(CUT_ACK);
    }

    @Test
    void theParametersOfOneServiceAloneMakeAValidReportWithoutTheirPassword() throws Exception {
        String secret = FrameRedactionTest.HexFormatted.of("secret");
        byte[] dcc = bytes("1901" + "2d0700" + secret + "39"); // a context tag 3 without its octet
        String detail = reports.reportParameters(Kind.MALFORMED_DATAGRAM, "server", peer("10.1.2.3"),
                "device-communication-control: no octet after tag 3", null,
                FrameRedaction.ServicePdu.CONFIRMED_REQUEST, 17, dcc, "bip");
        id(detail);
        String line = lines.get(0);
        assertThat(line).doesNotContain(secret).contains("bacnet-java-server/issues/new?");
        AnomalyReport r = parse(line);
        assertThat(r.frameAtFault().layer()).isEqualTo("service");
        assertThat(r.event().stage()).isEqualTo("service");
        assertThat(r.event().pduType()).hasValue("confirmed-request");
        assertThat(r.event().service()).hasValue("device-communication-control");
        assertThat(AnomalyReplay.replay(r)).isInstanceOf(AnomalyReplay.Outcome.Refused.class);
    }

    @Test
    void parametersOfAnUnknownServiceOrNoneAreNotReported() throws Exception {
        assertThat(reports.reportParameters(Kind.MALFORMED_DATAGRAM, "client", peer("10.1.2.3"), "bad", null,
                FrameRedaction.ServicePdu.COMPLEX_ACK, 99, bytes("09"), "bip")).isEqualTo("bad");
        assertThat(reports.reportParameters(Kind.MALFORMED_DATAGRAM, "client", peer("10.1.2.3"), "bad", null,
                FrameRedaction.ServicePdu.COMPLEX_ACK, 12, new byte[0], "bip")).isEqualTo("bad");
        assertThat(lines).isEmpty();
    }

    @Test
    void aWellFormedFrameInTheWrongExchangeIsATransactionAnomaly() throws Exception {
        // a complete ReadProperty-ACK, answering a request of another service
        byte[] ack = bvlc("0100" + "30010c" + "0c02000008" + "1955" + "3e4442c800003f");
        report(Kind.SERVICE_MISMATCH, ack);
        AnomalyReport r = parse(lines.get(0));
        assertThat(r.event().stage()).isEqualTo("transaction");
        assertThat(r.event().service()).hasValue("read-property");
        assertThat(AnomalyReplay.replay(r)).isInstanceOf(AnomalyReplay.Outcome.Decoded.class);
    }

    @Test
    void theDetailWithItsReportIdStaysWithinTheBoundOfAnEvent() throws Exception {
        String detail = report("client", peer("10.1.2.3"), "x".repeat(400), null, CUT_ACK);
        assertThat(detail).hasSize(256).endsWith(")");
        id(detail);
        assertThat(parse(lines.get(0)).event().message()).startsWith("xxx");
    }

    @Test
    void theDiagnosticsAskTheReporterOnlyForEventsThatPassTheRateLimit() {
        List<String> asked = new CopyOnWriteArrayList<>();
        List<String> delivered = new CopyOnWriteArrayList<>();
        Diagnostics d = new Diagnostics(e -> delivered.add(e.detail()), Runnable::run, () -> { }, () -> { }, 1);
        d.reporter((kind, peer, detail) -> {
            asked.add(detail);
            return detail + " (report 0000000a)";
        });
        d.emit(Kind.MALFORMED_DATAGRAM, null, "one");
        d.emit(Kind.MALFORMED_DATAGRAM, null, "two");
        assertThat(asked).containsExactly("one");
        assertThat(delivered).containsExactly("one (report 0000000a)");
    }

    // ---- helpers ----------------------------------------------------------------------------------------------------

    private String report(Kind kind, byte[] frame) {
        return reports.report(kind, "client", null, "expected service 15, got 12", null, frame, frame.length,
                FrameRedaction.Layer.BVLC, "bip");
    }


    private String report(String role, BACnetAddress peer, String detail, RuntimeException unexpected, byte[] frame) {
        return reports.report(Kind.MALFORMED_DATAGRAM, role, peer, detail, unexpected, frame, frame.length,
                FrameRedaction.Layer.BVLC, "bip");
    }

    private static RuntimeException failure() {
        return new IllegalStateException("from a decoder");
    }

    private static BACnetAddress peer(String ip) throws Exception {
        return BACnetAddress.ip(new InetSocketAddress(InetAddress.getByName(ip), 47808));
    }

    private static String id(String detail) {
        Matcher m = ID.matcher(detail);
        assertThat(m.find()).as(detail).isTrue();
        return m.group(1);
    }

    static String json(String line) {
        return line.substring(line.indexOf("{\"schema\""));
    }

    static AnomalyReport parse(String line) {
        return AnomalyReport.parse(json(line), false);
    }

    static byte[] bytes(String hex) {
        return Hex.bytes(hex);
    }
}
