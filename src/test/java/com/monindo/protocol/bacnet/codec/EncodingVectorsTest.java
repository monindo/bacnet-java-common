package com.monindo.protocol.bacnet.codec;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.ObjectType;
import com.monindo.protocol.bacnet.kb.Hex;
import com.monindo.protocol.bacnet.kb.Kb;
import com.monindo.protocol.bacnet.kb.MiniJson;
import com.monindo.protocol.bacnet.kb.Requirement;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;

/** Replays {@code regression/encoding-vectors.json}: decode, re-encode (direction both), and invalid inputs. */
@Requirement({"REQ-ENC-001", "REQ-ENC-002", "REQ-ENC-003", "REQ-ENC-005", "REQ-ENC-006", "REQ-ENC-007", "REQ-ENC-008", "REQ-SEC-001"})
class EncodingVectorsTest {

    private static List<Map<String, Object>> vectors() {
        return Kb.array(Kb.object("regression/encoding-vectors.json"), "vectors").stream()
                .map(MiniJson::object).toList();
    }

    @Test
    void allVectorsAreCovered() {
        List<Map<String, Object>> v = vectors();
        assertThat(v).hasSize(92);
        assertThat(v.stream().map(m -> m.get("kind")).distinct()).containsExactlyInAnyOrder("application-value",
                "constructed-value", "invalid");
        assertThat(v.stream().filter(m -> m.get("kind").equals("application-value"))).hasSize(61);
        assertThat(v.stream().filter(m -> m.get("kind").equals("invalid"))).hasSize(18);
        assertThat(v.stream().filter(m -> m.get("kind").equals("constructed-value"))).hasSize(13);
    }

    /**
     * The Network Port structures (REQ-SC-039/041, verified in bacnet-server): typed layouts are checked by the KB's own
     * tool and, in bacnet-server, by the value builders; here every one must also survive the generic tagged-data codec
     * byte for byte.
     */
    @TestFactory
    Stream<DynamicTest> constructedVectorsRoundTripThroughTheGenericCodec() {
        return vectors().stream().filter(m -> m.get("kind").equals("constructed-value"))
                .map(m -> DynamicTest.dynamicTest((String) m.get("id"), () -> {
                    byte[] bytes = Hex.bytes((String) m.get("hex"));
                    List<BACnetValue> decoded = ValueCodec.decodeAll(new ByteReader(bytes), DecodeLimits.DEFAULT);
                    ByteWriter w = new ByteWriter(bytes.length + 16);
                    for (BACnetValue value : decoded) {
                        ValueCodec.encode(w, value);
                    }
                    assertThat(Hex.hex(w.toByteArray())).isEqualTo(m.get("hex"));
                }));
    }

    @TestFactory
    Stream<DynamicTest> validVectors() {
        return vectors().stream().filter(m -> m.get("kind").equals("application-value"))
                .map(m -> DynamicTest.dynamicTest((String) m.get("id"), () -> {
                    byte[] bytes = Hex.bytes((String) m.get("hex"));
                    BACnetValue expected = expected(MiniJson.object(m.get("value")));
                    ByteReader r = new ByteReader(bytes);
                    List<BACnetValue> decoded = ValueCodec.decodeAll(r, DecodeLimits.DEFAULT);
                    assertThat(decoded).containsExactly(expected);
                    if (m.get("direction").equals("both")) {
                        ByteWriter w = new ByteWriter(bytes.length + 16);
                        ValueCodec.encode(w, expected);
                        assertThat(Hex.hex(w.toByteArray())).isEqualTo(m.get("hex"));
                    }
                }));
    }

    @TestFactory
    Stream<DynamicTest> invalidVectors() {
        return vectors().stream().filter(m -> m.get("kind").equals("invalid"))
                .map(m -> DynamicTest.dynamicTest((String) m.get("id"), () -> {
                    assertThat(m.get("expect")).isEqualTo("decode-error");
                    byte[] bytes = Hex.bytes((String) m.get("hex"));
                    // A reader over a larger buffer must not read past its own limit.
                    byte[] padded = new byte[bytes.length + 8];
                    System.arraycopy(bytes, 0, padded, 4, bytes.length);
                    ByteReader r = new ByteReader(padded, 4, bytes.length);
                    assertThatThrownBy(() -> ValueCodec.decodeAll(r, DecodeLimits.DEFAULT))
                            .isInstanceOf(DecodeException.class);
                }));
    }

    static BACnetValue expected(Map<String, Object> v) {
        Object value = v.get("value");
        return switch ((String) v.get("type")) {
            case "null" -> BACnetValue.Null.INSTANCE;
            case "boolean" -> new BACnetValue.Bool((Boolean) value);
            case "unsigned" -> new BACnetValue.Unsigned(MiniJson.asLong(value));
            case "signed" -> new BACnetValue.Signed(MiniJson.asLong(value));
            case "enumerated" -> new BACnetValue.Enumerated(MiniJson.asLong(value));
            case "real" -> new BACnetValue.Real((float) number(value));
            case "double" -> new BACnetValue.DoubleValue(number(value));
            case "octet-string" -> new BACnetValue.OctetString(Hex.bytes((String) value));
            case "character-string" -> {
                Map<String, Object> cs = MiniJson.object(value);
                yield BACnetValue.CharacterString.of((int) MiniJson.asLong(cs.get("charset")), (String) cs.get("value"));
            }
            case "bit-string" -> {
                List<Object> bits = MiniJson.array(value);
                boolean[] b = new boolean[bits.size()];
                for (int i = 0; i < b.length; i++) {
                    b[i] = MiniJson.asLong(bits.get(i)) != 0;
                }
                yield new BACnetValue.BitString(b);
            }
            case "date" -> {
                Map<String, Object> d = MiniJson.object(value);
                yield new BACnetValue.Date(field(d.get("year")), field(d.get("month")), field(d.get("day")),
                        field(d.get("dow")));
            }
            case "time" -> {
                Map<String, Object> t = MiniJson.object(value);
                yield new BACnetValue.Time(field(t.get("hour")), field(t.get("minute")), field(t.get("second")),
                        field(t.get("hundredths")));
            }
            case "object-identifier" -> {
                Map<String, Object> o = MiniJson.object(value);
                String type = (String) o.get("type");
                ObjectType t = type.startsWith("proprietary-")
                        ? ObjectType.of(Long.parseLong(type.substring("proprietary-".length())))
                        : ObjectType.byName(type).orElseThrow();
                yield new BACnetValue.ObjectId(ObjectIdentifier.of(t, (int) MiniJson.asLong(o.get("instance"))));
            }
            default -> throw new IllegalArgumentException("unknown type " + v.get("type"));
        };
    }

    private static int field(Object o) {
        return o == null ? -1 : (int) MiniJson.asLong(o);
    }

    private static double number(Object o) {
        if (o instanceof String s) {
            return switch (s) {
                case "NaN" -> Double.NaN;
                case "Infinity" -> Double.POSITIVE_INFINITY;
                case "-Infinity" -> Double.NEGATIVE_INFINITY;
                default -> throw new IllegalArgumentException(s);
            };
        }
        return o instanceof Double d ? d : MiniJson.asLong(o);
    }
}
