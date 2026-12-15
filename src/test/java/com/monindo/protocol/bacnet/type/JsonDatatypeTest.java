package com.monindo.protocol.bacnet.type;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.monindo.protocol.bacnet.BACnetProtocolException;
import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.EventState;
import com.monindo.protocol.bacnet.EventType;
import com.monindo.protocol.bacnet.NotifyType;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.ObjectType;
import com.monindo.protocol.bacnet.PropertyIdentifier;
import com.monindo.protocol.bacnet.Segmentation;
import com.monindo.protocol.bacnet.TimeStamp;
import com.monindo.protocol.bacnet.json.BACnetJson;
import com.monindo.protocol.bacnet.json.JsonFormatException;
import com.monindo.protocol.bacnet.json.JsonLimits;
import com.monindo.protocol.bacnet.kb.Requirement;
import java.lang.reflect.Field;
import java.lang.reflect.ParameterizedType;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;

/** Every datatype has a JSON form that reads back to an equal value, and its reader refuses other forms cleanly. */
class JsonDatatypeTest {

    private static final JsonLimits LIMITS = JsonLimits.DEFAULT;

    private record Case(Datatype<Object> datatype, List<Object> samples) {
    }

    @TestFactory
    Stream<DynamicTest> everyDatatype() throws Exception {
        List<Case> cases = cases();
        assertThat(cases).hasSizeGreaterThan(150);
        return cases.stream().map(c -> DynamicTest.dynamicTest(c.datatype().name(), () -> {
            for (Object sample : c.samples()) {
                String json = BACnetJson.write(c.datatype(), sample);
                assertThat(BACnetJson.read(c.datatype(), json, LIMITS)).isEqualTo(sample);
            }
            Datatype<List<Object>> list = Datatypes.listOf(c.datatype());
            String json = BACnetJson.write(list, c.samples());
            assertThat(json).startsWith("[");
            assertThat(BACnetJson.read(list, json, LIMITS)).isEqualTo(c.samples());
        }));
    }

    /** Each reader gets the form of a sample of every datatype: it reads it or fails with a format error. */
    @Test
    @Requirement("SEC-IN-004")
    void aReaderOnlyFailsWithAFormatError() throws Exception {
        List<Case> cases = cases();
        List<String> documents = new ArrayList<>(List.of("null", "true", "0", "-1", "1.5", "\"x\"", "\"\"", "[]",
                "{}", "[null]", "{\"a\":1}", "{\"unknown\":null}", "99999999999999999999", "\"99999999999999999999\""));
        for (Case c : cases) {
            for (Object sample : c.samples()) {
                String json = BACnetJson.write(c.datatype(), sample);
                documents.add(json);
                documents.add(json.replaceFirst("\":", "x\":"));
                documents.add(json.replaceFirst("[0-9]+", "4294967296"));
                documents.add(json.replaceFirst("[0-9]+", "-1"));
                documents.add(json.replaceFirst("\\{", "{\"zz\":0,"));
            }
        }
        int refused = 0;
        for (Case c : cases) {
            for (String document : documents) {
                try {
                    BACnetJson.read(c.datatype(), document, LIMITS);
                } catch (JsonFormatException e) {
                    refused++;
                }
            }
        }
        assertThat(refused).isPositive();
    }

    @Test
    void theNamesOfARecordAreItsComponents() {
        DateTime dateTime = new DateTime(new BACnetValue.Date(2026, 12, 14, -1), new BACnetValue.Time(1, 2, 3, 4));
        assertThat(BACnetJson.write(DateTime.TYPE, dateTime)).isEqualTo(
                "{\"date\":{\"year\":2026,\"month\":12,\"day\":14,\"dayOfWeek\":null},"
                        + "\"time\":{\"hour\":1,\"minute\":2,\"second\":3,\"hundredths\":4}}");
        assertThat(BACnetJson.write(Datatypes.listOf(Datatypes.OBJECT_IDENTIFIER),
                List.of(ObjectIdentifier.of(ObjectType.DEVICE, 1), ObjectIdentifier.of(ObjectType.of(600), 2))))
                .isEqualTo("[{\"type\":\"device\",\"instance\":1},{\"type\":600,\"instance\":2}]");
        assertThat(BACnetJson.write(Datatypes.TIME_STAMP, new TimeStamp.OfSequenceNumber(4)))
                .isEqualTo("{\"ofSequenceNumber\":4}");
        assertThat(BACnetJson.write(Datatypes.SEGMENTATION, Segmentation.BOTH)).isEqualTo("\"both\"");
        assertThat(BACnetJson.write(Datatypes.NOTIFY_TYPE, NotifyType.ACK_NOTIFICATION))
                .isEqualTo("\"ack-notification\"");
    }

    @Test
    void anUnknownAlternativeKeepsItsValue() throws Exception {
        Recipient recipient = new Recipient.Unknown(new BACnetValue.Context(99, new byte[] {1, 2}));
        String json = BACnetJson.write(Recipient.TYPE, recipient);
        assertThat(json).isEqualTo("{\"unknown\":{\"type\":\"context\",\"tag\":99,\"value\":\"0102\"}}");
        assertThat(BACnetJson.read(Recipient.TYPE, json, LIMITS)).isEqualTo(recipient);
        for (Case c : cases()) {
            assertThatThrownBy(() -> BACnetJson.read(c.datatype(), "{\"ofNothing\":1}", LIMITS))
                    .isInstanceOf(JsonFormatException.class);
        }
    }

    /** A datatype of an application never selects a Java type of the library, whatever its name. */
    @Test
    void anApplicationDatatypeHasTheGenericForm() throws Exception {
        Datatype<String> custom = new Datatype<>() {
            @Override
            public String name() {
                return "DateRange";
            }

            @Override
            public String decode(BACnetValue value) throws BACnetProtocolException {
                if (value instanceof BACnetValue.CharacterString s) {
                    return s.text();
                }
                throw new BACnetProtocolException("DateRange: not a string");
            }

            @Override
            public BACnetValue encode(String value) {
                return BACnetValue.CharacterString.of(value);
            }
        };
        String json = BACnetJson.write(custom, "a");
        assertThat(json).isEqualTo("{\"type\":\"character-string\",\"value\":\"a\"}");
        assertThat(BACnetJson.read(custom, json, LIMITS)).isEqualTo("a");
        Datatype<List<String>> list = Datatypes.listOf(custom);
        assertThat(BACnetJson.read(list, BACnetJson.write(list, List.of("a", "b")), LIMITS)).containsExactly("a", "b");
        assertThatThrownBy(() -> BACnetJson.read(custom, "{\"type\":\"null\"}", LIMITS))
                .isInstanceOf(JsonFormatException.class).hasMessageNotContaining("DateRange: not");
    }

    private static List<Case> cases() throws Exception {
        List<Field> fields = new ArrayList<>(DatatypeRoundTripTest.codecFields());
        List<Case> cases = new ArrayList<>();
        for (Field field : fields) {
            field.setAccessible(true);
            @SuppressWarnings("unchecked")
            Datatype<Object> datatype = (Datatype<Object>) field.get(null);
            Class<?> java = (Class<?>) ((ParameterizedType) field.getGenericType()).getActualTypeArguments()[0];
            cases.add(new Case(datatype, DatatypeRoundTripTest.samples(java)));
        }
        cases.add(of(Datatypes.NULL, BACnetValue.Null.INSTANCE));
        cases.add(of(Datatypes.BOOLEAN, true, false));
        cases.add(of(Datatypes.UNSIGNED, 0L, -1L, 1L << 53));
        cases.add(of(Datatypes.INTEGER, Long.MIN_VALUE, Long.MAX_VALUE, -5L));
        cases.add(of(Datatypes.REAL, 1.5f, -0.0f, Float.NaN, Float.NEGATIVE_INFINITY, Float.MAX_VALUE,
                Float.MIN_VALUE));
        cases.add(of(Datatypes.DOUBLE, 0.1, -0.0, Double.NaN, Double.POSITIVE_INFINITY, Double.MIN_VALUE));
        cases.add(of(Datatypes.OCTET_STRING, new BACnetValue.OctetString(new byte[] {0, -1})));
        cases.add(of(Datatypes.CHARACTER_STRING, BACnetValue.CharacterString.of("a\"\\\n\u0001é\uD83D\uDE00"),
                BACnetValue.CharacterString.of(5, "é"),
                BACnetValue.CharacterString.fromEncoded(1, new byte[] {1})));
        cases.add(of(Datatypes.BIT_STRING, new BACnetValue.BitString(), new BACnetValue.BitString(true, false)));
        cases.add(of(Datatypes.ENUMERATED, 7L));
        cases.add(of(Datatypes.DATE, new BACnetValue.Date(-1, -1, -1, -1), new BACnetValue.Date(2154, 14, 34, 7)));
        cases.add(of(Datatypes.TIME, new BACnetValue.Time(-1, -1, -1, -1), new BACnetValue.Time(23, 59, 59, 99)));
        cases.add(of(Datatypes.OBJECT_IDENTIFIER, ObjectIdentifier.of(ObjectType.of(1023), 4194303)));
        cases.add(of(Datatypes.OBJECT_TYPE, ObjectType.DEVICE, ObjectType.of(200)));
        cases.add(of(Datatypes.PROPERTY_IDENTIFIER, PropertyIdentifier.PRESENT_VALUE,
                PropertyIdentifier.of(4_000_000), PropertyIdentifier.of(4_294_967_295L)));
        cases.add(of(Datatypes.EVENT_STATE, EventState.NORMAL, EventState.of(100)));
        cases.add(of(Datatypes.EVENT_TYPE, EventType.OUT_OF_RANGE, EventType.of(100)));
        cases.add(of(Datatypes.NOTIFY_TYPE, NotifyType.values()));
        cases.add(of(Datatypes.SEGMENTATION, Segmentation.BOTH, Segmentation.TRANSMIT, Segmentation.RECEIVE,
                Segmentation.NONE));
        cases.add(of(Datatypes.ANY, new BACnetValue.ValueList(List.of())));
        cases.add(of(Datatypes.TIME_STAMP, new TimeStamp.OfTime(new BACnetValue.Time(1, 2, 3, 4)),
                new TimeStamp.OfSequenceNumber(65535), new TimeStamp.OfDateTime(
                        new BACnetValue.Date(2026, 12, 14, 1), new BACnetValue.Time(1, 2, 3, 4))));
        return cases;
    }

    @SafeVarargs
    @SuppressWarnings("unchecked")
    private static <T> Case of(Datatype<T> datatype, T... samples) {
        return new Case((Datatype<Object>) datatype, List.of((Object[]) samples));
    }
}
