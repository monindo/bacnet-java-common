package com.monindo.protocol.bacnet.ede;

import static org.assertj.core.api.Assertions.assertThat;

import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.ObjectType;
import com.monindo.protocol.bacnet.kb.Requirement;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** Random documents and sets survive a write and a read; random input fails only with {@link EdeFormatException}. */
@Requirement("SEC-IN-005")
class EdeProperties {

    private static final EdeLimits SMALL = new EdeLimits(4096, 64, 512, 128, 20);
    private static final EdeReadOptions OPTIONS = EdeReadOptions.of(StandardCharsets.UTF_8);

    @Property(tries = 2000)
    @Requirement("REQ-EDE-001")
    void aWrittenDocumentReadsBack(@ForAll("points") EdePoint point, @ForAll("separators") char separator)
            throws IOException, EdeFormatException {
        EdeDocument document = new EdeDocument(new EdeHeader("p", "r", "t", "a"), List.of(point));
        StringBuilder out = new StringBuilder();
        Ede.write(document, out, EdeWriteOptions.DEFAULT.withFormulas(Ede.Formulas.KEEP).withSeparator(separator));
        EdeDocument back = Ede.read(new ByteArrayInputStream(out.toString().getBytes(StandardCharsets.UTF_8)),
                OPTIONS.withSeparator(separator));
        assertThat(back).isEqualTo(document);
    }

    @Property(tries = 500)
    @Requirement({"REQ-EDE-008", "REQ-EDE-010"})
    void aWrittenSetReadsBack(@ForAll("sets") EdeSet set) throws IOException, EdeFormatException {
        Map<EdeFile, byte[]> files = new EnumMap<>(EdeFile.class);
        for (EdeFile file : EdeFile.values()) {
            StringBuilder out = new StringBuilder();
            Ede.write(set, file, out, EdeWriteOptions.DEFAULT.withFormulas(Ede.Formulas.KEEP));
            files.put(file, out.toString().getBytes(StandardCharsets.UTF_8));
        }
        EdeSet back = Ede.readSet(file -> new ByteArrayInputStream(files.get(file)), OPTIONS);
        assertThat(back).isEqualTo(set);
    }

    @Property(tries = 3000)
    void randomBytesFailOnlyWithAFormatError(@ForAll byte[] bytes) throws IOException {
        onlyFormatError(bytes);
    }

    @Property(tries = 3000)
    void randomRowsFailOnlyWithAFormatError(@ForAll("tokens") List<String> tokens) throws IOException {
        onlyFormatError(("#\nVERSION_OF_LAYOUT;2.3\n\n" + String.join("", tokens)).getBytes(StandardCharsets.UTF_8));
    }

    @Property(tries = 3000)
    void aDamagedFileFailsOnlyWithAFormatError(@ForAll("points") EdePoint point, @ForAll int at,
                                               @ForAll("tokens") List<String> insert) throws IOException {
        StringBuilder out = new StringBuilder();
        Ede.write(new EdeDocument(new EdeHeader("p", "r", "t", "a"), List.of(point)), out);
        int from = Math.floorMod(at, out.length());
        out.insert(from, String.join("", insert));
        onlyFormatError(out.toString().getBytes(StandardCharsets.UTF_8));
        out.deleteCharAt(from);
        onlyFormatError(out.toString().getBytes(StandardCharsets.UTF_8));
    }

    @Property(tries = 2000)
    void aDamagedSetFailsOnlyWithAFormatError(@ForAll("sets") EdeSet set, @ForAll("files") EdeFile damaged,
                                              @ForAll int at, @ForAll("tokens") List<String> insert)
            throws IOException {
        Map<EdeFile, byte[]> files = new EnumMap<>(EdeFile.class);
        for (EdeFile file : EdeFile.values()) {
            StringBuilder out = new StringBuilder();
            Ede.write(set, file, out, EdeWriteOptions.DEFAULT);
            if (file == damaged) {
                out.insert(Math.floorMod(at, out.length()), String.join("", insert));
            }
            files.put(file, out.toString().getBytes(StandardCharsets.UTF_8));
        }
        try {
            Ede.readSet(file -> new ByteArrayInputStream(files.get(file)), OPTIONS.withLimits(SMALL));
        } catch (EdeFormatException expected) {
            // the only allowed failure: an IOException or a runtime exception fails the property
        }
    }

    private static void onlyFormatError(byte[] bytes) throws IOException {
        try {
            Ede.read(new ByteArrayInputStream(bytes), OPTIONS.withLimits(SMALL));
        } catch (EdeFormatException expected) {
            // the only allowed failure: an IOException or a runtime exception fails the property
        }
    }

    @Provide
    Arbitrary<List<String>> tokens() {
        return Arbitraries.of(";", "\r", "\n", "1", "0", "4194303", "99999999999", "-", ".", ",", "e999", "Y", "x",
                " ", "﻿", "\u0000", "é", "\"", "=", "#", "2.3", "keyname", "VERSION_OF_LAYOUT").list().ofMaxSize(60);
    }

    @Provide
    Arbitrary<Character> separators() {
        return Arbitraries.of(';', ',', '\t', '|');
    }

    @Provide
    Arbitrary<EdeFile> files() {
        return Arbitraries.of(EdeFile.class);
    }

    /** Texts that the writer keeps as they are: no separator, no control character, no leading '#'. */
    private static Arbitrary<String> text() {
        return Arbitraries.strings().withCharRange(' ', '~').withChars('é', '€').excludeChars(';', ',', '|')
                .ofMaxLength(30).filter(s -> s.isBlank() || s.strip().charAt(0) != '#');
    }

    @Provide
    Arbitrary<EdePoint> points() {
        Arbitrary<Optional<String>> optionalText = text().map(s -> Optional.of(s).filter(t -> !t.isEmpty()));
        Arbitrary<Optional<Double>> number = Arbitraries.doubles().between(-1e12, 1e12).ofScale(5).optional();
        Arbitrary<Optional<Boolean>> flag = Arbitraries.of(true, false).optional();
        Arbitrary<OptionalInt> small = Arbitraries.integers().between(0, 0xFFFF).optional()
                .map(o -> o.map(OptionalInt::of).orElse(OptionalInt.empty()));
        Arbitrary<Integer> instance = Arbitraries.integers().between(0, 4_194_302);
        Arbitrary<ObjectIdentifier> object = Combinators.combine(Arbitraries.integers().between(0, 1023), instance)
                .as((type, i) -> ObjectIdentifier.of(ObjectType.of(type), i));
        Arbitrary<List<Optional<Double>>> numbers = number.list().ofSize(5);
        Arbitrary<List<Optional<String>>> texts = optionalText.list().ofSize(2);
        // A blank or a header-label keyname is read back with a warning: the document would not be equal.
        Arbitrary<String> name = text().filter(s -> !s.isBlank() && !isLabel(s));
        return Combinators.combine(name, instance, object, texts, numbers, flag.list().ofSize(2),
                        small.list().ofSize(3), small)
                .as((key, device, o, t, n, f, codes, notification) -> new EdePoint(key, device, key, o, t.get(0),
                        n.get(0), n.get(1), n.get(2), f.get(0), f.get(1), n.get(3), n.get(4), codes.get(0),
                        codes.get(1), t.get(1), notification));
    }

    private static boolean isLabel(String keyName) {
        String label = EdeReader.normalise(keyName);
        return label.equals(EdeReader.TITLES) || label.equals(EdeReader.PROJECT_NAME)
                || label.equals(EdeReader.REFERENCE_VERSION) || label.equals(EdeReader.LAST_CHANGE)
                || label.equals(EdeReader.AUTHOR) || label.equals(EdeReader.LAYOUT);
    }

    /** Sets whose references agree: binary points on rows of at most two texts, multi-state points on others. */
    @Provide
    Arbitrary<EdeSet> sets() {
        Arbitrary<List<String>> stateTexts = text().list().ofMinSize(1).ofMaxSize(8);
        Arbitrary<ObjectType> type = Arbitraries.of(ObjectType.ANALOG_INPUT, ObjectType.BINARY_INPUT,
                ObjectType.BINARY_VALUE, ObjectType.MULTI_STATE_INPUT, ObjectType.MULTI_STATE_VALUE,
                ObjectType.DEVICE, ObjectType.of(200));
        Arbitrary<List<ObjectType>> types = type.list().ofMaxSize(12);
        Arbitrary<List<List<String>>> rows = stateTexts.list().ofSize(12);
        Arbitrary<List<Integer>> units = Arbitraries.integers().between(0, 0xFFFF).list().ofSize(12);
        Arbitrary<List<String>> names = text().list().ofSize(12);
        return Combinators.combine(types, rows, units, names).as((t, r, u, n) -> {
            List<EdePoint> points = new ArrayList<>();
            List<EdeStateText> texts = new ArrayList<>();
            for (int i = 0; i < t.size(); i++) {
                ObjectType objectType = t.get(i);
                // Unique and not blank: a keyname used twice or an empty text is read back with a warning.
                EdePoint.Builder b = EdePoint.builder(1, ObjectIdentifier.of(objectType, i))
                        .keyName("k" + i + "." + n.get(i)).objectName("o" + n.get(i));
                boolean binary = EdeSet.isBinary(objectType);
                boolean multiState = objectType.equals(ObjectType.MULTI_STATE_INPUT)
                        || objectType.equals(ObjectType.MULTI_STATE_VALUE);
                if (binary || multiState) {
                    List<String> row = binary ? r.get(i).subList(0, Math.min(2, r.get(i).size())) : r.get(i);
                    texts.add(new EdeStateText(i + 1, row));
                    b.stateTextReference(i + 1);
                } else if (objectType.equals(ObjectType.ANALOG_INPUT)) {
                    b.unitCode(u.get(i));
                }
                points.add(b.build());
            }
            return EdeSet.of(new EdeDocument(new EdeHeader("p", "1", "t", "a"), points), texts);
        });
    }
}
