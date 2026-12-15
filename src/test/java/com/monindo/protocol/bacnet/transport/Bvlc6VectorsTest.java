package com.monindo.protocol.bacnet.transport;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.monindo.protocol.bacnet.codec.DecodeException;
import com.monindo.protocol.bacnet.kb.Kb;
import com.monindo.protocol.bacnet.kb.MiniJson;
import com.monindo.protocol.bacnet.kb.Requirement;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Replays the BACnet/IPv6 vectors: every valid one decodes to its message, every invalid one is refused. */
class Bvlc6VectorsTest {

    private static final HexFormat HEX = HexFormat.of();

    private static List<Map<String, Object>> vectors(String kind) {
        return Kb.array(Kb.object("regression/bvll-ipv6-vectors.json"), "vectors").stream()
                .map(MiniJson::object)
                .filter(v -> kind.equals(v.get("kind")))
                .toList();
    }

    @Test
    @Requirement("REQ-BIP6-001")
    void validVectorsDecode() throws Exception {
        assertThat(vectors("valid")).hasSize(12);
        for (Map<String, Object> v : vectors("valid")) {
            String id = (String) v.get("id");
            byte[] data = HEX.parseHex((String) v.get("hex"));
            Map<String, Object> expected = MiniJson.object(v.get("message"));
            Bvlc6 m = Bvlc6Codec.decode(data, data.length);
            assertThat(m.function()).as(id).isEqualTo(number(expected, "function"));
            assertThat(m.source()).as(id).isEqualTo(vmac(expected, "source"));
            assertThat(m.destination()).as(id)
                    .isEqualTo(vmac(expected, expected.containsKey("target") ? "target" : "destination"));
            assertThat(m.value()).as(id).isEqualTo(number(expected, expected.containsKey("ttl") ? "ttl" : "result"));
            InetSocketAddress address = expected.containsKey("address") ? new InetSocketAddress(
                    InetAddress.getByAddress(HEX.parseHex((String) expected.get("address"))), number(expected, "port"))
                    : null;
            assertThat(m.address()).as(id).isEqualTo(address);
            assertThat(m.carriesNpdu() ? HEX.formatHex(Arrays.copyOfRange(data, m.npduOffset(),
                    m.npduOffset() + m.npduLength())) : null).as(id).isEqualTo(expected.get("npdu"));
        }
    }

    @Test
    @Requirement("REQ-BIP6-001")
    void invalidVectorsAreRefused() {
        assertThat(vectors("invalid")).hasSize(9);
        for (Map<String, Object> v : vectors("invalid")) {
            byte[] data = HEX.parseHex((String) v.get("hex"));
            assertThatThrownBy(() -> Bvlc6Codec.decode(data, data.length)).as((String) v.get("id"))
                    .isInstanceOf(DecodeException.class);
        }
    }

    /** -1 when the message has no such field, as in {@link Bvlc6}. */
    private static int number(Map<String, Object> message, String field) {
        return message.containsKey(field) ? (int) MiniJson.asLong(message.get(field)) : -1;
    }

    private static int vmac(Map<String, Object> message, String field) {
        return message.containsKey(field) ? Integer.parseInt((String) message.get(field), 16) : -1;
    }
}
