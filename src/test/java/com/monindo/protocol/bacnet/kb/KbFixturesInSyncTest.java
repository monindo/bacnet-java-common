package com.monindo.protocol.bacnet.kb;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * The test fixtures are exact copies of the KB: {@code src/test/fixtures/MANIFEST.private} records the sha256 of each
 * KB source and of its copy. A source that changed in the KB, a copy edited by hand, a fixture not in the manifest and
 * a lab capture not copied all fail. The fix is always: run {@code bacnet-home/scripts/sync-kb-fixtures.py}.
 */
class KbFixturesInSyncTest {

    private static final String FIX = "run bacnet-home/scripts/sync-kb-fixtures.py";

    @Test
    void fixturesAreExactCopiesOfTheKb() throws IOException {
        Path specs = Kb.dir().resolve("..").normalize();
        Path base = Kb.basedir();
        List<String> problems = new ArrayList<>();
        Set<String> listed = new TreeSet<>();
        Set<String> corpusSources = new TreeSet<>();
        for (String line : Files.readAllLines(base.resolve("src/test/fixtures/MANIFEST.private"), StandardCharsets.UTF_8)) {
            String[] f = line.split(" ");
            if (line.startsWith("#") || f.length != 4) {
                continue;
            }
            Path source = specs.resolve(f[2]);
            Path copy = base.resolve(f[3]);
            listed.add(f[3]);
            if (f[2].startsWith("lab/packet-corpus/")) {
                corpusSources.add(f[2]);
            }
            if (!Files.isRegularFile(source) || !sha256(source).equals(f[0])) {
                problems.add("changed or removed in the KB: " + f[2]);
            }
            if (!Files.isRegularFile(copy) || !sha256(copy).equals(f[1])) {
                problems.add("copy changed or removed: " + f[3]);
            }
        }
        for (Path root : List.of(base.resolve("src/test/resources/fixtures"), base.resolve("src/test/fixtures"))) {
            try (Stream<Path> s = Files.walk(root)) {
                s.filter(Files::isRegularFile).map(p -> base.relativize(p).toString().replace('\\', '/'))
                        .filter(p -> !p.endsWith("MANIFEST.private") && !listed.contains(p))
                        .forEach(p -> problems.add("fixture not in the manifest: " + p));
            }
        }
        Path corpus = specs.resolve("lab/packet-corpus");
        try (Stream<Path> s = Files.walk(corpus)) {
            // Directories named _* hold local lab output that git ignores; they are not part of the KB.
            s.filter(p -> p.getFileName().toString().endsWith(".pcap"))
                    .map(p -> "lab/packet-corpus/" + corpus.relativize(p).toString().replace('\\', '/'))
                    .filter(p -> !p.startsWith("lab/packet-corpus/_"))
                    .filter(p -> !corpusSources.contains(p))
                    .forEach(p -> problems.add("lab capture not copied: " + p));
        }
        assertThat(listed).as("manifest entries").isNotEmpty();
        assertThat(problems).as("test fixtures out of sync with the KB: " + FIX).isEmpty();
    }

    private static String sha256(Path file) throws IOException {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(file)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
