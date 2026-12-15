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

/** The EDE layout, the bounds of the reader and the treatment of texts by the writer. The samples are our own. */
@Requirement("SEC-IN-005")
class EdeTest {

    private static final String HEADER = """
            title
            PROJECT_NAME;Plant
            VERSION_OF_REFERENCEFILE;7
            TIMESTAMP_OF_LAST_CHANGE;2026-12-14
            AUTHOR_OF_LAST_CHANGE;me
            VERSION_OF_LAYOUT;4

            titles
            """;

    private static EdeDocument read(String text, EdeLimits limits) throws IOException, EdeFormatException {
        return Ede.read(new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8)), StandardCharsets.UTF_8,
                limits);
    }

    private static EdeDocument read(String text) throws IOException, EdeFormatException {
        return read(text, EdeLimits.DEFAULT);
    }

    private static String write(EdeDocument document) throws IOException {
        StringBuilder out = new StringBuilder();
        Ede.write(document, out);
        return out.toString();
    }

    private static void refused(String text, EdeLimits limits, int row, int column) {
        assertThatThrownBy(() -> read(text, limits)).isInstanceOfSatisfying(EdeFormatException.class, e -> {
            assertThat(e.row()).isEqualTo(row);
            assertThat(e.column()).isEqualTo(column);
        });
    }

    private static void refused(String dataRow, int column) {
        refused(HEADER + dataRow, EdeLimits.DEFAULT, 9, column);
    }

    private static EdePoint point(String name, int instance) {
        return new EdePoint(name, 1001, name, ObjectIdentifier.of(ObjectType.ANALOG_VALUE, instance),
                Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(),
                Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), OptionalInt.empty(),
                Optional.empty(), OptionalInt.empty());
    }

    private static EdeDocument document(int layout, EdePoint... points) {
        return new EdeDocument(new EdeHeader("P", "1", "today", "me", layout), List.of(points));
    }

    @Test
    void everyColumnIsReadAndWrittenInItsPlace() throws Exception {
        String row = "AHU1.T;1001;Supply temperature;2;7;In the duct;20.5;-40;60;Y;N;30;5;3;62;addr 4;9";
        EdeDocument document = read(HEADER + row + "\n");
        assertThat(document.header()).isEqualTo(new EdeHeader("Plant", "7", "2026-12-14", "me", 4));
        assertThat(document.points()).containsExactly(new EdePoint("AHU1.T", 1001, "Supply temperature",
                ObjectIdentifier.of(ObjectType.ANALOG_VALUE, 7), Optional.of("In the duct"), Optional.of(20.5),
                Optional.of(-40.0), Optional.of(60.0), Optional.of(true), Optional.of(false), Optional.of(30.0),
                Optional.of(5.0), Optional.of("3"), OptionalInt.of(62), Optional.of("addr 4"), OptionalInt.of(9)));
        String written = write(document);
        assertThat(written).isEqualTo("""
                BACnet engineering data exchange
                PROJECT_NAME;Plant
                VERSION_OF_REFERENCEFILE;7
                TIMESTAMP_OF_LAST_CHANGE;2026-12-14
                AUTHOR_OF_LAST_CHANGE;me
                VERSION_OF_LAYOUT;4
                ;
                keyname;device instance;object name;object type;object instance;description;present value default;\
                present value minimum;present value maximum;commandable;supports COV;high limit;low limit;\
                state text reference;unit code;vendor address;notification class
                """.replace("\n", "\r\n") + row + "\r\n");
        assertThat(read(written)).isEqualTo(document);
    }

    @Test
    void layoutsTwoAndThreeHaveNoNotificationClass() throws Exception {
        for (int layout : new int[] {2, 3}) {
            String text = HEADER.replace("LAYOUT;4", "LAYOUT;" + layout) + "k;1;n;0;1;;;;;;;;;;;;not a number\n";
            EdeDocument document = read(text);
            assertThat(document.header().layoutVersion()).isEqualTo(layout);
            assertThat(document.points().get(0).notificationClass()).isEmpty();
            assertThat(write(document)).endsWith("k;1;n;0;1;;;;;;;;;;;\r\n").doesNotContain("notification class");
            assertThat(read(write(document))).isEqualTo(document);
        }
        EdePoint withClass = new EdePoint("", 1, "", ObjectIdentifier.of(ObjectType.ANALOG_VALUE, 1),
                Optional.of(""), Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(),
                Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), OptionalInt.empty(),
                Optional.empty(), OptionalInt.of(1));
        assertThat(withClass.description()).isEmpty();
        assertThatThrownBy(() -> document(3, withClass)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void toleratedForms() throws Exception {
        String text = '﻿' + HEADER.replace("\n", "\r") + " ; \r\n\rk; 1 ;n;0;1;;2,5;.5;1e3;?;y";
        EdePoint p = read(text).points().get(0);
        assertThat(p.presentValueDefault()).contains(2.5);
        assertThat(p.minPresentValue()).contains(0.5);
        assertThat(p.maxPresentValue()).contains(1000.0);
        assertThat(p.commandable()).isEmpty();
        assertThat(p.supportsCov()).isEmpty();
        assertThat(read(HEADER.replace("\n", "\r\n")).points()).isEmpty();
    }

    @Test
    void theCharacterSetIsTheCallersAndIsStrict() throws Exception {
        Charset latin = StandardCharsets.ISO_8859_1;
        byte[] bytes = (HEADER + "k;1;Température;0;1\n").getBytes(latin);
        assertThat(Ede.read(new ByteArrayInputStream(bytes), latin, EdeLimits.DEFAULT).points().get(0).objectName())
                .isEqualTo("Température");
        assertThatThrownBy(() -> Ede.read(new ByteArrayInputStream(bytes), StandardCharsets.UTF_8,
                EdeLimits.DEFAULT)).isInstanceOf(EdeFormatException.class).hasMessageContaining("character set");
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
        refused("k;1;n;0;1;;;;;;;;;;65536", 15);
        refused("k;1;n;0;1;;;;;;;;;;;;4194304", 17);
        assertThatThrownBy(() -> read(HEADER + "k;1;n;0;secret")).hasMessage(
                "not a whole number in 0..4194302 at row 9, column 5");
        refused(HEADER + "k;1;n;0;1\nk;1;m;0;1\n", EdeLimits.DEFAULT, 10, 0);
        refused(HEADER.replace("LAYOUT;4", "LAYOUT;5"), EdeLimits.DEFAULT, 6, 2);
        refused("title\nPROJECT_NAME;x\n", EdeLimits.DEFAULT, 2, 0);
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
        assertThatThrownBy(() -> Ede.read(endless, StandardCharsets.UTF_8, new EdeLimits(100, 1000, 100, 100, 32)))
                .isInstanceOf(EdeFormatException.class).hasMessageContaining("longer than 100 bytes");
    }

    @Test
    void theNumberOfRowsIsBounded() throws Exception {
        String text = HEADER + "k;1;n;0;1\n";
        assertThat(read(text, new EdeLimits(1000, 9, 100, 100, 32)).points()).hasSize(1);
        refused(text + "\n", new EdeLimits(1000, 9, 100, 100, 32), 10, 0);
    }

    @Test
    void theLengthOfALineIsBounded() throws Exception {
        String row = "k;1;" + "n".repeat(70) + ";0;1";
        assertThat(read(HEADER + row, new EdeLimits(1000, 100, row.length(), 100, 32)).points()).hasSize(1);
        refused(HEADER + row, new EdeLimits(1000, 100, row.length() - 1, 100, 32), 9, 0);
    }

    @Test
    void theLengthOfAFieldIsBounded() throws Exception {
        String text = HEADER + "k;1;" + "n".repeat(40) + ";0;1";
        assertThat(read(text, new EdeLimits(1000, 100, 100, 40, 32)).points()).hasSize(1);
        refused(text, new EdeLimits(1000, 100, 100, 39, 32), 9, 3);
    }

    @Test
    void theNumberOfColumnsIsBounded() throws Exception {
        assertThat(read(HEADER + "k;1;n;0;1" + ";".repeat(27)).points()).hasSize(1);
        refused(HEADER + "k;1;n;0;1" + ";".repeat(28), EdeLimits.DEFAULT, 9, 0);
    }

    @Test
    void theLengthOfANumberIsBounded() throws Exception {
        assertThat(read(HEADER + "k;1;n;0;1;;" + "1".repeat(64)).points()).hasSize(1);
        refused("k;1;n;0;1;;" + "1".repeat(65), 7);
    }

    @Test
    void theDefaultBoundsAndTheirRange() {
        assertThat(EdeLimits.DEFAULT).isEqualTo(new EdeLimits(8 * 1024 * 1024, 50_000, 8192, 1024, 32));
        for (int[] v : new int[][] {{0, 1, 1, 1, 1}, {1, 0, 1, 1, 1}, {1, 1, 0, 1, 1}, {1, 1, 1, 0, 1},
                {1, 1, 1, 1, 0}}) {
            assertThatThrownBy(() -> new EdeLimits(v[0], v[1], v[2], v[3], v[4]))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void textsCannotAddFieldsRowsOrFormulas() throws Exception {
        for (String formula : new String[] {"=1+1", "+1", "-1", "@x", "\"=1\"", " =1", "＝1", "\t=1"}) {
            String written = write(document(3, point(formula, 1)));
            EdePoint back = read(written).points().get(0);
            assertThat(back.keyName()).startsWith("'").isEqualTo(back.objectName());
        }
        EdeDocument hostile = document(3, point("a;b\r\nc\u0000d e", 1));
        assertThat(read(write(hostile)).points().get(0).objectName()).isEqualTo("a,b  c d e");
        assertThat(write(hostile).lines()).hasSize(9);
        StringBuilder kept = new StringBuilder();
        Ede.write(document(3, point("=1;2", 1)), kept, Ede.Formulas.KEEP);
        assertThat(read(kept.toString()).points().get(0).objectName()).isEqualTo("=1,2");
        EdeDocument header = new EdeDocument(new EdeHeader("=P;x", "@r", "-t", "+a", 3), List.of());
        assertThat(read(write(header)).header()).isEqualTo(new EdeHeader("'=P,x", "'@r", "'-t", "'+a", 3));
    }

    @Test
    void theRecordsRefuseWhatNoFileCanHold() {
        assertThatThrownBy(() -> new EdeHeader("", "", "", "", 1)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> document(3, point("a", 1), point("b", 1)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> point("a", 4_194_303)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new EdePoint("", 1, "", ObjectIdentifier.of(ObjectType.ANALOG_VALUE, 1),
                Optional.empty(), Optional.of(Double.NaN), Optional.empty(), Optional.empty(), Optional.empty(),
                Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), OptionalInt.empty(),
                Optional.empty(), OptionalInt.empty())).isInstanceOf(IllegalArgumentException.class);
    }
}
