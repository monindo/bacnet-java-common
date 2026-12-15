package com.monindo.protocol.bacnet.ede;

import static org.assertj.core.api.Assertions.assertThat;

import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.ObjectType;
import com.monindo.protocol.bacnet.kb.Requirement;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** Random documents survive a write and a read; random input fails only with {@link EdeFormatException}. */
@Requirement("SEC-IN-005")
class EdeProperties {

    private static final EdeLimits SMALL = new EdeLimits(4096, 64, 512, 128, 20);

    @Property(tries = 2000)
    void aWrittenDocumentReadsBack(@ForAll("points") EdePoint point) throws IOException, EdeFormatException {
        EdeDocument document = new EdeDocument(new EdeHeader("p", "r", "t", "a", 4), List.of(point));
        StringBuilder out = new StringBuilder();
        Ede.write(document, out, Ede.Formulas.KEEP);
        assertThat(read(out.toString().getBytes(StandardCharsets.UTF_8), EdeLimits.DEFAULT)).isEqualTo(document);
    }

    @Property(tries = 3000)
    void randomBytesFailOnlyWithAFormatError(@ForAll byte[] bytes) throws IOException {
        onlyFormatError(bytes);
    }

    @Property(tries = 3000)
    void randomRowsFailOnlyWithAFormatError(@ForAll("tokens") List<String> tokens) throws IOException {
        onlyFormatError(("\n\n\n\n\nx;4\n\n\n" + String.join("", tokens)).getBytes(StandardCharsets.UTF_8));
    }

    @Property(tries = 3000)
    void aDamagedFileFailsOnlyWithAFormatError(@ForAll("points") EdePoint point, @ForAll int at,
                                               @ForAll("tokens") List<String> insert) throws IOException {
        StringBuilder out = new StringBuilder();
        Ede.write(new EdeDocument(new EdeHeader("p", "r", "t", "a", 4), List.of(point)), out);
        int from = Math.floorMod(at, out.length());
        out.insert(from, String.join("", insert));
        onlyFormatError(out.toString().getBytes(StandardCharsets.UTF_8));
        out.deleteCharAt(from);
        onlyFormatError(out.toString().getBytes(StandardCharsets.UTF_8));
    }

    private static EdeDocument read(byte[] bytes, EdeLimits limits) throws IOException, EdeFormatException {
        return Ede.read(new ByteArrayInputStream(bytes), StandardCharsets.UTF_8, limits);
    }

    private static void onlyFormatError(byte[] bytes) throws IOException {
        try {
            read(bytes, SMALL);
        } catch (EdeFormatException expected) {
            // the only allowed failure: an IOException or a runtime exception fails the property
        }
    }

    @Provide
    Arbitrary<List<String>> tokens() {
        return Arbitraries.of(";", "\r", "\n", "1", "0", "4194303", "99999999999", "-", ".", ",", "e999", "Y", "x",
                " ", "﻿", "\u0000", "é", "\"", "=").list().ofMaxSize(60);
    }

    @Provide
    Arbitrary<EdePoint> points() {
        // Texts the writer keeps as they are: no separator and no control character.
        Arbitrary<String> text = Arbitraries.strings().withCharRange(' ', '~').withChars('é', '€')
                .excludeChars(';').ofMaxLength(30);
        Arbitrary<Optional<String>> optionalText = text.map(s -> Optional.of(s).filter(t -> !t.isEmpty()));
        Arbitrary<Optional<Double>> number = Arbitraries.doubles().between(-1e12, 1e12).ofScale(5).optional();
        Arbitrary<Optional<Boolean>> flag = Arbitraries.of(true, false).optional();
        Arbitrary<OptionalInt> small = Arbitraries.integers().between(0, 0xFFFF).optional()
                .map(o -> o.map(OptionalInt::of).orElse(OptionalInt.empty()));
        Arbitrary<Integer> instance = Arbitraries.integers().between(0, 4_194_302);
        Arbitrary<ObjectIdentifier> object = Combinators.combine(Arbitraries.integers().between(0, 1023), instance)
                .as((type, i) -> ObjectIdentifier.of(ObjectType.of(type), i));
        Arbitrary<List<Optional<Double>>> numbers = number.list().ofSize(5);
        Arbitrary<List<Optional<String>>> texts = optionalText.list().ofSize(3);
        return Combinators.combine(text, instance, object, texts, numbers, flag.list().ofSize(2), small, small)
                .as((name, device, o, t, n, f, unit, notification) -> new EdePoint(name, device, name, o, t.get(0),
                        n.get(0), n.get(1), n.get(2), f.get(0), f.get(1), n.get(3), n.get(4), t.get(1), unit,
                        t.get(2), notification));
    }
}
