package com.monindo.protocol.bacnet.anomaly;

import com.monindo.protocol.bacnet.kb.Kb;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DynamicTest;

/**
 * The anomaly fixtures of a repository: reports from issues, kept as regression tests in {@value #DIR}. Each file is
 * named {@code <words>-<id>.json} and holds the report, the issue URL and the outcome that the standard requires
 * ({@code expected}).
 *
 * <p>Shared through the test-jar: bacnet-client and bacnet-server run {@link #tests()} over their own fixtures, and
 * load a fixture with {@link #load(String)} to test a behaviour beyond decoding.
 */
public final class AnomalyFixtures {

    /** The fixture directory, relative to the repository root. */
    public static final String DIR = "src/test/anomalies";

    private AnomalyFixtures() {
    }

    /** The fixture directory of this repository. */
    public static Path dir() {
        return Kb.basedir().resolve(DIR);
    }

    /** A fixture of this repository, by file name. */
    public static AnomalyReport load(String fileName) {
        try {
            return AnomalyReport.read(dir().resolve(fileName));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** One test for each fixture of this repository; none when the directory does not exist. */
    public static Stream<DynamicTest> tests() {
        return tests(dir());
    }

    static Stream<DynamicTest> tests(Path dir) {
        return files(dir).stream().map(f -> DynamicTest.dynamicTest(f.getFileName().toString(), () -> check(f)));
    }

    static List<Path> files(Path dir) {
        if (!Files.isDirectory(dir)) {
            return List.of();
        }
        try (Stream<Path> s = Files.list(dir)) {
            return s.filter(p -> p.getFileName().toString().endsWith(".json")).sorted().toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Replays the fixture and compares the outcome with {@code expected}. */
    static void check(Path file) throws IOException {
        AnomalyReport report = AnomalyReport.read(file);
        String name = file.getFileName().toString();
        Assertions.assertTrue(name.equals(report.id() + ".json") || name.endsWith("-" + report.id() + ".json"),
                name + ": the file name must end with the report id " + report.id());
        Assertions.assertTrue(report.issue().isPresent(), name + ": no \"issue\" URL");
        AnomalyReplay.Outcome outcome = AnomalyReplay.replay(report);
        if (outcome instanceof AnomalyReplay.Outcome.Crashed c) {
            throw new AssertionError(name + ": " + AnomalyReplay.describe(outcome), c.error());
        }
        AnomalyReport.Expected expected = report.expected().orElseThrow(() -> new AssertionError(name
                + ": no \"expected\" outcome yet. The library now gives: " + AnomalyReplay.describe(outcome)
                + ". Write the outcome that the standard requires."));
        Assertions.assertTrue(AnomalyReplay.matches(expected, outcome), () -> name + ": expected " + expected
                + ", but the library gives: " + AnomalyReplay.describe(outcome));
    }
}
