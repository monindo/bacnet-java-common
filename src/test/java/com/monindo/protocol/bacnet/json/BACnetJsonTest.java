package com.monindo.protocol.bacnet.json;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.ObjectType;
import com.monindo.protocol.bacnet.kb.Requirement;
import com.monindo.protocol.bacnet.type.Datatype;
import com.monindo.protocol.bacnet.type.Datatypes;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The generic form, the strictness of the reader and each of its limits. */
class BACnetJsonTest {

    private static final JsonLimits LIMITS = JsonLimits.DEFAULT;

    /** The form is frozen: a change of one of these lines breaks documents that applications have stored. */
    @Test
    void theGenericFormOfEveryValue() throws Exception {
        List<BACnetValue> values = List.of(BACnetValue.Null.INSTANCE, new BACnetValue.Bool(true),
                new BACnetValue.Unsigned(-1), new BACnetValue.Signed(-9_007_199_254_740_991L),
                new BACnetValue.Real(21.5f), new BACnetValue.DoubleValue(Double.NaN),
                new BACnetValue.OctetString(new byte[] {10, 27}), BACnetValue.CharacterString.of("Zone 1"),
                BACnetValue.CharacterString.of(5, "é"),
                BACnetValue.CharacterString.fromEncoded(1, new byte[] {(byte) 0x82}),
                new BACnetValue.BitString(true, false, true), new BACnetValue.Enumerated(62),
                new BACnetValue.Date(2026, 12, 14, 1), new BACnetValue.Time(10, 30, -1, -1),
                new BACnetValue.ObjectId(ObjectIdentifier.of(ObjectType.ANALOG_INPUT, 7)),
                new BACnetValue.Context(2, new byte[] {1}),
                new BACnetValue.Constructed(3, List.of(BACnetValue.Null.INSTANCE)),
                new BACnetValue.ValueList(List.of()));
        List<String> forms = List.of(
                "{'type':'null'}",
                "{'type':'boolean','value':true}",
                "{'type':'unsigned','value':'18446744073709551615'}",
                "{'type':'signed','value':-9007199254740991}",
                "{'type':'real','value':21.5}",
                "{'type':'double','value':'NaN'}",
                "{'type':'octet-string','value':'0a1b'}",
                "{'type':'character-string','value':'Zone 1'}",
                "{'type':'character-string','value':'é','charset':5}",
                "{'type':'character-string','charset':1,'octets':'82'}",
                "{'type':'bit-string','value':'101'}",
                "{'type':'enumerated','value':62}",
                "{'type':'date','value':{'year':2026,'month':12,'day':14,'dayOfWeek':1}}",
                "{'type':'time','value':{'hour':10,'minute':30,'second':null,'hundredths':null}}",
                "{'type':'object-identifier','value':{'type':'analog-input','instance':7}}",
                "{'type':'context','tag':2,'value':'01'}",
                "{'type':'constructed','tag':3,'value':[{'type':'null'}]}",
                "{'type':'list','value':[]}");
        for (int i = 0; i < values.size(); i++) {
            String form = forms.get(i).replace('\'', '"');
            assertThat(BACnetJson.write(values.get(i))).isEqualTo(form);
            assertThat(BACnetJson.readValue(form, LIMITS)).isEqualTo(values.get(i));
        }
    }

    /** A text that does not give back the received octets is kept as octets. */
    @Test
    void charactersThatDoNotEncodeBackAreKeptAsOctets() throws Exception {
        for (BACnetValue value : List.of(
                BACnetValue.CharacterString.fromEncoded(0, new byte[] {(byte) 0xC3}),
                BACnetValue.CharacterString.of("\uD800"),
                BACnetValue.CharacterString.fromEncoded(4, new byte[] {0}))) {
            String json = BACnetJson.write(value);
            assertThat(json).contains("\"octets\"");
            assertThat(BACnetJson.readValue(json, LIMITS)).isEqualTo(value);
        }
    }

    @Test
    void integersAreReadAsNumbersOrStringsAndWhiteSpaceAndEscapesAreAccepted() throws Exception {
        assertThat(BACnetJson.readValue(" {\t\"value\" : \"5\" ,\r\n\"type\":\"unsigned\" } ", LIMITS))
                .isEqualTo(new BACnetValue.Unsigned(5));
        assertThat(BACnetJson.readValue("{\"type\":\"character-string\",\"value\":"
                + "\"\\u00e9\\u00C9\\/\\b\\f\\n\\r\\t\\\"\\\\\"}", LIMITS))
                .isEqualTo(BACnetValue.CharacterString.of("éÉ/\b\f\n\r\t\"\\"));
        assertThat(BACnetJson.readValue("{\"type\":\"real\",\"value\":2E+1}", LIMITS))
                .isEqualTo(new BACnetValue.Real(20));
        assertThat(BACnetJson.readValue("{\"type\":\"double\",\"value\":-2.5e-1}", LIMITS))
                .isEqualTo(new BACnetValue.DoubleValue(-0.25));
    }

    @Test
    @Requirement("SEC-IN-004")
    void theReaderIsStrict() {
        for (String json : List.of(
                "", " ", "{", "[", "\"", "{\"type\"", "{\"type\":}", "{type:1}", "{\"type\":\"null\",}",
                "{\"type\":\"null\"} x", "{\"type\":\"null\"}{}", "\uFEFF{\"type\":\"null\"}",
                "{\"type\":\"null\",\"type\":\"null\"}", "{\"type\":\"null\",\"value\":null}",
                "{\"type\":\"nothing\"}", "{\"type\":1}", "{}", "[]", "1", "nul", "tru", "fals",
                "{\"type\":\"unsigned\"}", "{\"type\":\"unsigned\",\"value\":01}",
                "{\"type\":\"unsigned\",\"value\":1.0}", "{\"type\":\"unsigned\",\"value\":-1}",
                "{\"type\":\"unsigned\",\"value\":\"+1\"}", "{\"type\":\"unsigned\",\"value\":18446744073709551616}",
                "{\"type\":\"signed\",\"value\":9223372036854775808}", "{\"type\":\"signed\",\"value\":-}",
                "{\"type\":\"signed\",\"value\":1.}", "{\"type\":\"signed\",\"value\":1e}",
                "{\"type\":\"real\",\"value\":1e99}", "{\"type\":\"double\",\"value\":1e999}",
                "{\"type\":\"real\",\"value\":\"1.5\"}", "{\"type\":\"real\",\"value\":null}",
                "{\"type\":\"octet-string\",\"value\":\"0\"}", "{\"type\":\"octet-string\",\"value\":\"zz\"}",
                "{\"type\":\"bit-string\",\"value\":\"012\"}",
                "{\"type\":\"character-string\",\"value\":\"\u0001\"}",
                "{\"type\":\"character-string\",\"value\":\"\\x\"}",
                "{\"type\":\"character-string\",\"value\":\"\\u12g4\"}",
                "{\"type\":\"character-string\",\"value\":\"\\ud800\"}",
                "{\"type\":\"character-string\",\"value\":\"\\udc00\"}",
                "{\"type\":\"character-string\",\"value\":\"\uD800x\"}",
                "{\"type\":\"character-string\",\"value\":\"é€\",\"charset\":5}",
                "{\"type\":\"character-string\",\"value\":\"a\",\"charset\":9}",
                "{\"type\":\"character-string\",\"charset\":999,\"octets\":\"00\"}",
                "{\"type\":\"character-string\",\"value\":\"a\",\"charset\":0,\"octets\":\"61\"}",
                "{\"type\":\"date\",\"value\":{\"year\":1800,\"month\":1,\"day\":1,\"dayOfWeek\":1}}",
                "{\"type\":\"date\",\"value\":{\"year\":-1,\"month\":1,\"day\":1,\"dayOfWeek\":1}}",
                "{\"type\":\"time\",\"value\":{\"hour\":1}}",
                "{\"type\":\"object-identifier\",\"value\":{\"type\":\"nothing\",\"instance\":1}}",
                "{\"type\":\"object-identifier\",\"value\":{\"type\":true,\"instance\":1}}",
                "{\"type\":\"object-identifier\",\"value\":{\"type\":2000,\"instance\":1}}",
                "{\"type\":\"object-identifier\",\"value\":{\"type\":1,\"instance\":4194304}}",
                "{\"type\":\"context\",\"tag\":255,\"value\":\"\"}")) {
            assertThatThrownBy(() -> BACnetJson.readValue(json, LIMITS)).as(json)
                    .isInstanceOf(JsonFormatException.class);
        }
    }

    @Test
    void anErrorGivesThePlaceAndNoTextOfTheDocument() {
        assertThatThrownBy(() -> BACnetJson.readValue("{\"type\":\"secret-thing\"}", LIMITS))
                .isInstanceOfSatisfying(JsonFormatException.class, e -> {
                    assertThat(e.offset()).isZero();
                    assertThat(e.getMessage()).doesNotContain("secret-thing");
                });
        assertThatThrownBy(() -> BACnetJson.readValue("{\"type\":\"null\",\"secret\":1}", LIMITS))
                .isInstanceOfSatisfying(JsonFormatException.class, e -> {
                    assertThat(e.offset()).isEqualTo(24);
                    assertThat(e.getMessage()).doesNotContain("secret").endsWith("at offset 24");
                });
    }

    @Test
    @Requirement("SEC-IN-004")
    void theLengthOfTheDocumentIsBounded() throws Exception {
        String json = "{\"type\":\"null\"}";
        BACnetJson.readValue(json, new JsonLimits(json.length(), 80, 100, 100));
        refused(json, new JsonLimits(json.length() - 1, 80, 100, 100), "longer than");
    }

    @Test
    @Requirement("SEC-IN-004")
    void theNestingIsBounded() throws Exception {
        String json = "{\"type\":\"list\",\"value\":[]}";
        BACnetJson.readValue(json, new JsonLimits(1000, 2, 100, 100));
        refused(json, new JsonLimits(1000, 1, 100, 100), "nesting deeper");
        refused("[".repeat(100_000), LIMITS, "nesting deeper");
        refused("{\"a\":".repeat(100_000), LIMITS, "nesting deeper");
    }

    @Test
    @Requirement("SEC-IN-004")
    void theNumberOfValuesIsBounded() throws Exception {
        String json = "{\"type\":\"list\",\"value\":[]}";
        BACnetJson.readValue(json, new JsonLimits(1000, 80, 3, 100));
        refused(json, new JsonLimits(1000, 80, 2, 100), "more than 2 values");
    }

    @Test
    @Requirement("SEC-IN-004")
    void theLengthOfAStringIsBounded() throws Exception {
        String json = "{\"type\":\"null\"}";
        BACnetJson.readValue(json, new JsonLimits(1000, 80, 100, 4));
        refused(json, new JsonLimits(1000, 80, 100, 3), "string longer");
    }

    @Test
    @Requirement("SEC-IN-004")
    void theLengthOfANumberIsBounded() {
        String head = "{\"type\":\"double\",\"value\":";
        refused(head + "1." + "1".repeat(63) + "}", LIMITS, "number longer");
        refused(head + "1".repeat(100_000) + "}", LIMITS, "number longer");
    }

    @Test
    @Requirement("SEC-IN-004")
    void theBacnetValuesAreBoundedLikeTheValuesOfOneApdu() throws Exception {
        BACnetJson.readValue(constructed(32), LIMITS);
        refused(constructed(33), LIMITS, "nested deeper than 32");
        BACnetJson.readValue(nulls(10_000), LIMITS);
        refused(nulls(10_001), LIMITS, "more than 10000 BACnet values");
        // The bound holds for the whole document, across the generic values of a typed read.
        String element = BACnetJson.write(new BACnetValue.ValueList(
                Collections.nCopies(5_001, BACnetValue.Null.INSTANCE)));
        assertThatThrownBy(() -> BACnetJson.read(Datatypes.listOf(Datatypes.ANY), "[" + element + "," + element + "]",
                LIMITS)).isInstanceOf(JsonFormatException.class).hasMessageContaining("BACnet values");
    }

    @Test
    @Requirement("SEC-IN-004")
    void theWriterRefusesWhatTheDefaultReaderWouldRefuse() {
        BACnetValue value = BACnetValue.Null.INSTANCE;
        for (int i = 0; i < 10_000; i++) {
            value = new BACnetValue.Constructed(0, List.of(value));
        }
        BACnetValue deep = value;
        assertThatThrownBy(() -> BACnetJson.write(deep)).isInstanceOf(IllegalArgumentException.class);
        BACnetValue justTooDeep = BACnetValue.Null.INSTANCE;
        for (int i = 0; i < 40; i++) {
            justTooDeep = new BACnetValue.ValueList(List.of(justTooDeep));
        }
        BACnetValue refused = justTooDeep;
        assertThatThrownBy(() -> BACnetJson.write(refused)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void limitsArePositiveAndTheDepthHasACeiling() {
        for (int[] l : new int[][] {{0, 1, 1, 1}, {1, 0, 1, 1}, {1, 1, 0, 1}, {1, 1, 1, 0}, {1, 513, 1, 1}}) {
            assertThatThrownBy(() -> new JsonLimits(l[0], l[1], l[2], l[3]))
                    .isInstanceOf(IllegalArgumentException.class);
        }
        assertThat(new JsonLimits(1, 512, 1, 1).maxDepth()).isEqualTo(512);
    }

    /** A datatype of the library that has no form would silently get the generic one. */
    @Test
    void everyDatatypeOfTheLibraryHasItsOwnForm() throws Exception {
        List<String> names = new ArrayList<>();
        for (String holder : List.of("Codecs", "Handwritten", "Datatypes")) {
            for (Field field : Class.forName("com.monindo.protocol.bacnet.type." + holder).getDeclaredFields()) {
                if (Datatype.class.isAssignableFrom(field.getType())) {
                    field.setAccessible(true);
                    names.add(((Datatype<?>) field.get(null)).name());
                }
            }
        }
        assertThat(JsonCodecs.FORMS.keySet()).containsAll(names);
        // TIME_STAMP is in two holders; every other name stands for one datatype.
        assertThat(names.stream().distinct().count()).isEqualTo(names.size() - 1);
    }

    private static void refused(String json, JsonLimits limits, String reason) {
        assertThatThrownBy(() -> BACnetJson.readValue(json, limits))
                .isInstanceOf(JsonFormatException.class).hasMessageContaining(reason);
    }

    private static String constructed(int depth) {
        return "{\"type\":\"constructed\",\"tag\":0,\"value\":[".repeat(depth) + "]}".repeat(depth);
    }

    private static String nulls(int count) {
        return "{\"type\":\"list\",\"value\":["
                + String.join(",", Collections.nCopies(count, "{\"type\":\"null\"}")) + "]}";
    }
}
