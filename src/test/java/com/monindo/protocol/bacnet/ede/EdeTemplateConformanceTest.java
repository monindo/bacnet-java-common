package com.monindo.protocol.bacnet.ede;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.Charset;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;

/**
 * Reads a whole EDE set that another tool wrote, and writes it back. Local only: the template package of layout 2.3,
 * like most files of vendor tools, has no licence that allows a copy in this repository, so the test reads the set
 * from the directory that {@code bacnet.ede.package} names, and the build never runs it.
 *
 * <pre>
 * mvn -B test -Dtest=EdeTemplateConformanceTest -Dbacnet.ede.package=$HOME/.cache/bacnet-ede/big_ede_2_3
 * </pre>
 *
 * <p>Other properties: {@code bacnet.ede.prefix} (default {@code EDEtemplate}) and {@code bacnet.ede.charset}
 * (default {@code windows-1252}). The test prints counts only, never text of the files.
 */
@EnabledIfSystemProperty(named = "bacnet.ede.package", matches = ".+")
class EdeTemplateConformanceTest {

    @Test
    void theSetReadsAndReadsBackAfterAWrite(@TempDir Path copy) throws Exception {
        Path dir = Path.of(System.getProperty("bacnet.ede.package"));
        String prefix = System.getProperty("bacnet.ede.prefix", "EDEtemplate");
        Charset charset = Charset.forName(System.getProperty("bacnet.ede.charset", "windows-1252"));
        EdeReadOptions options = EdeReadOptions.of(charset);

        EdeSet set = Ede.readSet(dir, prefix, options);
        EdeDocument document = set.document();
        System.out.printf("EDE conformance: layout %s, %d points, %d state-text rows, %d units, %d object types,"
                        + " %d warnings%n", document.header().layout().text(), document.points().size(),
                set.stateTexts().size(), set.units().size(), set.objectTypes().size(), set.warnings().size());
        set.warnings().forEach(w -> System.out.printf("  warning: %s, row %d, column %d: %s%n", w.file(), w.row(),
                w.column(), w.reason()));
        assertThat(document.points()).isNotEmpty();
        for (EdePoint point : document.points()) {
            if (point.stateTextReference().isPresent()) {
                assertThat(set.stateTexts(point)).as("state texts of a point").isPresent();
            }
        }

        Ede.writeSet(set, copy, "Copy", EdeWriteOptions.DEFAULT.withCharset(charset));
        EdeSet back = Ede.readSet(copy, "Copy", options);
        assertThat(back.document().points()).isEqualTo(document.points());
        assertThat(back.stateTexts()).isEqualTo(set.stateTexts());
        assertThat(back.units()).isEqualTo(set.units());
        assertThat(back.objectTypes()).isEqualTo(set.objectTypes());
        assertThat(back.document().header().layout()).isEqualTo(EdeLayout.V2_3);
    }
}
