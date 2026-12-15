package com.monindo.protocol.bacnet.docs;

import static org.assertj.core.api.Assertions.assertThat;

import com.monindo.protocol.bacnet.kb.Kb;
import com.monindo.protocol.bacnet.kb.MiniJson;
import com.monindo.protocol.bacnet.kb.Requirement;
import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Stream;

/**
 * Traceability of one repository: KB requirements and SEC-* requirements → status → tests. Reads the
 * {@code @Requirement} annotations of the repository's compiled tests, its {@code internal/bacnet/requirement-status.csv}
 * and the table of its {@code internal/security/SECURITY_REQUIREMENTS.md}, checks they agree, and compares the generated
 * {@code internal/bacnet/requirements-coverage.md} with the committed file ({@code -Dbacnet.regen=true} rewrites it).
 * Each repository (bacnet-common, bacnet-client, bacnet-server) lists the KB requirements of its own role; a
 * requirement can be listed by several of them. {@code RequirementsPartitionTest} (bacnet-common) checks that every
 * KB requirement is listed by at least one. Shared through the bacnet-common test-jar.
 */
public final class RequirementsCoverage {

    public static final String VERIFIED = "Implemented and verified";
    public static final Set<String> STATUSES = Set.of(VERIFIED, "Implemented but not verified", "Not implemented",
            "Not applicable", "Blocked by missing information");

    public record Row(String id, String title, String status, String note) {
    }

    private RequirementsCoverage() {
    }

    /** KB requirement id → title, from every file of {@code requirements/}. */
    public static Map<String, String> kbTitles() throws IOException {
        Map<String, String> kbTitles = new TreeMap<>();
        try (Stream<Path> s = Files.list(Kb.dir().resolve("requirements"))) {
            for (Path f : s.filter(p -> p.toString().endsWith(".json")).sorted().toList()) {
                for (Object o : MiniJson.array(MiniJson.object(MiniJson.parse(f)).get("requirements"))) {
                    Map<String, Object> r = MiniJson.object(o);
                    kbTitles.put((String) r.get("id"), (String) r.get("title"));
                }
            }
        }
        return kbTitles;
    }

    /** Checks this repository's traceability and its generated matrix (the body of each RequirementsCoverageTest). */
    public static void check() throws Exception {
        Map<String, String> kbTitles = kbTitles();
        List<Row> kbRows = readStatusCsv(Kb.basedir().resolve("internal/bacnet/requirement-status.csv"), kbTitles);
        List<Row> secRows = readSecTable(Kb.basedir().resolve("internal/security/SECURITY_REQUIREMENTS.md"));
        Map<String, Set<String>> tests = annotatedTests();

        List<String> problems = new ArrayList<>();
        Set<String> listed = new TreeSet<>();
        for (Row r : kbRows) {
            if (!listed.add(r.id())) {
                problems.add("listed twice: " + r.id());
            }
        }
        for (String id : listed) {
            if (!kbTitles.containsKey(id)) {
                problems.add("not a KB requirement: " + id);
            }
        }
        // A test may only cite what this repository lists: its own KB rows and its own SEC table.
        Set<String> known = new TreeSet<>(listed);
        for (Row r : secRows) {
            known.add(r.id());
        }
        for (Row r : concat(kbRows, secRows)) {
            if (!STATUSES.contains(r.status())) {
                problems.add(r.id() + ": unknown status '" + r.status() + "'");
            }
            boolean buildGate = r.note().startsWith("Build gate");
            if (r.status().equals(VERIFIED) && !tests.containsKey(r.id()) && !buildGate) {
                problems.add(r.id() + ": verified without a @Requirement test or build gate");
            }
            if (tests.containsKey(r.id()) && !r.status().equals(VERIFIED) && r.note().isBlank()) {
                problems.add(r.id() + ": has tests but is not verified, and no note explains why");
            }
        }
        for (String id : tests.keySet()) {
            if (!known.contains(id)) {
                problems.add("@Requirement names a requirement this repository does not list: " + id + " in "
                        + tests.get(id));
            }
        }
        assertThat(problems).isEmpty();

        String matrix = render(kbRows, secRows, tests);
        Path out = Kb.basedir().resolve("internal/bacnet/requirements-coverage.md");
        if (Boolean.getBoolean("bacnet.regen")) {
            Files.writeString(out, matrix, StandardCharsets.UTF_8);
        } else {
            assertThat(Files.exists(out) ? Files.readString(out, StandardCharsets.UTF_8) : "")
                    .as("internal/bacnet/requirements-coverage.md is stale: run "
                            + "mvn test -Dtest=RequirementsCoverageTest -Dbacnet.regen=true")
                    .isEqualTo(matrix);
        }
    }

    private static List<Row> concat(List<Row> a, List<Row> b) {
        List<Row> all = new ArrayList<>(a);
        all.addAll(b);
        return all;
    }

    public static List<Row> readStatusCsv(Path file, Map<String, String> titles) throws IOException {
        List<Row> rows = new ArrayList<>();
        for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
            if (line.isBlank() || line.startsWith("#") || line.startsWith("id;")) {
                continue;
            }
            String[] f = line.split(";", 3);
            rows.add(new Row(f[0], titles.getOrDefault(f[0], "?"), f[1], f.length > 2 ? f[2] : ""));
        }
        return rows;
    }

    static List<Row> readSecTable(Path file) throws IOException {
        List<Row> rows = new ArrayList<>();
        for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
            if (line.startsWith("| SEC-")) {
                String[] c = line.split("\\|");
                // | id | requirement | source | verification | status |
                rows.add(new Row(c[1].trim(), c[2].trim(), c[5].trim(), c[4].trim()));
            }
        }
        return rows;
    }

    /** Requirement id → test names ({@code Class#method}, or {@code Class} for a class-level annotation). */
    static Map<String, Set<String>> annotatedTests() throws IOException, ClassNotFoundException {
        Map<String, Set<String>> map = new TreeMap<>();
        Path root = Kb.basedir().resolve("target/test-classes");
        List<Path> classes;
        try (Stream<Path> s = Files.walk(root)) {
            classes = s.filter(p -> p.toString().endsWith(".class") && !p.getFileName().toString().contains("$"))
                    .sorted().toList();
        }
        for (Path p : classes) {
            String name = root.relativize(p).toString().replace('/', '.').replaceAll("\\.class$", "");
            Class<?> c = Class.forName(name, false, RequirementsCoverage.class.getClassLoader());
            Requirement onClass = c.getAnnotation(Requirement.class);
            if (onClass != null) {
                for (String id : onClass.value()) {
                    map.computeIfAbsent(id, k -> new TreeSet<>()).add(c.getSimpleName());
                }
            }
            for (Method m : c.getDeclaredMethods()) {
                Requirement r = m.getAnnotation(Requirement.class);
                if (r != null) {
                    for (String id : r.value()) {
                        map.computeIfAbsent(id, k -> new TreeSet<>()).add(c.getSimpleName() + "#" + m.getName());
                    }
                }
            }
        }
        return map;
    }

    static String render(List<Row> kbRows, List<Row> secRows, Map<String, Set<String>> tests) {
        StringBuilder sb = new StringBuilder();
        sb.append("# Requirements coverage\n\n");
        sb.append("GENERATED by `RequirementsCoverageTest` from `internal/bacnet/requirement-status.csv`, ")
                .append("`internal/security/SECURITY_REQUIREMENTS.md` and the `@Requirement` annotations of the tests. ")
                .append("Do not edit: run `mvn test -Dtest=RequirementsCoverageTest -Dbacnet.regen=true`.\n\n");
        sb.append("Knowledge base: kb_version ").append(Kb.kbVersion()).append(". A requirement is reported ")
                .append("**Implemented and verified** only when a named test covers it (or, for build ")
                .append("requirements, a build gate) and that test passes in `mvn -B verify`; ")
                .append("this file is checked in the same build.\n\n");
        Map<String, Integer> counts = new TreeMap<>();
        for (Row r : kbRows) {
            counts.merge(r.status(), 1, Integer::sum);
        }
        sb.append("This repository lists the KB requirements of its own role (a requirement shared by several roles is ")
                .append("listed, and verified, in each repository concerned).\n\n");
        sb.append("## Summary\n\n| Status | KB requirements |\n|---|---|\n");
        counts.forEach((k, v) -> sb.append("| ").append(k).append(" | ").append(v).append(" |\n"));
        sb.append("| Total | ").append(kbRows.size()).append(" |\n\n");
        sb.append("## Security requirements (SEC-*)\n\n| ID | Status | Tests |\n|---|---|---|\n");
        for (Row r : secRows) {
            sb.append("| ").append(r.id()).append(" | ").append(r.status()).append(" | ")
                    .append(testList(tests, r.id(), r.note())).append(" |\n");
        }
        sb.append("\n## Knowledge-base requirements (REQ-*)\n\n| ID | Title | Status | Note | Tests |\n")
                .append("|---|---|---|---|---|\n");
        for (Row r : kbRows) {
            sb.append("| ").append(r.id()).append(" | ").append(r.title()).append(" | ").append(r.status())
                    .append(" | ").append(r.note()).append(" | ").append(testList(tests, r.id(), "")).append(" |\n");
        }
        return sb.toString();
    }

    private static String testList(Map<String, Set<String>> tests, String id, String note) {
        Set<String> t = tests.get(id);
        if (t == null) {
            return note.startsWith("Build gate") ? note : "";
        }
        return "`" + String.join("`, `", t) + "`";
    }
}
