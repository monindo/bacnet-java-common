package com.monindo.protocol.bacnet.transport.sc;

import static org.assertj.core.api.Assertions.assertThat;

import com.monindo.protocol.bacnet.kb.Hex;
import com.monindo.protocol.bacnet.kb.Kb;
import com.monindo.protocol.bacnet.kb.MiniJson;
import com.monindo.protocol.bacnet.kb.Requirement;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Replays the KB's BVLC-SC vectors ({@code regression/bvlc-sc-vectors.json}): every valid vector decodes to the
 * normalised message and re-encodes to the same octets; every invalid one fails with the named ErrorCode.
 */
class ScCodecVectorsTest {

    private static final Map<String, Integer> ERRORS = Map.of(
            "message-incomplete", 147, "bvlc-function-unknown", 143, "header-encoding-error", 145,
            "parameter-out-of-range", 80, "unexpected-data", 150, "inconsistent-parameters", 7,
            "payload-expected", 149, "header-not-understood", 146);

    private static List<Object> vectors() {
        return Kb.array(Kb.object("regression/bvlc-sc-vectors.json"), "vectors");
    }

    @Test
    @Requirement({"REQ-SC-007", "REQ-SC-008", "REQ-SC-011", "REQ-SC-020"})
    void validVectorsRoundTrip() throws Exception {
        int n = 0;
        for (Object o : vectors()) {
            Map<String, Object> v = MiniJson.object(o);
            if (!"valid".equals(v.get("kind"))) {
                continue;
            }
            byte[] hex = Hex.bytes((String) v.get("hex"));
            ScMessage m = ScCodec.decode(hex);
            Map<String, Object> expected = MiniJson.object(v.get("message"));
            String id = (String) v.get("id");
            assertThat(m.messageId()).as(id).isEqualTo((int) MiniJson.asLong(expected.get("message_id")));
            assertThat(vmac(m.originating())).as(id + " originating").isEqualTo(expected.get("originating"));
            assertThat(vmac(m.destination())).as(id + " destination").isEqualTo(expected.get("destination"));
            assertThat(options(m.destinationOptions())).as(id + " destination options")
                    .isEqualTo(options(MiniJson.array(expected.get("destination_options"))));
            assertThat(options(m.dataOptions())).as(id + " data options")
                    .isEqualTo(options(MiniJson.array(expected.get("data_options"))));
            payload(id, m, MiniJson.object(expected.get("payload")), (String) expected.get("function"));
            assertThat(ScCodec.encode(m)).as(id + " re-encoded").isEqualTo(hex);
            n++;
        }
        assertThat(n).isEqualTo(33);
    }

    @Test
    @Requirement({"REQ-SC-009", "REQ-SC-010", "REQ-SC-011"})
    void invalidVectorsFailWithTheNamedError() {
        int n = 0;
        for (Object o : vectors()) {
            Map<String, Object> v = MiniJson.object(o);
            if (!"invalid".equals(v.get("kind"))) {
                continue;
            }
            String id = (String) v.get("id");
            byte[] hex = Hex.bytes((String) v.get("hex"));
            Integer expected = ERRORS.get((String) v.get("error"));
            assertThat(expected).as(id + " error name").isNotNull();
            try {
                ScCodec.decode(hex);
                throw new AssertionError(id + " decoded but must fail with " + v.get("error"));
            } catch (ScCodecException e) {
                assertThat(e.errorCode()).as(id).isEqualTo(expected);
            }
            n++;
        }
        assertThat(n).isEqualTo(40);
    }

    private static String vmac(byte[] v) {
        return v == null ? null : Hex.hex(v);
    }

    private static List<String> options(List<?> list) {
        return list.stream().map(o -> {
            if (o instanceof HeaderOption h) {
                return h.type() + "/" + h.mustUnderstand() + "/" + (h.data() == null ? "" : Hex.hex(h.data()));
            }
            Map<String, Object> m = MiniJson.object(o);
            return MiniJson.asLong(m.get("type")) + "/" + m.get("must_understand") + "/"
                    + (m.get("data") == null ? "" : m.get("data"));
        }).toList();
    }

    private static void payload(String id, ScMessage m, Map<String, Object> p, String function) {
        switch (function) {
            case "connect-request", "connect-accept" -> {
                ScCodec.Connect c = ScCodec.connect(m);
                assertThat(Hex.hex(c.vmac())).as(id).isEqualTo(p.get("vmac"));
                assertThat(Hex.hex(c.uuid())).as(id).isEqualTo(p.get("uuid"));
                assertThat(c.maxBvlc()).as(id).isEqualTo((int) MiniJson.asLong(p.get("max_bvlc")));
                assertThat(c.maxNpdu()).as(id).isEqualTo((int) MiniJson.asLong(p.get("max_npdu")));
            }
            case "advertisement" -> {
                ScCodec.Advertisement a = ScCodec.advertisement(m);
                assertThat(a.hubStatus()).as(id).isEqualTo((int) MiniJson.asLong(p.get("hub_connection_status")));
                assertThat(a.acceptsDirect() ? 1 : 0).as(id)
                        .isEqualTo((int) MiniJson.asLong(p.get("accept_direct_connections")));
            }
            case "address-resolution-ack" -> assertThat(ScCodec.uris(m)).as(id)
                    .isEqualTo(MiniJson.array(p.get("uris")));
            case "encapsulated-npdu" -> assertThat(Hex.hex(m.payload())).as(id).isEqualTo(p.get("npdu"));
            case "bvlc-result" -> {
                ScCodec.Result r = ScCodec.result(m);
                assertThat(r.resultFor()).as(id).isEqualTo((int) MiniJson.asLong(p.get("result_for")));
                assertThat(r.nak() ? 1 : 0).as(id).isEqualTo((int) MiniJson.asLong(p.get("result")));
                if (r.nak()) {
                    assertThat(r.errorCode()).as(id).isEqualTo((int) MiniJson.asLong(p.get("error_code")));
                    assertThat(r.details().getBytes(StandardCharsets.UTF_8))
                            .as(id).isEqualTo(p.containsKey("details") ? ((String) p.get("details")).getBytes(
                                    StandardCharsets.UTF_8) : new byte[0]);
                }
            }
            case "proprietary-message" -> assertThat(Hex.hex(m.payload()).substring(6)).as(id).isEqualTo(p.get("data"));
            default -> assertThat(m.payload()).as(id).isEmpty();
        }
    }
}
