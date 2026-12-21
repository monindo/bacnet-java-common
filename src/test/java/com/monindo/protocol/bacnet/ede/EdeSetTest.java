package com.monindo.protocol.bacnet.ede;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.ObjectType;
import com.monindo.protocol.bacnet.kb.Requirement;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URISyntaxException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Whole EDE sets: the four files, the references between them, and our own sample sets. */
@Requirement("SEC-IN-005")
class EdeSetTest {

    private static final Charset WINDOWS = Charset.forName("windows-1252");
    private static final EdeReadOptions UTF_8 = EdeReadOptions.of(StandardCharsets.UTF_8);

    private static Path samples() throws URISyntaxException {
        return Path.of(EdeSetTest.class.getResource("/ede/SampleA_EDE.csv").toURI()).getParent();
    }

    private static EdeSet sampleA() throws Exception {
        return Ede.readSet(samples(), "SampleA", EdeReadOptions.of(WINDOWS));
    }

    /** A set in memory: the files that the map does not hold are not in the set. */
    private static EdeSet read(Map<EdeFile, String> files, EdeReadOptions options)
            throws IOException, EdeFormatException {
        return Ede.readSet(file -> files.containsKey(file)
                ? new ByteArrayInputStream(files.get(file).getBytes(StandardCharsets.UTF_8)) : null, options);
    }

    private static Map<EdeFile, String> files(String points, String stateTexts) {
        Map<EdeFile, String> files = new EnumMap<>(EdeFile.class);
        files.put(EdeFile.EDE, EdeTest.HEADER + points);
        files.put(EdeFile.STATE_TEXTS, stateTexts);
        files.put(EdeFile.UNITS, "62;degrees-celsius\n");
        files.put(EdeFile.OBJECT_TYPES, "");
        return files;
    }

    private static void refused(Map<EdeFile, String> files, EdeFile file, int row, int column, String reason) {
        assertThatThrownBy(() -> read(files, UTF_8)).isInstanceOfSatisfying(EdeFormatException.class, e -> {
            assertThat(e.file()).isEqualTo(file);
            assertThat(e.row()).isEqualTo(row);
            assertThat(e.column()).isEqualTo(column);
            assertThat(e.getMessage()).startsWith(reason);
        });
    }

    private static EdePoint point(ObjectType type, int instance, int reference) {
        return EdePoint.builder(1, ObjectIdentifier.of(type, instance)).keyName("k" + type.value() + "." + instance)
                .objectName("n").stateTextReference(reference).build();
    }

    @Test
    @Requirement({"REQ-EDE-002", "REQ-EDE-003", "REQ-EDE-005", "REQ-EDE-008"})
    void sampleSetAReadsWithEveryToleratedForm() throws Exception {
        EdeSet set = sampleA();
        assertThat(set.warnings()).isEmpty();
        EdeDocument document = set.document();
        assertThat(document.header()).isEqualTo(new EdeHeader("Test hall 2", "12", "19.12.2026 10:15", "Test bench",
                EdeLayout.V2_3));
        assertThat(document.points()).extracting(EdePoint::keyName).containsExactly("Hall2.Dev", "Hall2.Temp",
                "Hall2.Heat", "Hall2.Door", "Hall2.Pump", "Hall2.Mode", "Hall2.Alarm");
        EdePoint temperature = document.points().get(1);
        assertThat(temperature).isEqualTo(new EdePoint("Hall2.Temp", 7001, "Hall température",
                ObjectIdentifier.of(ObjectType.ANALOG_INPUT, 1), Optional.of("Hall air"), Optional.empty(),
                Optional.of(-20.0), Optional.of(50.0), Optional.of(false), Optional.empty(), Optional.of(35.5),
                Optional.of(5.0), OptionalInt.empty(), OptionalInt.of(62), Optional.of("R:1"), OptionalInt.of(3)));
        assertThat(set.stateTexts(document.points().get(3))).contains(List.of("Closed", "Open"));
        assertThat(set.stateTexts(document.points().get(5))).contains(List.of("Auto", "Manual", "Off",
                "Frost protection"));
        assertThat(set.stateTexts(document.points().get(6))).contains(List.of("Normal", "Fault", "Maintenance"));
        assertThat(set.stateTexts(temperature)).isEmpty();
        assertThat(set.units()).containsExactly(new EdeCodeText(62, "°C"), new EdeCodeText(98, "%"));
        assertThat(set.objectTypes()).hasSize(7).contains(new EdeCodeText(19, "Multi-state Value"));
        assertThat(set.stateTexts()).extracting(EdeStateText::reference).containsExactly(1, 2, 3, 4);
    }

    @Test
    @Requirement({"REQ-EDE-001", "REQ-EDE-010", "REQ-EDE-011"})
    void aWrittenSetReadsBackEqual(@TempDir Path dir) throws Exception {
        EdeSet set = sampleA();
        Ede.writeSet(set, dir, "Copy", EdeWriteOptions.DEFAULT);
        try (var listing = Files.list(dir)) {
            assertThat(listing.map(p -> p.getFileName().toString()).sorted()).containsExactly("Copy_EDE.csv",
                    "Copy_ObjTypes.csv", "Copy_StateTexts.csv", "Copy_Units.csv");
        }
        assertThat(Ede.readSet(dir, "Copy", UTF_8)).isEqualTo(set);
        assertThat(Files.readString(dir.resolve("Copy_StateTexts.csv"))).isEqualTo("""
                # BACnet engineering data exchange (EDE) state texts;;;;
                #reference;text 1 or inactive text;text 2 or active text;text 3;text 4
                1;Closed;Open;;
                2;Off;On;;
                3;Auto;Manual;Off;Frost protection
                4;Normal;Fault;Maintenance;
                """.replace("\n", "\r\n"));
        assertThat(Files.readString(dir.resolve("Copy_Units.csv"))).isEqualTo("""
                # BACnet engineering data exchange (EDE) engineering units;
                #code;unit text
                62;°C
                98;%
                """.replace("\n", "\r\n"));
        // A second write replaces the files.
        Ede.writeSet(set.withHeader(new EdeHeader("Other", "13", "", "")), dir, "Copy", EdeWriteOptions.DEFAULT);
        assertThat(Ede.readSet(dir, "Copy", UTF_8).document().header().projectName()).isEqualTo("Other");
    }

    @Test
    void theWriteCharsetIsUsedAndATextItCannotEncodeFails(@TempDir Path dir) throws Exception {
        EdeSet set = sampleA();
        Ede.writeSet(set, dir, "A", EdeWriteOptions.DEFAULT.withCharset(WINDOWS));
        assertThat(Ede.readSet(dir, "A", EdeReadOptions.of(WINDOWS))).isEqualTo(set);
        EdeSet chinese = EdeSet.of(EdeTest.document(EdeTest.point("温度", 1)), List.of());
        assertThatThrownBy(() -> Ede.writeSet(chinese, dir, "B", EdeWriteOptions.DEFAULT.withCharset(WINDOWS)))
                .isInstanceOf(IOException.class);
    }

    @Test
    @Requirement({"REQ-EDE-002", "REQ-EDE-010"})
    void sampleSetBIsLayoutTwoTwoWithoutUnitAndObjectTypeFiles() throws Exception {
        EdeSet set = Ede.readSet(samples(), "SampleB", UTF_8);
        assertThat(set.document().header().layout()).isEqualTo(EdeLayout.V2_2);
        EdePoint fan = set.document().points().get(0);
        assertThat(fan.notificationClass()).as("column 17 is not in layout 2.2").isEmpty();
        assertThat(set.stateTexts(fan)).contains(List.of("Stopped", "Running"));
        assertThat(set.units()).isEmpty();
        assertThat(set.objectTypes()).isEmpty();
        assertThat(set.warnings()).containsExactly(
                new EdeWarning(EdeFile.EDE, 8, 15, "unit code not listed in the unit file"),
                new EdeWarning(EdeFile.EDE, 9, 4, "proprietary object type not listed in the object-type file"));
        assertThatThrownBy(() -> Ede.readSet(samples(), "SampleB", UTF_8.withStrict(true)))
                .isInstanceOfSatisfying(EdeFormatException.class, e -> {
                    assertThat(e.file()).isEqualTo(EdeFile.EDE);
                    assertThat(e.row()).isEqualTo(8);
                    assertThat(e.column()).isEqualTo(15);
                });
    }

    @Test
    void theWarningsOfTheEdeFileComeFirst() throws Exception {
        Map<EdeFile, String> files = files("k;1;n;0;1;;;;;;;;;;99\nk;1;n;0;2\n", "");
        EdeSet set = read(files, UTF_8);
        assertThat(set.warnings()).containsExactly(
                new EdeWarning(EdeFile.EDE, 10, 1, "keyname already used at row 9"),
                new EdeWarning(EdeFile.EDE, 9, 15, "unit code not listed in the unit file"));
        assertThat(set.document().warnings()).containsExactly(set.warnings().get(0));
    }

    @Test
    @Requirement("REQ-EDE-004")
    void theOtherFilesMayRepeatTheHeaderBeforeTheirRows() throws Exception {
        String header = "# title\nPROJECT_NAME;Plant\nVERSION_OF_REFERENCEFILE;7\nTIMESTAMP_OF_LAST_CHANGE;today\n"
                + "AUTHOR_OF_LAST_CHANGE;me\nVERSION_OF_LAYOUT;2.3\n#reference;text 1\n";
        Map<EdeFile, String> files = files("k;1;n;3;1;;;;;;;;;1;62\n", header + "1;Off;On\n");
        files.put(EdeFile.UNITS, header + "62;degrees-celsius\n");
        files.put(EdeFile.OBJECT_TYPES, header + "3;binary-input\n");
        EdeSet set = read(files, UTF_8.withStrict(true));
        assertThat(set.stateTexts()).containsExactly(new EdeStateText(1, List.of("Off", "On")));
        assertThat(set.units()).containsExactly(new EdeCodeText(62, "degrees-celsius"));
        assertThat(set.objectTypes()).containsExactly(new EdeCodeText(3, "binary-input"));
        // After the first row a label is a bad reference.
        files.put(EdeFile.STATE_TEXTS, "1;Off;On\nPROJECT_NAME;x\n");
        refused(files, EdeFile.STATE_TEXTS, 2, 1, "not a whole number");
    }

    @Test
    void aSetWithoutAnEdeFileIsRefused() {
        Map<EdeFile, String> files = files("", "");
        files.remove(EdeFile.EDE);
        refused(files, EdeFile.EDE, 0, 0, "the set has no EDE file");
    }

    @Test
    @Requirement("REQ-EDE-008")
    void referencesThatDoNotAgreeAreRefused() {
        refused(files("k;1;n;3;1;;;;;;;;;5\n", "1;Off;On\n"), EdeFile.EDE, 9, 14,
                "state-text reference without a row");
        refused(files("k;1;n;3;1;;;;;;;;;1\nm;1;n;13;1;;;;;;;;;1\n", "1;Off;On\n"), EdeFile.EDE, 10, 14,
                "a state-text row is used by binary and by multi-state points");
        refused(files("k;1;n;3;1;;;;;;;;;1\n", "1;Off;On;Fault\n"), EdeFile.EDE, 9, 14,
                "a binary point refers to a state-text row of more than two texts");
        // Empty texts at the end of a row do not count.
        assertThat(catchSet(files("k;1;n;3;1;;;;;;;;;1\n", "1;Off;On;;;\n"))).isNotNull();
    }

    private static EdeSet catchSet(Map<EdeFile, String> files) {
        try {
            return read(files, UTF_8);
        } catch (IOException | EdeFormatException e) {
            throw new AssertionError(e);
        }
    }

    @Test
    void badRowsOfTheOtherFilesNameTheirFile() {
        refused(files("", "1;a\n# c\n1;b\n"), EdeFile.STATE_TEXTS, 3, 1, "same reference as row 1");
        refused(files("", "x;a\n"), EdeFile.STATE_TEXTS, 1, 1, "not a whole number");
        refused(files("", ";a\n"), EdeFile.STATE_TEXTS, 1, 1, "required number is missing");
        Map<EdeFile, String> units = files("", "");
        units.put(EdeFile.UNITS, "62;a\n62;b\n");
        refused(units, EdeFile.UNITS, 2, 1, "same code as row 1");
        units.put(EdeFile.UNITS, "65536;a\n");
        refused(units, EdeFile.UNITS, 1, 1, "not a whole number in 0..65535");
        Map<EdeFile, String> types = files("", "");
        types.put(EdeFile.OBJECT_TYPES, "1024;a\n");
        refused(types, EdeFile.OBJECT_TYPES, 1, 1, "not a whole number in 0..1023");
        assertThatThrownBy(() -> read(types, UTF_8)).hasMessage(
                "not a whole number in 0..1023 at row 1, column 1 of the object-type file");
    }

    @Test
    void theLimitsApplyToEachFile() throws Exception {
        String texts = "1;" + "a".repeat(200) + "\n";
        Map<EdeFile, String> files = files("", texts);
        EdeLimits limits = new EdeLimits(texts.length(), 100, 1000, 1000, 300);
        assertThatThrownBy(() -> read(files, UTF_8.withLimits(limits)))
                .isInstanceOfSatisfying(EdeFormatException.class,
                        e -> assertThat(e.file()).isEqualTo(EdeFile.EDE));
        files.put(EdeFile.EDE, "VERSION_OF_LAYOUT;2.3\n");
        assertThat(read(files, UTF_8.withLimits(limits)).stateTexts()).hasSize(1);
        files.put(EdeFile.STATE_TEXTS, texts + "\n");
        assertThatThrownBy(() -> read(files, UTF_8.withLimits(limits)))
                .isInstanceOfSatisfying(EdeFormatException.class, e -> {
                    assertThat(e.file()).isEqualTo(EdeFile.STATE_TEXTS);
                    assertThat(e.getMessage()).isEqualTo("input longer than " + texts.length()
                            + " bytes of the state-text file");
                });
    }

    @Test
    void eachStreamIsClosed() throws Exception {
        List<EdeFile> closed = new ArrayList<>();
        Map<EdeFile, String> files = files("k;1;n;0;1\n", "");
        Ede.readSet(file -> new ByteArrayInputStream(files.get(file).getBytes(StandardCharsets.UTF_8)) {
            @Override
            public void close() {
                closed.add(file);
            }
        }, UTF_8);
        assertThat(closed).containsExactly(EdeFile.values());
        closed.clear();
        files.put(EdeFile.STATE_TEXTS, "x\n");
        assertThatThrownBy(() -> Ede.readSet(file -> new ByteArrayInputStream(
                files.get(file).getBytes(StandardCharsets.UTF_8)) {
            @Override
            public void close() {
                closed.add(file);
            }
        }, UTF_8)).isInstanceOf(EdeFormatException.class);
        assertThat(closed).containsExactly(EdeFile.EDE, EdeFile.STATE_TEXTS);
    }

    @Test
    @Requirement({"REQ-EDE-008", "REQ-EDE-010"})
    void ofListsTheCodesInUseAndResolvesStateTexts() {
        EdePoint door = point(ObjectType.BINARY_INPUT, 1, 1);
        EdePoint mode = point(ObjectType.MULTI_STATE_VALUE, 1, 2);
        EdePoint vendor = EdePoint.builder(1, ObjectIdentifier.of(ObjectType.of(130), 1)).unitCode(300).build();
        EdePoint air = EdePoint.builder(1, ObjectIdentifier.of(ObjectType.ANALOG_INPUT, 1)).unitCode(62).build();
        EdePoint odd = EdePoint.builder(1, ObjectIdentifier.of(ObjectType.ANALOG_INPUT, 2)).unitCode(255).build();
        EdeSet set = EdeSet.of(EdeTest.document(door, mode, vendor, air, odd),
                List.of(new EdeStateText(1, List.of("Closed")), new EdeStateText(2, List.of("A", "", "C", ""))));
        assertThat(set.units()).containsExactly(new EdeCodeText(62, "degrees-celsius"),
                new EdeCodeText(255, "unknown-255"), new EdeCodeText(300, "proprietary-300"));
        assertThat(set.objectTypes()).containsExactly(new EdeCodeText(0, "analog-input"),
                new EdeCodeText(3, "binary-input"), new EdeCodeText(19, "multi-state-value"),
                new EdeCodeText(130, "proprietary-130"));
        assertThat(set.stateTexts(door)).contains(List.of("Closed", ""));
        assertThat(set.stateTexts(mode)).contains(List.of("A", "", "C"));
        assertThat(set.stateTexts(point(ObjectType.BINARY_VALUE, 9, 7))).isEmpty();
        assertThat(set.warnings()).isEmpty();
    }

    @Test
    void theConstructorRefusesWhatNoSetCanHold() {
        EdeDocument binary = EdeTest.document(point(ObjectType.BINARY_OUTPUT, 1, 1));
        List<EdeCodeText> none = List.of();
        assertThatThrownBy(() -> new EdeSet(binary, List.of(), none, none, List.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new EdeSet(binary, List.of(new EdeStateText(1, List.of("a", "b", "c"))), none,
                none, List.of())).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new EdeSet(EdeTest.document(), List.of(new EdeStateText(1, List.of()),
                new EdeStateText(1, List.of())), none, none, List.of())).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new EdeSet(EdeTest.document(), List.of(), List.of(new EdeCodeText(65536, "")),
                none, List.of())).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new EdeSet(EdeTest.document(), List.of(), List.of(new EdeCodeText(1, ""),
                new EdeCodeText(1, "")), none, List.of())).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new EdeSet(EdeTest.document(), List.of(), none,
                List.of(new EdeCodeText(1024, "")), List.of())).isInstanceOf(IllegalArgumentException.class);
        EdeDocument mixed = EdeTest.document(point(ObjectType.BINARY_OUTPUT, 1, 1),
                point(ObjectType.MULTI_STATE_INPUT, 1, 1));
        assertThatThrownBy(() -> EdeSet.of(mixed, List.of(new EdeStateText(1, List.of("a", "b")))))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new EdeStateText(-1, List.of())).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new EdeCodeText(-1, "")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @Requirement("REQ-EDE-011")
    void fileNamesHaveAValidPrefix() {
        assertThat(EdeFile.EDE.fileName("Plant")).isEqualTo("Plant_EDE.csv");
        assertThat(EdeFile.STATE_TEXTS.fileName("Plant")).isEqualTo("Plant_StateTexts.csv");
        assertThat(EdeFile.UNITS.fileName("Plant")).isEqualTo("Plant_Units.csv");
        assertThat(EdeFile.OBJECT_TYPES.fileName("Plant")).isEqualTo("Plant_ObjTypes.csv");
        assertThat(EdeFile.EDE.fileName("a".repeat(128))).hasSize(136);
        for (String bad : List.of("", ".", "..", "a/b", "a\\b", "c:x", "a\u0000", "a\nb", "a*", "a?", "<a>", "a|b",
                "\"a\"", "a".repeat(129))) {
            assertThatThrownBy(() -> EdeFile.UNITS.fileName(bad)).isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void readSetAndWriteSetCheckThePrefixFirst(@TempDir Path dir) {
        assertThatThrownBy(() -> Ede.readSet(dir, "../x", UTF_8)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Ede.writeSet(EdeSet.of(EdeTest.document(), List.of()), dir, "..",
                EdeWriteOptions.DEFAULT)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @Requirement("REQ-EDE-012")
    void aNewPointGoesAtTheEndAndTheOthersKeepTheirRows() throws Exception {
        EdeDocument first = EdeTest.read(EdeTest.write(EdeTest.document(EdeTest.point("a", 1),
                EdeTest.point("b", 2))));
        List<EdePoint> more = new ArrayList<>(first.points());
        more.add(EdeTest.point("c", 3));
        String before = EdeTest.write(first);
        String after = EdeTest.write(new EdeDocument(first.header(), more));
        assertThat(after).startsWith(before);
        assertThat(EdeTest.read(after).points()).extracting(EdePoint::keyName).containsExactly("a", "b", "c");
    }

    @Test
    void oneFileOfASetCanBeWrittenAlone() throws Exception {
        EdeSet set = sampleA();
        StringBuilder out = new StringBuilder();
        Ede.write(set, EdeFile.OBJECT_TYPES, out, EdeWriteOptions.DEFAULT.withSeparator(','));
        assertThat(out.toString()).startsWith("# BACnet engineering data exchange (EDE) object types,\r\n"
                + "#code,object type\r\n0,Analog Input\r\n");
        StringBuilder ede = new StringBuilder();
        Ede.write(set, EdeFile.EDE, ede, EdeWriteOptions.DEFAULT);
        try (InputStream in = new ByteArrayInputStream(ede.toString().getBytes(StandardCharsets.UTF_8))) {
            assertThat(Ede.read(in, UTF_8)).isEqualTo(set.document());
        }
    }
}
