package com.monindo.protocol.bacnet.apdu;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.monindo.protocol.bacnet.codec.DecodeException;

import com.monindo.protocol.bacnet.kb.Hex;
import com.monindo.protocol.bacnet.kb.Kb;
import com.monindo.protocol.bacnet.kb.MiniJson;
import com.monindo.protocol.bacnet.kb.Requirement;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;

/**
 * Decodes the 85 Apache PLC4X frames ({@code regression/plc4x-frames.json}, Apache-2.0, see NOTICE) and compares the
 * summary with the one the lab decoder recorded.
 *
 * <p>One known divergence: PLC4X-001 carries NPDU version 0x10. The lab decoder accepts it; REQ-NPDU-001 says an NPDU
 * whose version is not 1 is discarded (scenario ERR-010, all reference servers silent). The requirement wins, so
 * this test expects a decode error for frames whose NPDU version is not 1, and the divergence is recorded in
 * {@code internal/bacnet/knowledge-base-consumption.md}.
 */
@Requirement({"REQ-NPDU-001"})
class Plc4xFramesTest {

    private static List<Map<String, Object>> frames() {
        return Kb.array(Kb.object("regression/plc4x-frames.json"), "frames").stream().map(MiniJson::object).toList();
    }

    @Test
    void count() {
        assertThat(frames()).hasSize(85);
        long divergent = frames().stream().map(f -> Hex.bytes((String) f.get("hex")))
                .filter(b -> b[b[1] == 0x04 ? 10 : 4] != 1).count();
        assertThat(divergent).as("frames whose NPDU version is not 1 (documented divergence)").isEqualTo(1);
    }

    @TestFactory
    Stream<DynamicTest> sameSummaryAsLabDecoder() {
        return frames().stream().map(f -> DynamicTest.dynamicTest(f.get("id") + " " + f.get("name"), () -> {
            assertThat(f.get("bnlab_status")).isEqualTo("ok");
            byte[] frame = Hex.bytes((String) f.get("hex"));
            int npduOffset = frame[1] == 0x04 ? 10 : 4;
            if (frame[npduOffset] != 1) {
                assertThatThrownBy(() -> FrameSummary.summarize(frame)).isInstanceOf(DecodeException.class)
                        .hasMessageContaining("version");
                return;
            }
            Map<String, Object> expected = new HashMap<>(MiniJson.object(f.get("bnlab_summary")));
            for (String key : List.of("bvlc", "pdu_type", "service", "npdu_message")) {
                expected.putIfAbsent(key, null);
            }
            assertThat(FrameSummary.summarize(frame)).isEqualTo(expected);
        }));
    }
}
