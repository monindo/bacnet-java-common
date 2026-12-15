package com.monindo.protocol.bacnet.json;

import static org.assertj.core.api.Assertions.assertThat;

import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.kb.Requirement;
import java.util.List;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** Random values survive the JSON form; random documents fail only with {@link JsonFormatException}. */
@Requirement("SEC-IN-004")
class JsonProperties {

    @Property(tries = 2000)
    void everyValueReadsBack(@ForAll("values") BACnetValue value) throws JsonFormatException {
        assertThat(BACnetJson.readValue(BACnetJson.write(value), JsonLimits.DEFAULT)).isEqualTo(value);
    }

    @Property(tries = 3000)
    void randomTextFailsOnlyWithAFormatError(@ForAll String text) {
        onlyFormatError(text);
    }

    @Property(tries = 3000)
    void randomTokensFailOnlyWithAFormatError(@ForAll("tokens") List<String> tokens) {
        onlyFormatError(String.join("", tokens));
    }

    @Property(tries = 3000)
    void aDamagedDocumentFailsOnlyWithAFormatError(@ForAll("values") BACnetValue value, @ForAll int at,
                                                   @ForAll("tokens") List<String> insert) {
        String json = BACnetJson.write(value);
        int from = Math.floorMod(at, json.length());
        onlyFormatError(json.substring(0, from) + String.join("", insert) + json.substring(from));
        onlyFormatError(json.substring(0, from) + json.substring(from + 1));
    }

    private static void onlyFormatError(String json) {
        try {
            BACnetJson.readValue(json, JsonLimits.DEFAULT);
        } catch (JsonFormatException expected) {
            // the only allowed failure
        }
    }

    @Provide
    Arbitrary<List<String>> tokens() {
        return Arbitraries.of("{", "}", "[", "]", ",", ":", "\"", "\\", "\\u", "d800", "-", ".", "e", "0", "9",
                "null", "true", " ", "\"type\"", "\"value\"", "\"tag\"", "\"charset\"", "\"octets\"", "\"list\"",
                "\"unsigned\"", "\"constructed\"", "\"date\"", "999999999999999999999").list().ofMaxSize(12);
    }

    @Provide
    Arbitrary<BACnetValue> values() {
        return values(3);
    }

    private static Arbitrary<BACnetValue> values(int depth) {
        Arbitrary<byte[]> octets = Arbitraries.bytes().array(byte[].class).ofMaxSize(8);
        Arbitrary<Integer> tag = Arbitraries.integers().between(0, 254);
        List<Arbitrary<BACnetValue>> leaves = List.of(
                Arbitraries.just(BACnetValue.Null.INSTANCE),
                Arbitraries.of(true, false).map(BACnetValue.Bool::new),
                Arbitraries.longs().map(BACnetValue.Unsigned::new),
                Arbitraries.longs().map(BACnetValue.Signed::new),
                Arbitraries.integers().map(i -> new BACnetValue.Real(Float.intBitsToFloat(i))),
                Arbitraries.longs().map(l -> new BACnetValue.DoubleValue(Double.longBitsToDouble(l))),
                octets.map(BACnetValue.OctetString::new),
                Arbitraries.strings().ofMaxLength(8).map(BACnetValue.CharacterString::of),
                Combinators.combine(Arbitraries.integers().between(0, 255), octets)
                        .as(BACnetValue.CharacterString::fromEncoded),
                Arbitraries.of(true, false).list().ofMaxSize(12).map(bits -> {
                    boolean[] array = new boolean[bits.size()];
                    for (int i = 0; i < array.length; i++) {
                        array[i] = bits.get(i);
                    }
                    return new BACnetValue.BitString(array);
                }),
                Arbitraries.longs().map(BACnetValue.Enumerated::new),
                Combinators.combine(field(1900, 2154), field(1, 14), field(1, 34), field(1, 7))
                        .as(BACnetValue.Date::new),
                Combinators.combine(field(0, 23), field(0, 59), field(0, 59), field(0, 99))
                        .as(BACnetValue.Time::new),
                Arbitraries.integers().map(i -> new BACnetValue.ObjectId(ObjectIdentifier.fromEncoded(i))),
                Combinators.combine(tag, octets).as(BACnetValue.Context::new));
        Arbitrary<BACnetValue> leaf = Arbitraries.oneOf(List.copyOf(leaves));
        if (depth == 0) {
            return leaf;
        }
        Arbitrary<List<BACnetValue>> children = values(depth - 1).list().ofMaxSize(3);
        return Arbitraries.oneOf(leaf, Combinators.combine(tag, children).as(BACnetValue.Constructed::new),
                children.map(BACnetValue.ValueList::new));
    }

    private static Arbitrary<Integer> field(int min, int max) {
        return Arbitraries.oneOf(Arbitraries.just(-1), Arbitraries.integers().between(min, max));
    }
}
