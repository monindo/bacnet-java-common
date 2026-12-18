package com.monindo.protocol.bacnet.anomaly;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.monindo.protocol.bacnet.RejectReason;
import com.monindo.protocol.bacnet.kb.Hex;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class AnomalyReplayTest {

    /** ReadProperty-ACK: device 8, present-value, REAL 100.0, in an Original-Unicast-NPDU. */
    private static final String READ_PROPERTY_ACK = "810a0017" + "0100" + "30010c" + "0c02000008" + "1955"
            + "3e4442c800003f";
    /** The same ACK cut inside the REAL, with a consistent BVLC length. */
    private static final String CUT_ACK = "810a0013" + "0100" + "30010c" + "0c02000008" + "1955" + "3e4442";

    // ---- replay -----------------------------------------------------------------------------------------------------

    @Test
    void aWellFormedAckDecodesDownToTheServiceParameters() {
        AnomalyReplay.Outcome outcome = AnomalyReplay.replay(parse(report("bvlc", READ_PROPERTY_ACK, "")));
        assertThat(outcome).isInstanceOf(AnomalyReplay.Outcome.Decoded.class);
        assertThat(outcome.stage()).isEqualTo("service");
        assertThat(AnomalyReplay.describe(outcome)).contains("complex-ack read-property");
    }

    @Test
    void aCutAckIsRefusedAtTheServiceStage() {
        AnomalyReplay.Outcome outcome = AnomalyReplay.replay(parse(report("bvlc", CUT_ACK, "")));
        assertThat(outcome).isInstanceOf(AnomalyReplay.Outcome.Refused.class);
        assertThat(outcome.stage()).isEqualTo("service");
    }

    @Test
    void aWrongBvlcLengthIsRefusedAtTheBvlcStage() {
        String declaresMore = "810a0020" + READ_PROPERTY_ACK.substring(8);
        AnomalyReplay.Outcome outcome = AnomalyReplay.replay(parse(report("bvlc", declaresMore, "")));
        assertThat(outcome).isInstanceOf(AnomalyReplay.Outcome.Refused.class);
        assertThat(outcome.stage()).isEqualTo("bvlc");
    }

    @Test
    void aBadNpduVersionIsRefusedAtTheNpduStage() {
        AnomalyReplay.Outcome outcome = AnomalyReplay.replay(parse(report("npdu", "0200" + "1008", "")));
        assertThat(outcome).isInstanceOf(AnomalyReplay.Outcome.Refused.class);
        assertThat(outcome.stage()).isEqualTo("npdu");
    }

    @Test
    void aServiceWithoutDecoderStopsAtTheApduStage() {
        // Confirmed request vt-open (21), not segmented, max APDU 1476, invoke id 1
        AnomalyReplay.Outcome outcome = AnomalyReplay.replay(parse(report("apdu", "0005011591001234", "")));
        assertThat(outcome).isInstanceOf(AnomalyReplay.Outcome.Decoded.class);
        assertThat(outcome.stage()).isEqualTo("apdu");
        assertThat(AnomalyReplay.describe(outcome)).contains("vt-open", "no decoder");
    }

    @Test
    void serviceParametersAloneUseTheEventsPduTypeAndService() {
        String event = ",\"pduType\":\"complex-ack\",\"service\":\"read-property\"";
        AnomalyReplay.Outcome good = AnomalyReplay.replay(parse(report("service", "0c0200000819553e4442c800003f",
                event)));
        AnomalyReplay.Outcome cut = AnomalyReplay.replay(parse(report("service", "0c0200000819553e4442", event)));
        assertThat(good.stage()).isEqualTo("service");
        assertThat(good).isInstanceOf(AnomalyReplay.Outcome.Decoded.class);
        assertThat(cut).isInstanceOf(AnomalyReplay.Outcome.Refused.class);
    }

    @Test
    void aFrameOfServiceLayerNeedsAPduTypeWithParametersAndAKnownService() {
        assertThatThrownBy(() -> parse(report("service", "0c02000008", "")))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("event.pduType: required");
        assertThatThrownBy(() -> parse(report("service", "0c02000008",
                ",\"pduType\":\"simple-ack\",\"service\":\"read-property\"")))
                .hasMessageContaining("simple-ack has no service parameters");
        assertThatThrownBy(() -> parse(report("service", "0c02000008",
                ",\"pduType\":\"complex-ack\",\"service\":\"read-everything\"")))
                .hasMessageContaining("event.service: unknown confirmed service read-everything");
    }

    @Test
    void unconfirmedRequestsAreReplayed() {
        // Who-Is without range; I-Am with only an object identifier
        assertThat(AnomalyReplay.replay(parse(report("npdu", "0100" + "1008", "")))).isInstanceOf(
                AnomalyReplay.Outcome.Decoded.class);
        AnomalyReplay.Outcome iAm = AnomalyReplay.replay(parse(report("npdu", "0100" + "1000" + "c402000008", "")));
        assertThat(iAm).isInstanceOf(AnomalyReplay.Outcome.Refused.class);
        assertThat(iAm.stage()).isEqualTo("service");
    }

    // ---- matching ---------------------------------------------------------------------------------------------------

    @Test
    void theExpectedOutcomeMatchesOnOutcomeStageAndReason() {
        AnomalyReplay.Outcome refused = new AnomalyReplay.Outcome.Refused("service", RejectReason.INVALID_TAG, "x");
        assertThat(AnomalyReplay.matches(expected("refused", "service", "invalid-tag"), refused)).isTrue();
        assertThat(AnomalyReplay.matches(expected("refused", "service", null), refused)).isTrue();
        assertThat(AnomalyReplay.matches(expected("refused", "apdu", null), refused)).isFalse();
        assertThat(AnomalyReplay.matches(expected("refused", "service", "missing-required-parameter"), refused))
                .isFalse();
        assertThat(AnomalyReplay.matches(expected("decoded", null, null), refused)).isFalse();

        AnomalyReplay.Outcome decoded = new AnomalyReplay.Outcome.Decoded("service", "x");
        assertThat(AnomalyReplay.matches(expected("decoded", null, null), decoded)).isTrue();
        assertThat(AnomalyReplay.matches(expected("decoded", "apdu", null), decoded)).isFalse();

        AnomalyReplay.Outcome crashed = new AnomalyReplay.Outcome.Crashed("service", new IllegalStateException());
        assertThat(AnomalyReplay.matches(expected("decoded", null, null), crashed)).isFalse();
        assertThat(AnomalyReplay.matches(expected("refused", "service", null), crashed)).isFalse();
    }

    // ---- validation -------------------------------------------------------------------------------------------------

    @Test
    void aValidReportKeepsItsFields() {
        AnomalyReport r = parse(report("bvlc", READ_PROPERTY_ACK, ",\"offset\":12,\"site\":\"PropertyCodec\""));
        assertThat(r.id()).isEqualTo("a3f9c2e1");
        assertThat(r.role()).isEqualTo("client");
        assertThat(r.event().offset()).hasValue(12);
        assertThat(r.frameAtFault().octets()).isEqualTo(Hex.bytes(READ_PROPERTY_ACK));
        assertThat(r.expected()).isEmpty();
    }

    @Test
    void thePeerIdentityIsChecked() {
        String full = "\"peer\":{\"address\":\"192.0.2.10:47808\",\"vendorId\":5,\"deviceInstance\":8,"
                + "\"maxApduAccepted\":1476,\"segmentation\":\"both\",\"protocolRevision\":22,"
                + "\"vendorName\":\"Example Controls\",\"modelName\":\"EX-100\",\"firmwareRevision\":\"4.2.1\","
                + "\"applicationSoftwareVersion\":\"2026.1\"}";
        String base = report("bvlc", READ_PROPERTY_ACK, "");
        String withPeer = base.replace("\"peer\":{\"address\":\"192.0.2.10:47808\",\"vendorId\":5,"
                + "\"deviceInstance\":8}", full);
        assertThat(withPeer).isNotEqualTo(base);
        assertThat(parse(withPeer).id()).isEqualTo("a3f9c2e1");
        assertThatThrownBy(() -> parse(withPeer.replace("\"both\"", "\"sometimes\"")))
                .hasMessageContaining("peer.segmentation");
        assertThatThrownBy(() -> parse(withPeer.replace("\"EX-100\"", "\"" + "x".repeat(65) + "\"")))
                .hasMessageContaining("peer.modelName");
        assertThatThrownBy(() -> parse(withPeer.replace("\"4.2.1\"", "\"4.2\\n1\"")))
                .hasMessageContaining("peer.firmwareRevision");
        assertThatThrownBy(() -> parse(withPeer.replace("\"protocolRevision\":22", "\"protocolRevision\":256")))
                .hasMessageContaining("peer.protocolRevision");
        assertThatThrownBy(() -> parse(withPeer.replace("\"vendorName\"", "\"serialNumber\"")))
                .hasMessageContaining("unknown key \"serialNumber\"");
    }

    @Test
    void aChangedFrameIsRefused() {
        String json = report("bvlc", READ_PROPERTY_ACK, "").replace("\"hex\":\"810a", "\"hex\":\"810b");
        assertThatThrownBy(() -> parse(json)).hasMessageContaining("frames[0].sha256");
    }

    @Test
    void unknownKeysAndFixtureKeysInAReportAreRefused() {
        String extra = report("bvlc", READ_PROPERTY_ACK, "").replace("{\"schema\"", "{\"run\":\"x\",\"schema\"");
        assertThatThrownBy(() -> parse(extra)).hasMessageContaining("unknown key \"run\"");
        String withIssue = report("bvlc", READ_PROPERTY_ACK, "")
                .replace("{\"schema\"", "{\"issue\":\"https://github.com/x/y/issues/1\",\"schema\"");
        assertThatThrownBy(() -> parse(withIssue)).hasMessageContaining("unknown key \"issue\"");
        assertThat(AnomalyReport.parse(withIssue, true).issue()).hasValue("https://github.com/x/y/issues/1");
    }

    @Test
    void fieldsOutOfRangeAreRefused() {
        String base = report("bvlc", READ_PROPERTY_ACK, "");
        assertThatThrownBy(() -> parse(base.replace("\"frame\":0", "\"frame\":1")))
                .hasMessageContaining("event.frame");
        assertThatThrownBy(() -> parse(base.replace("\"schema\":\"bacnet-anomaly/1\"",
                "\"schema\":\"bacnet-anomaly/2\""))).hasMessageContaining("schema");
        assertThatThrownBy(() -> parse(base.replace("\"role\":\"client\"", "\"role\":\"router\"")))
                .hasMessageContaining("role");
        assertThatThrownBy(() -> parse(base.replace("\"message\":\"cut\"", "\"message\":\"a\\u001b[31m\"")))
                .hasMessageContaining("event.message");
        assertThatThrownBy(() -> parse(base.replace("\"redacted\":[]",
                "\"redacted\":[{\"offset\":20,\"length\":9,\"why\":\"password\"}]")))
                .hasMessageContaining("redacted[0].length");
        assertThatThrownBy(() -> parse(base.replace("\"library\":{\"bacnet-common\":\"0.1.3\"}",
                "\"library\":{\"bacnet-client\":\"0.1.3\"}"))).hasMessageContaining("bacnet-common is missing");
        assertThatThrownBy(() -> parse("[1]")).hasMessageContaining("report: expected an object");
        assertThatThrownBy(() -> parse("{\"schema\":")).hasMessageContaining("not valid JSON");
    }

    @Test
    void theExpectedBlockIsChecked() {
        String base = report("bvlc", READ_PROPERTY_ACK, "");
        assertThatThrownBy(() -> AnomalyReport.parse(withExpected(base, "{\"outcome\":\"refused\"}"), true))
                .hasMessageContaining("expected.stage");
        assertThatThrownBy(() -> AnomalyReport.parse(withExpected(base,
                "{\"outcome\":\"decoded\",\"reject\":\"invalid-tag\"}"), true))
                .hasMessageContaining("expected.reject");
        assertThat(AnomalyReport.parse(withExpected(base, "{\"outcome\":\"decoded\",\"stage\":\"service\"}"), true)
                .expected()).hasValueSatisfying(e -> assertThat(e.stage()).hasValue("service"));
    }

    // ---- fixtures ---------------------------------------------------------------------------------------------------

    @Test
    void aFixtureWithoutExpectedOutcomeFailsAndShowsWhatTheLibraryDoes(@TempDir Path dir) throws IOException {
        write(dir, "cut-ack-a3f9c2e1.json", fixture(CUT_ACK, null));
        assertThatThrownBy(() -> AnomalyFixtures.check(dir.resolve("cut-ack-a3f9c2e1.json")))
                .hasMessageContaining("no \"expected\" outcome yet")
                .hasMessageContaining("refused at stage service");
    }

    @Test
    void aFixtureKeepsItsExpectedOutcome(@TempDir Path dir) throws Throwable {
        write(dir, "cut-ack-a3f9c2e1.json", fixture(CUT_ACK, "{\"outcome\":\"refused\",\"stage\":\"service\"}"));
        write(dir, "good-ack-a3f9c2e1.json", fixture(READ_PROPERTY_ACK, "{\"outcome\":\"refused\","
                + "\"stage\":\"service\"}"));
        write(dir, "notes.txt", "not a fixture");
        List<DynamicTest> tests = AnomalyFixtures.tests(dir).toList();
        assertThat(tests).extracting(DynamicTest::getDisplayName)
                .containsExactly("cut-ack-a3f9c2e1.json", "good-ack-a3f9c2e1.json");
        tests.get(0).getExecutable().execute();
        assertThatThrownBy(() -> tests.get(1).getExecutable().execute())
                .hasMessageContaining("but the library gives: decoded");
    }

    @Test
    void aFixtureNeedsItsIdInTheFileNameAndAnIssue(@TempDir Path dir) throws IOException {
        write(dir, "cut-ack.json", fixture(CUT_ACK, null));
        assertThatThrownBy(() -> AnomalyFixtures.check(dir.resolve("cut-ack.json")))
                .hasMessageContaining("must end with the report id");
        write(dir, "a3f9c2e1.json", report("bvlc", CUT_ACK, ""));
        assertThatThrownBy(() -> AnomalyFixtures.check(dir.resolve("a3f9c2e1.json")))
                .hasMessageContaining("no \"issue\" URL");
    }

    @Test
    void aMissingFixtureDirectoryGivesNoTest(@TempDir Path dir) {
        assertThat(AnomalyFixtures.tests(dir.resolve("absent"))).isEmpty();
    }

    // ---- helpers ----------------------------------------------------------------------------------------------------

    private static AnomalyReport parse(String json) {
        return AnomalyReport.parse(json, false);
    }

    private static AnomalyReport.Expected expected(String outcome, String stage, String reject) {
        return new AnomalyReport.Expected(outcome, Optional.ofNullable(stage), Optional.ofNullable(reject));
    }

    /** A report of one incoming frame; {@code event} adds fields to the event object. */
    static String report(String layer, String hex, String event) {
        return "{\"schema\":\"bacnet-anomaly/1\",\"id\":\"a3f9c2e1\","
                + "\"signature\":\"service/MALFORMED_DATAGRAM/read-property/7c1e\",\"security\":false,"
                + "\"time\":\"2026-12-16T10:12:03Z\",\"library\":{\"bacnet-common\":\"0.1.3\"},"
                + "\"java\":\"21.0.5\",\"os\":\"Linux\",\"role\":\"client\",\"dataLink\":\"bip\","
                + "\"settings\":{\"decodeMaxDepth\":32},"
                + "\"event\":{\"kind\":\"MALFORMED_DATAGRAM\",\"stage\":\"service\",\"frame\":0,\"message\":\"cut\""
                + event + "},"
                + "\"peer\":{\"address\":\"192.0.2.10:47808\",\"vendorId\":5,\"deviceInstance\":8},"
                + "\"frames\":[{\"dir\":\"in\",\"t\":0,\"layer\":\"" + layer + "\",\"hex\":\"" + hex + "\","
                + "\"sha256\":\"" + AnomalyReport.sha256(Hex.bytes(hex)) + "\",\"redacted\":[]}],"
                + "\"occurrences\":1}";
    }

    private static String fixture(String hex, String expected) {
        String json = report("bvlc", hex, "").replace("{\"schema\"",
                "{\"issue\":\"https://github.com/monindo/bacnet-java-client/issues/1\",\"schema\"");
        return expected == null ? json : withExpected(json, expected);
    }

    private static String withExpected(String json, String expected) {
        return json.substring(0, json.length() - 1) + ",\"expected\":" + expected + "}";
    }

    private static void write(Path dir, String name, String content) throws IOException {
        Files.writeString(dir.resolve(name), content, StandardCharsets.UTF_8);
    }
}
