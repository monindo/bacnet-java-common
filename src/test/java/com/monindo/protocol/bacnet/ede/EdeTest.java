package com.monindo.protocol.bacnet.ede;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.ObjectType;
import com.monindo.protocol.bacnet.kb.Requirement;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import org.junit.jupiter.api.Test;

/** One EDE file: its layout, the bounds of the reader and the treatment of texts by the writer. The samples are our own. */
@Requirement("SEC-IN-005")
class EdeTest {

    static final String HEADER = """
            # Test plant, written for this test
            PROJECT_NAME;Plant
            VERSION_OF_REFERENCEFILE;7
            TIMESTAMP_OF_LAST_CHANGE;2026-12-14
            AUTHOR_OF_LAST_CHANGE;me
            VERSION_OF_LAYOUT;2.3
            #mandatory;mandatory
            #keyname;device obj.-instance
            """;
    /** The row of the first data line after {@link #HEADER}. */
    private static final int FIRST_ROW = 9;

    static EdeDocument read(String text, EdeReadOptions options) throws IOException, EdeFormatException {
        return Ede.read(new ByteArrayInputStream(text.getBytes(options.charset())), options);
    }

    static EdeDocument read(String text, EdeLimits limits) throws IOException, EdeFormatException {
        return read(text, EdeReadOptions.of(StandardCharsets.UTF_8).withLimits(limits));
    }

    static EdeDocument read(String text) throws IOException, EdeFormatException {
        return read(text, EdeLimits.DEFAULT);
    }

    static String write(EdeDocument document) throws IOException {
        StringBuilder out = new StringBuilder();
        Ede.write(document, out);
        return out.toString();
    }

    private static void refused(String text, EdeLimits limits, int row, int column) {
        assertThatThrownBy(() -> read(text, limits)).isInstanceOfSatisfying(EdeFormatException.class, e -> {
            assertThat(e.row()).isEqualTo(row);
            assertThat(e.column()).isEqualTo(column);
            assertThat(e.file()).isEqualTo(EdeFile.EDE);
        });
    }

    private static void refused(String dataRow, int column) {
        refused(HEADER + dataRow, EdeLimits.DEFAULT, FIRST_ROW, column);
    }

    static EdePoint point(String name, int instance) {
        return EdePoint.builder(1001, ObjectIdentifier.of(ObjectType.ANALOG_VALUE, instance)).keyName(name)
                .objectName(name).build();
    }

    static EdeDocument document(EdePoint... points) {
        return new EdeDocument(new EdeHeader("P", "1", "today", "me"), List.of(points));
    }

    @Test
    @Requirement("REQ-EDE-001")
    void everyColumnIsReadAndWrittenInItsPlace() throws Exception {
        String row = "AHU1.T;1001;Supply temperature;2;7;In the duct;20.5;-40;60;Y;N;30;5;3;62;addr 4;9";
        EdeDocument document = read(HEADER + row + "\n");
        assertThat(document.header()).isEqualTo(new EdeHeader("Plant", "7", "2026-12-14", "me", EdeLayout.V2_3));
        assertThat(document.warnings()).isEmpty();
        assertThat(document.points()).containsExactly(new EdePoint("AHU1.T", 1001, "Supply temperature",
                ObjectIdentifier.of(ObjectType.ANALOG_VALUE, 7), Optional.of("In the duct"), Optional.of(20.5),
                Optional.of(-40.0), Optional.of(60.0), Optional.of(true), Optional.of(false), Optional.of(30.0),
                Optional.of(5.0), OptionalInt.of(3), OptionalInt.of(62), Optional.of("addr 4"), OptionalInt.of(9)));
        String written = write(document);
        assertThat(written).isEqualTo("""
                # BACnet engineering data exchange (EDE) layout 2.3;;;;;;;;;;;;;;;;
                PROJECT_NAME;Plant;;;;;;;;;;;;;;;
                VERSION_OF_REFERENCEFILE;7;;;;;;;;;;;;;;;
                TIMESTAMP_OF_LAST_CHANGE;2026-12-14;;;;;;;;;;;;;;;
                AUTHOR_OF_LAST_CHANGE;me;;;;;;;;;;;;;;;
                VERSION_OF_LAYOUT;2.3;;;;;;;;;;;;;;;
                #mandatory;mandatory;mandatory;mandatory;mandatory;optional;optional;optional;optional;optional;\
                optional;optional;optional;optional;optional;optional;optional
                #keyname;device obj.-instance;object-name;object-type;object-instance;description;\
                present-value-default;min-present-value;max-present-value;settable;supports COV;hi-limit;low-limit;\
                state-text-reference;unit-code;vendor-specific-address;notification-class
                """.replace("\n", "\r\n") + row + "\r\n");
        assertThat(read(written)).isEqualTo(document);
    }

    @Test
    @Requirement("REQ-EDE-002")
    void layoutsBeforeTwoThreeHaveSixteenColumns() throws Exception {
        for (EdeLayout layout : List.of(EdeLayout.V2_0, EdeLayout.V2_1, EdeLayout.V2_2)) {
            String text = HEADER.replace("LAYOUT;2.3", "LAYOUT;" + layout.text())
                    + "k;1;n;0;1;;;;;;;;;;;;not a number\n";
            EdeDocument document = read(text);
            assertThat(document.header().layout()).isEqualTo(layout);
            assertThat(layout.columns()).isEqualTo(16);
            assertThat(layout.hasNotificationClass()).isFalse();
            assertThat(document.points().get(0).notificationClass()).isEmpty();
            // The writer writes 2.3 whatever was read.
            EdeDocument back = read(write(document));
            assertThat(back.header().layout()).isEqualTo(EdeLayout.V2_3);
            assertThat(back.points()).isEqualTo(document.points());
        }
        assertThat(EdeLayout.V2_3.columns()).isEqualTo(17);
        assertThat(EdeLayout.of(" 2,3 ")).contains(EdeLayout.V2_3);
        assertThat(read(HEADER.replace("LAYOUT;2.3", "LAYOUT; 2,3 ")).header().layout()).isEqualTo(EdeLayout.V2_3);
    }

    @Test
    @Requirement("REQ-EDE-002")
    void everyOtherLayoutIsRefusedAtItsRow() {
        for (String version : List.of("4", "2", "3", "2.4", "2.30", "1.0", "", "2.3.0")) {
            refused(HEADER.replace("LAYOUT;2.3", "LAYOUT;" + version), EdeLimits.DEFAULT, 6, 2);
            assertThat(EdeLayout.of(version)).isEmpty();
        }
        refused("PROJECT_NAME;x\nk;1;n;0;1\n", EdeLimits.DEFAULT, 2, 0);
        refused("PROJECT_NAME;x\n", EdeLimits.DEFAULT, 0, 0);
        refused(HEADER + "VERSION_OF_LAYOUT;2.3\n", EdeLimits.DEFAULT, FIRST_ROW, 1);
    }

    @Test
    void aFileOfVersionZeroOneReadsAfterTheConversionOfThePublicGuide() throws Exception {
        String old = String.join("\r\n", "BACnet engineering data exchange", "PROJECT_NAME;Plant",
                "VERSION_OF_REFERENCEFILE;7", "TIMESTAMP_OF_LAST_CHANGE;2026-12-14", "AUTHOR_OF_LAST_CHANGE;me",
                "VERSION_OF_LAYOUT;4", ";", "keyname;device instance;object name;object type;object instance",
                "AHU1.T;1001;Supply temperature;2;7;;;;;Y;N;;;;62;;9", "");
        refused(old, EdeLimits.DEFAULT, 1, 0);
        String titled = "#" + old;
        refused(titled, EdeLimits.DEFAULT, 6, 2);
        String layout = titled.replace("VERSION_OF_LAYOUT;4", "VERSION_OF_LAYOUT;2.3");
        assertThat(read(layout).warnings()).containsExactly(
                new EdeWarning(EdeFile.EDE, 8, 1, "row of column titles without '#'"));
        EdeDocument converted = read(layout.replace("\r\nkeyname;", "\r\n#keyname;"));
        assertThat(converted.warnings()).isEmpty();
        assertThat(converted.points().get(0).notificationClass()).hasValue(9);
    }

    @Test
    @Requirement("REQ-EDE-003")
    void commentAndEmptyLinesAreSkippedAnywhere() throws Exception {
        String text = """
                # title
                PROJECT_NAME;Plant
                #Limited_Resources;the reader skips this
                VERSION_OF_REFERENCEFILE;7
                  # an indented comment
                ;;;;
                TIMESTAMP_OF_LAST_CHANGE;2026-12-14
                AUTHOR_OF_LAST_CHANGE;me
                VERSION_OF_LAYOUT;2.3
                k;1;n;0;1
                # a comment between points
                 ; ;\t;
                k2;1;n;0;2
                ;;;;;;;;;;;;;;;;
                """;
        EdeDocument document = read(text);
        assertThat(document.points()).extracting(EdePoint::keyName).containsExactly("k", "k2");
        assertThat(document.warnings()).isEmpty();
        assertThat(document.header().referenceVersion()).isEqualTo("7");
    }

    @Test
    @Requirement("REQ-EDE-004")
    void headerLabelsAreFoundByNameWithoutRegardToCaseOrUnderscores() throws Exception {
        String text = """
                version of layout;2.3
                Author_Of_Last_Change;me
                project_name;Plant
                TIMESTAMPOFLASTCHANGE;now
                Version Of ReferenceFile;7
                k;1;n;0;1
                """;
        assertThat(read(text).header()).isEqualTo(new EdeHeader("Plant", "7", "now", "me", EdeLayout.V2_3));
    }

    @Test
    @Requirement("REQ-EDE-004")
    void aMissingLabelOrATitleRowWithoutHashIsAWarning() throws Exception {
        String text = """
                VERSION_OF_LAYOUT;2.3
                keyname;device obj.-instance;object-name
                k;1;n;0;1
                """;
        EdeDocument document = read(text);
        assertThat(document.points()).hasSize(1);
        assertThat(document.header()).isEqualTo(new EdeHeader("", "", "", "", EdeLayout.V2_3));
        assertThat(document.warnings()).containsExactly(
                new EdeWarning(EdeFile.EDE, 2, 1, "row of column titles without '#'"),
                new EdeWarning(EdeFile.EDE, 0, 0, "no PROJECT_NAME row in the header"),
                new EdeWarning(EdeFile.EDE, 0, 0, "no VERSION_OF_REFERENCEFILE row in the header"),
                new EdeWarning(EdeFile.EDE, 0, 0, "no TIMESTAMP_OF_LAST_CHANGE row in the header"),
                new EdeWarning(EdeFile.EDE, 0, 0, "no AUTHOR_OF_LAST_CHANGE row in the header"));
        assertThat(document.warnings().get(0)).hasToString("row of column titles without '#' at row 2, column 1");
        assertThatThrownBy(() -> read(text, EdeReadOptions.of(StandardCharsets.UTF_8).withStrict(true)))
                .isInstanceOf(EdeFormatException.class).hasMessage("row of column titles without '#' at row 2, column 1");
        // After the first data row, a header label is a keyname like any other.
        assertThat(read(HEADER + "k;1;n;0;1\nPROJECT_NAME;1;n;0;2\n").points()).hasSize(2);
    }

    @Test
    @Requirement("REQ-EDE-005")
    void theSeparatorAndTheCharacterSetAreTheCallers() throws Exception {
        Charset windows = Charset.forName("windows-1252");
        String text = HEADER.replace(';', '\t') + "k\t1\tTempérature €\t0\t1\t\t2,5\n";
        EdeReadOptions options = EdeReadOptions.of(windows).withSeparator('\t');
        EdePoint p = read(text, options).points().get(0);
        assertThat(p.objectName()).isEqualTo("Température €");
        assertThat(p.presentValueDefault()).contains(2.5);
        byte[] bytes = text.getBytes(windows);
        assertThatThrownBy(() -> Ede.read(new ByteArrayInputStream(bytes),
                EdeReadOptions.of(StandardCharsets.UTF_8).withSeparator('\t')))
                .isInstanceOf(EdeFormatException.class).hasMessageContaining("character set");
        for (char c : new char[] {'.', ' ', '"', 'a'}) {
            assertThatThrownBy(() -> EdeReadOptions.of(StandardCharsets.UTF_8).withSeparator(c))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> EdeWriteOptions.DEFAULT.withSeparator(c))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    @Requirement("REQ-EDE-005")
    void aDecimalCommaWorksWithTheSemicolon() throws Exception {
        EdeDocument document = read(HEADER + "k; 1 ;n;0;1;;2,5;.5;1e3;;;-1,25E2\r\n");
        EdePoint p = document.points().get(0);
        assertThat(p.presentValueDefault()).contains(2.5);
        assertThat(p.minPresentValue()).contains(0.5);
        assertThat(p.maxPresentValue()).contains(1000.0);
        assertThat(p.highLimit()).contains(-125.0);
        assertThat(document.warnings()).isEmpty();
        refused("k;1;n;0;1;;1,000.5", 7);
    }

    @Test
    void otherWritingSeparatorsReadBack() throws Exception {
        for (char separator : new char[] {',', '\t', '|'}) {
            EdeDocument document = document(EdePoint.builder(1, ObjectIdentifier.of(ObjectType.ANALOG_INPUT, 1))
                    .keyName("a;b,c\td|e").objectName("x").presentValueDefault(-2.5).build());
            StringBuilder out = new StringBuilder();
            Ede.write(document, out, EdeWriteOptions.DEFAULT.withSeparator(separator));
            EdeDocument back = read(out.toString(), EdeReadOptions.of(StandardCharsets.UTF_8)
                    .withSeparator(separator));
            String expected = "a;b,c d|e".replace(separator, EdeWriter.substitute(separator));
            assertThat(back.points().get(0).keyName()).isEqualTo(expected);
            assertThat(back.points().get(0).presentValueDefault()).contains(-2.5);
        }
    }

    @Test
    @Requirement("REQ-EDE-006")
    void anEmptyFlagMeansYesAndAnyOtherTextIsAWarning() throws Exception {
        EdeDocument document = read(HEADER + "k;1;n;0;1;;;;;;\nk2;1;n;0;2;;;;; Y ; N \nk3;1;n;0;3;;;;;y;?\n");
        List<EdePoint> points = document.points();
        assertThat(points.get(0).settable()).isEmpty();
        assertThat(points.get(0).isSettable()).isTrue();
        assertThat(points.get(0).isCovSupported()).isTrue();
        assertThat(points.get(1).settable()).contains(true);
        assertThat(points.get(1).supportsCov()).contains(false);
        assertThat(points.get(1).isCovSupported()).isFalse();
        assertThat(points.get(2).settable()).isEmpty();
        assertThat(points.get(2).supportsCov()).isEmpty();
        assertThat(document.warnings()).containsExactly(
                new EdeWarning(EdeFile.EDE, 11, 10, "flag is not Y or N: read as empty"),
                new EdeWarning(EdeFile.EDE, 11, 11, "flag is not Y or N: read as empty"));
    }

    @Test
    @Requirement("REQ-EDE-007")
    void theVendorAddressStaysText() throws Exception {
        EdePoint p = read(HEADER + "k;1;n;0;1;;;;;;;;;;; 0x00FF:3 ;\n").points().get(0);
        assertThat(p.vendorAddress()).contains(" 0x00FF:3 ");
    }

    @Test
    @Requirement("REQ-EDE-009")
    void aDuplicateObjectIsRefusedAndADuplicateKeynameReported() throws Exception {
        refused(HEADER + "k;1;n;0;1\nk2;1;m;0;1\n", EdeLimits.DEFAULT, FIRST_ROW + 1, 0);
        String twice = HEADER + "k;1;n;0;1\nk;1;n;0;2\n;1;n;0;3\nx;1;;0;4\n";
        EdeDocument document = read(twice);
        assertThat(document.points()).hasSize(4);
        assertThat(document.warnings()).containsExactly(
                new EdeWarning(EdeFile.EDE, FIRST_ROW + 1, 1, "keyname already used at row " + FIRST_ROW),
                new EdeWarning(EdeFile.EDE, FIRST_ROW + 2, 1, "keyname is empty"),
                new EdeWarning(EdeFile.EDE, FIRST_ROW + 3, 3, "object-name is empty"));
        assertThatThrownBy(() -> read(twice, EdeReadOptions.of(StandardCharsets.UTF_8).withStrict(true)))
                .isInstanceOfSatisfying(EdeFormatException.class, e -> {
                    assertThat(e.row()).isEqualTo(FIRST_ROW + 1);
                    assertThat(e.column()).isEqualTo(1);
                });
        // The same object in two devices is two points.
        assertThat(read(HEADER + "k;1;n;0;1\nk2;2;n;0;1\n").points()).hasSize(2);
    }

    @Test
    void extraColumnsAreIgnored() throws Exception {
        EdePoint p = read(HEADER + "k;1;n;0;1;;;;;;;;;;;;9;extra;more\n").points().get(0);
        assertThat(p.notificationClass()).hasValue(9);
    }

    @Test
    void badRowsFailTheWholeReadWithoutEchoingTheText() {
        refused("k;;n;0;1", 2);
        refused("k;1;n;;1", 4);
        refused("k;1;n;0", 5);
        refused("k;4194303;n;0;1", 2);
        refused("k;1;n;1024;1", 4);
        refused("k;1;n;0;4194303", 5);
        refused("k;1;n;0;-1", 5);
        refused("k;1;n;0;99999999999", 5);
        refused("k;1;n;0;1;;NaN", 7);
        refused("k;1;n;0;1;;;1e999", 8);
        refused("k;1;n;0;1;;;;0x1p3", 9);
        refused("k;1;n;0;1;;Infinity", 7);
        refused("k;1;n;0;1;;1d", 7);
        refused("k;1;n;0;1;;\u0661", 7);
        refused("k;1;n;0;1;;.", 7);
        refused("k;1;n;0;1;;;;;;;1.2.3", 12);
        refused("k;1;n;0;1;;;;;;;;;-1", 14);
        refused("k;1;n;0;1;;;;;;;;;2147483648", 14);
        refused("k;1;n;0;1;;;;;;;;;;65536", 15);
        refused("k;1;n;0;1;;;;;;;;;;;;4194304", 17);
        assertThatThrownBy(() -> read(HEADER + "k;1;n;0;secret")).hasMessage(
                "not a whole number in 0..4194302 at row 9, column 5");
        refused("\u0000k;1;n;0;x", 5);
    }

    @Test
    void theNumberOfBytesIsBounded() throws Exception {
        String text = HEADER + "k;1;n;0;1\n";
        assertThat(read(text, new EdeLimits(text.length(), 100, 100, 100, 32)).points()).hasSize(1);
        refused(text, new EdeLimits(text.length() - 1, 100, 100, 100, 32), 0, 0);
    }

    @Test
    void anEndlessInputStopsAtTheByteBound() {
        InputStream endless = new InputStream() {
            @Override
            public int read() {
                return '\n';
            }
        };
        assertThatThrownBy(() -> Ede.read(endless, EdeReadOptions.of(StandardCharsets.UTF_8)
                .withLimits(new EdeLimits(100, 1000, 100, 100, 32))))
                .isInstanceOf(EdeFormatException.class).hasMessageContaining("longer than 100 bytes");
    }

    @Test
    void theNumberOfRowsIsBounded() throws Exception {
        String text = HEADER + "k;1;n;0;1\n";
        assertThat(read(text, new EdeLimits(1000, FIRST_ROW, 100, 100, 32)).points()).hasSize(1);
        refused(text + "\n", new EdeLimits(1000, FIRST_ROW, 100, 100, 32), FIRST_ROW + 1, 0);
        refused(text + "# only a comment\n", new EdeLimits(1000, FIRST_ROW, 100, 100, 32), FIRST_ROW + 1, 0);
    }

    @Test
    void theLengthOfALineIsBounded() throws Exception {
        String row = "k;1;" + "n".repeat(70) + ";0;1";
        assertThat(read(HEADER + row, new EdeLimits(1000, 100, row.length(), 100, 32)).points()).hasSize(1);
        refused(HEADER + row, new EdeLimits(1000, 100, row.length() - 1, 100, 32), FIRST_ROW, 0);
    }

    @Test
    void theLengthOfAFieldIsBounded() throws Exception {
        String text = HEADER + "k;1;" + "n".repeat(40) + ";0;1";
        assertThat(read(text, new EdeLimits(1000, 100, 100, 40, 32)).points()).hasSize(1);
        refused(text, new EdeLimits(1000, 100, 100, 39, 32), FIRST_ROW, 3);
    }

    @Test
    void theNumberOfColumnsIsBounded() throws Exception {
        assertThat(read(HEADER + "k;1;n;0;1" + ";".repeat(251)).points()).hasSize(1);
        refused(HEADER + "k;1;n;0;1" + ";".repeat(252), EdeLimits.DEFAULT, FIRST_ROW, 0);
    }

    @Test
    void theLengthOfANumberIsBounded() throws Exception {
        assertThat(read(HEADER + "k;1;n;0;1;;" + "1".repeat(64)).points()).hasSize(1);
        refused("k;1;n;0;1;;" + "1".repeat(65), 7);
    }

    @Test
    void theDefaultBoundsAndTheirRange() {
        assertThat(EdeLimits.DEFAULT).isEqualTo(new EdeLimits(8 * 1024 * 1024, 50_000, 8192, 1024, 256));
        for (int[] v : new int[][] {{0, 1, 1, 1, 1}, {1, 0, 1, 1, 1}, {1, 1, 0, 1, 1}, {1, 1, 1, 0, 1},
                {1, 1, 1, 1, 0}}) {
            assertThatThrownBy(() -> new EdeLimits(v[0], v[1], v[2], v[3], v[4]))
                    .isInstanceOf(IllegalArgumentException.class);
        }
        EdeReadOptions options = EdeReadOptions.of(StandardCharsets.ISO_8859_1);
        assertThat(options).isEqualTo(new EdeReadOptions(StandardCharsets.ISO_8859_1, ';', false,
                EdeLimits.DEFAULT));
        assertThat(EdeWriteOptions.DEFAULT).isEqualTo(new EdeWriteOptions(';', Ede.Formulas.NEUTRALISE,
                StandardCharsets.UTF_8));
    }

    @Test
    void textsCannotAddFieldsRowsOrFormulas() throws Exception {
        for (String formula : new String[] {"=1+1", "+1", "-1", "@x", "\"=1\"", " =1", "＝1", "\t=1"}) {
            String written = write(document(point(formula, 1)));
            EdePoint back = read(written).points().get(0);
            assertThat(back.keyName()).startsWith("'").isEqualTo(back.objectName());
        }
        EdeDocument hostile = document(point("a;b\r\nc\u0000d\u2028e", 1));
        assertThat(read(write(hostile)).points().get(0).objectName()).isEqualTo("a,b  c d e");
        assertThat(write(hostile).lines()).hasSize(9);
        StringBuilder kept = new StringBuilder();
        Ede.write(document(point("=1;2", 1)), kept, EdeWriteOptions.DEFAULT.withFormulas(Ede.Formulas.KEEP));
        assertThat(read(kept.toString()).points().get(0).objectName()).isEqualTo("=1,2");
        EdeDocument header = new EdeDocument(new EdeHeader("=P;x", "@r", "-t", "+a"), List.of());
        assertThat(read(write(header)).header()).isEqualTo(new EdeHeader("'=P,x", "'@r", "'-t", "'+a"));
    }

    @Test
    @Requirement("REQ-EDE-003")
    void aKeynameThatTheReaderWouldMisreadGetsAnApostrophe() throws Exception {
        for (Ede.Formulas formulas : Ede.Formulas.values()) {
            for (String name : List.of("#1", " #x", "keyname", "Version_Of_Layout", "PROJECT NAME")) {
                StringBuilder out = new StringBuilder();
                Ede.write(document(point(name, 1), point("next", 2)), out,
                        EdeWriteOptions.DEFAULT.withFormulas(formulas));
                EdeDocument back = read(out.toString());
                assertThat(back.points()).extracting(EdePoint::keyName).containsExactly("'" + name, "next");
                assertThat(back.points().get(0).objectName()).isEqualTo(name);
                assertThat(back.warnings()).isEmpty();
            }
        }
    }

    @Test
    void theRecordsRefuseWhatNoFileCanHold() {
        assertThatThrownBy(() -> document(point("a", 1), point("b", 1)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> point("a", 4_194_303)).isInstanceOf(IllegalArgumentException.class);
        EdePoint.Builder b = EdePoint.builder(1, ObjectIdentifier.of(ObjectType.ANALOG_VALUE, 1));
        assertThatThrownBy(() -> b.presentValueDefault(Double.NaN).build())
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> EdePoint.builder(1, ObjectIdentifier.of(ObjectType.ANALOG_VALUE, 1))
                .stateTextReference(-1).build()).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> EdePoint.builder(1, ObjectIdentifier.of(ObjectType.ANALOG_VALUE, 1))
                .unitCode(65536).build()).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> EdePoint.builder(1, ObjectIdentifier.of(ObjectType.ANALOG_VALUE, 1))
                .notificationClass(4_194_304).build()).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> EdePoint.builder(-1, ObjectIdentifier.of(ObjectType.ANALOG_VALUE, 1)).build())
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new EdeWarning(EdeFile.EDE, -1, 0, "x"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void theBuilderSetsEveryComponentAndCopiesAPoint() {
        EdePoint full = EdePoint.builder(1001, ObjectIdentifier.of(ObjectType.ANALOG_OUTPUT, 2)).keyName("k")
                .objectName("n").description("d").presentValueDefault(1).minPresentValue(2).maxPresentValue(3)
                .settable(true).supportsCov(false).highLimit(4).lowLimit(5).stateTextReference(6).unitCode(7)
                .vendorAddress("v").notificationClass(8).build();
        assertThat(full).isEqualTo(new EdePoint("k", 1001, "n", ObjectIdentifier.of(ObjectType.ANALOG_OUTPUT, 2),
                Optional.of("d"), Optional.of(1.0), Optional.of(2.0), Optional.of(3.0), Optional.of(true),
                Optional.of(false), Optional.of(4.0), Optional.of(5.0), OptionalInt.of(6), OptionalInt.of(7),
                Optional.of("v"), OptionalInt.of(8)));
        assertThat(full.toBuilder().build()).isEqualTo(full);
        assertThat(full.toBuilder().description("").vendorAddress("").build().description()).isEmpty();
    }
}
