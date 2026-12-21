package com.monindo.protocol.bacnet.docs;

import static org.assertj.core.api.Assertions.assertThat;

import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.kb.Kb;
import java.io.IOException;
import java.lang.module.ModuleDescriptor;
import java.lang.module.ModuleFinder;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Documentation consistency checks (hardened prompt §28), shared by the three repositories through the bacnet-common
 * test-jar: every mandatory document exists and is not trivial, docs/README.md or internal/README.md indexes it,
 * relative links in AGENTS.md, the docs and the internal documents resolve inside the repository, AGENTS.md commands
 * match the build, SEC statuses agree across documents, no document claims compliance or certification, and the public
 * documents (README.md and docs/) neither mention the knowledge base nor point into internal/, which is left out of
 * public releases. Each repository's DocsConsistencyTest calls them with its own document list.
 *
 * <p>In a public source release ({@link Kb#publicExport()}) the checks run on what the release contains: the
 * internal documents and AGENTS.md are absent, and the checks that need them are skipped.
 */
public final class DocChecks {

    private DocChecks() {
    }

    private static final Pattern LINK = Pattern.compile("\\]\\(([^)#\\s]+)(#[^)]*)?\\)");
    private static final Pattern CODE_PATH = Pattern.compile("`((?:src|config|docs|internal)/[A-Za-z0-9_./-]+)`");
    private static final Pattern CLAIM = Pattern.compile(
            "(?i)\\b(is|are|achieves?|meets?)\\s+(fully\\s+)?(IEC\\s*62443[- ]?[0-9-]*\\s+)?(compliant|certified)\\b"
                    + "|\\bSL-?4\\s+(compliant|certified)\\b");
    /** Mentions of the knowledge base, which is not public: its name, repository, versions, tiers and identifiers. */
    private static final Pattern KB_MENTION = Pattern.compile(
            "(?i)knowledge[ -]base|bacnet-specs|\\bkb[-_ ]?v?[0-9]|\\bKB\\b|\\bTier\\s*[0-9]|\\bREQ-[A-Z0-9]+-[0-9]+|\\blab/");
    /** A path under internal/, of this repository or of a sibling, or the AGENTS.md file: neither is public. */
    private static final Pattern INTERNAL_REF = Pattern.compile(
            "(?:^|[\\s(`\\[])(?:\\.\\./)*(?:bacnet-java-[a-z]+/)?(?:internal/|AGENTS\\.md)");

    /** The documents exist, are not trivial and are indexed by docs/README.md or internal/README.md. */
    public static void mandatoryDocumentsExistAndAreIndexed(List<String> mandatory) throws IOException {
        Path base = Kb.basedir();
        boolean publicExport = Kb.publicExport();
        String index = Files.readString(base.resolve("docs/README.md"), StandardCharsets.UTF_8);
        String internalIndex = publicExport ? ""
                : Files.readString(base.resolve("internal/README.md"), StandardCharsets.UTF_8);
        List<String> problems = new ArrayList<>();
        for (String doc : mandatory) {
            if (publicExport && exportIgnored(base, doc)) {
                continue;
            }
            Path p = base.resolve(doc);
            if (!Files.isRegularFile(p)) {
                problems.add("missing: " + doc);
                continue;
            }
            if (Files.size(p) < 600) {
                problems.add("trivial (under 600 bytes): " + doc);
            }
            if (doc.startsWith("docs/") && !doc.equals("docs/README.md")
                    && !index.contains(doc.substring("docs/".length()))) {
                problems.add("not in docs/README.md: " + doc);
            }
            if (doc.startsWith("internal/") && !doc.equals("internal/README.md")
                    && !internalIndex.contains(doc.substring("internal/".length()))) {
                problems.add("not in internal/README.md: " + doc);
            }
        }
        assertThat(problems).isEmpty();
    }

    /** Relative links and backquoted repository paths resolve, inside the repository; no compliance claim. */
    public static void linksAndPathsResolve() throws IOException {
        Path base = Kb.basedir();
        List<Path> docs = new ArrayList<>(List.of(base.resolve("README.md")));
        if (Files.isRegularFile(base.resolve("AGENTS.md"))) {
            docs.add(base.resolve("AGENTS.md"));
        }
        for (String root : List.of("CONTRIBUTING.md", "SECURITY.md")) {
            if (Files.isRegularFile(base.resolve(root))) {
                docs.add(base.resolve(root));
            }
        }
        docs.addAll(markdown(base.resolve("docs")));
        docs.addAll(markdown(base.resolve("internal")));
        List<String> problems = new ArrayList<>();
        for (Path doc : docs) {
            String text = Files.readString(doc, StandardCharsets.UTF_8);
            Matcher m = LINK.matcher(text);
            while (m.find()) {
                String target = m.group(1);
                if (target.startsWith("http") || target.startsWith("mailto:")) {
                    continue;
                }
                Path resolved = doc.getParent().resolve(target).normalize();
                if (!resolved.startsWith(base)) {
                    problems.add(base.relativize(doc) + " links outside the repository: " + target);
                } else if (!Files.exists(resolved)) {
                    problems.add(base.relativize(doc) + " links to missing " + target);
                }
            }
            Matcher c = CODE_PATH.matcher(text);
            while (c.find()) {
                String path = c.group(1);
                if (path.contains("*") || path.contains("<")) {
                    continue;
                }
                if (!Files.exists(base.resolve(path))) {
                    problems.add(base.relativize(doc) + " names missing path " + path);
                }
            }
            if (CLAIM.matcher(text).find()) {
                problems.add(base.relativize(doc) + " contains a compliance or certification claim");
            }
        }
        assertThat(problems).isEmpty();
    }

    /**
     * The public documents (README.md, CHANGELOG.md, CONTRIBUTING.md, SECURITY.md and every file under docs/) do not
     * mention the knowledge base and do not link to or name anything under internal/, nor link to a file that
     * .gitattributes marks {@code export-ignore}: none of these are in public releases.
     */
    public static void publicDocumentsStayPublic() throws IOException {
        Path base = Kb.basedir();
        List<Path> docs = new ArrayList<>(List.of(base.resolve("README.md")));
        for (String root : List.of("CHANGELOG.md", "CONTRIBUTING.md", "SECURITY.md")) {
            if (Files.isRegularFile(base.resolve(root))) {
                docs.add(base.resolve(root));
            }
        }
        try (Stream<Path> s = Files.walk(base.resolve("docs"))) {
            s.filter(Files::isRegularFile).forEach(docs::add);
        }
        List<String> problems = new ArrayList<>();
        for (Path doc : docs) {
            String text = Files.readString(doc, StandardCharsets.UTF_8);
            Matcher kb = KB_MENTION.matcher(text);
            if (kb.find()) {
                problems.add(base.relativize(doc) + " mentions the knowledge base: " + kb.group());
            }
            Matcher link = LINK.matcher(text);
            while (link.find()) {
                Path resolved = doc.getParent().resolve(link.group(1)).normalize();
                if (resolved.startsWith(base.resolve("internal"))) {
                    problems.add(base.relativize(doc) + " links into internal/: " + link.group(1));
                } else if (resolved.startsWith(base) && !link.group(1).startsWith("http")
                        && exportIgnored(base, base.relativize(resolved).toString().replace('\\', '/'))) {
                    problems.add(base.relativize(doc) + " links to a file left out of public releases: "
                            + link.group(1));
                }
            }
            if (INTERNAL_REF.matcher(text).find()) {
                problems.add(base.relativize(doc) + " names a path under internal/ or AGENTS.md");
            }
        }
        assertThat(problems).isEmpty();
    }

    private static final Pattern SNIPPET_PATH = Pattern.compile(
            "<additionalOption>--snippet-path</additionalOption>\\s*"
                    + "<additionalOption>\\$\\{project\\.basedir}/([^<]+)</additionalOption>");
    private static final Pattern EXTERNAL_SNIPPET = Pattern.compile(
            "\\{@snippet\\s+(?:class=([\\w.]+)|file=([\\w./-]+))\\s+region=([\\w-]+)\\s*}");
    private static final Pattern INLINE_SNIPPET = Pattern.compile("\\{@snippet\\s+id=([\\w-]+)\\s*:");
    private static final Pattern REGION_START = Pattern.compile("//\\s*@start\\s+region=([\\w-]+)");
    private static final Pattern EXPORT = Pattern.compile("(?m)^\\s*exports\\s+([\\w.]+)\\s*;");
    private static final Pattern DOCLINT_PACKAGES = Pattern.compile("<arg>-Xdoclint/package:([^<]+)</arg>");
    /** Words of the provenance records, which are internal: how sure a value is, and where it was read. */
    private static final Pattern PROVENANCE = Pattern.compile(
            "(?i)\\bsource-read\\b|\\bconfidence[ :]+(high|medium|low)\\b|\\bcross-check");

    /**
     * The code examples of the Javadoc are tests. The pom gives javadoc a {@code --snippet-path}; each external
     * snippet ({@code class=} or {@code file=}, with a {@code region=}) names a file and a region that exist there.
     * The javadoc of JDK 25 cannot read an external snippet in a module description, so a module description holds
     * inline snippets instead: each one has an {@code id=}, and its code is the region of that name, line for line.
     */
    public static void javadocSnippetsAreTested() throws IOException {
        Path base = Kb.basedir();
        Matcher option = SNIPPET_PATH.matcher(Files.readString(base.resolve("pom.xml"), StandardCharsets.UTF_8));
        assertThat(option.find()).as("pom.xml gives javadoc a --snippet-path").isTrue();
        Path snippets = base.resolve(option.group(1));
        List<String> problems = new ArrayList<>();
        int found = 0;
        for (Path source : mainSources(base)) {
            String text = Files.readString(source, StandardCharsets.UTF_8);
            String name = base.relativize(source).toString();
            Matcher external = EXTERNAL_SNIPPET.matcher(text);
            while (external.find()) {
                found++;
                if (source.endsWith("module-info.java")) {
                    problems.add(name + ": javadoc fails on an external snippet in a module description; "
                            + "use an inline snippet with id=" + external.group(3));
                    continue;
                }
                String file = external.group(1) != null ? external.group(1).replace('.', '/') + ".java"
                        : external.group(2);
                Path target = snippets.resolve(file);
                if (!Files.isRegularFile(target)) {
                    problems.add(name + ": snippet file not found: " + base.relativize(target));
                } else if (region(Files.readAllLines(target, StandardCharsets.UTF_8), external.group(3)) == null) {
                    problems.add(name + ": region " + external.group(3) + " not found in " + file);
                }
            }
            Matcher inline = INLINE_SNIPPET.matcher(text);
            while (inline.find()) {
                found++;
                List<String> expected = regionInFiles(snippets, inline.group(1));
                if (expected == null) {
                    problems.add(name + ": no tested region " + inline.group(1) + " in " + base.relativize(snippets));
                } else if (!inlineBody(text, inline.end()).equals(expected)) {
                    problems.add(name + ": inline snippet " + inline.group(1) + " differs from its tested region");
                }
            }
        }
        assertThat(found).as("snippets in src/main/java").isPositive();
        assertThat(problems).isEmpty();
    }

    /**
     * javac checks the Javadoc of the packages that the module exports to everyone, and only of those: the pom gives
     * {@code -Xdoclint/package:} exactly the unqualified exports of module-info.java. The other packages are internal,
     * and are not in the published Javadoc.
     */
    public static void javadocCoversTheExportedPackages() throws IOException {
        Path base = Kb.basedir();
        Matcher doclint = DOCLINT_PACKAGES.matcher(Files.readString(base.resolve("pom.xml"), StandardCharsets.UTF_8));
        assertThat(doclint.find()).as("pom.xml gives javac -Xdoclint/package:").isTrue();
        List<String> checked = Arrays.stream(doclint.group(1).split(",")).map(String::strip).sorted().toList();
        List<String> exported = new ArrayList<>();
        Matcher export = EXPORT.matcher(Files.readString(base.resolve("src/main/java/module-info.java"),
                StandardCharsets.UTF_8));
        while (export.find()) {
            exported.add(export.group(1));
        }
        assertThat(checked).as("-Xdoclint/package: of pom.xml").isEqualTo(exported.stream().sorted().toList());
    }

    /**
     * The Javadoc is public: no source file of src/main mentions the knowledge base, a requirement identifier, a path
     * under internal/, AGENTS.md or the words of the provenance records.
     */
    public static void javadocStaysPublic() throws IOException {
        Path base = Kb.basedir();
        List<String> problems = new ArrayList<>();
        for (Path source : mainSources(base)) {
            String text = Files.readString(source, StandardCharsets.UTF_8);
            String name = base.relativize(source).toString();
            for (Pattern p : List.of(KB_MENTION, PROVENANCE)) {
                Matcher m = p.matcher(text);
                if (m.find()) {
                    problems.add(name + " mentions internal records: " + m.group());
                }
            }
            if (INTERNAL_REF.matcher(text).find()) {
                problems.add(name + " names a path under internal/ or AGENTS.md");
            }
        }
        assertThat(problems).isEmpty();
    }

    /** Where the client and the server keep the element list of the bacnet-common Javadoc. */
    public static final String COMMON_ELEMENT_LIST = "src/javadoc/links/bacnet-common/element-list";

    /**
     * The Javadoc of a library that uses bacnet-common links to the published Javadoc of bacnet-common. Javadoc reads
     * the packages of that Javadoc from an element list in the repository, so the build needs no network. The pom
     * names the directory of the list, and the list names the module and exactly the packages that bacnet-common
     * exports to everyone.
     */
    public static void javadocLinkToCommonIsCurrent() throws IOException, URISyntaxException {
        Path base = Kb.basedir();
        String pom = Files.readString(base.resolve("pom.xml"), StandardCharsets.UTF_8);
        String directory = COMMON_ELEMENT_LIST.substring(0, COMMON_ELEMENT_LIST.lastIndexOf('/'));
        assertThat(pom).as("pom.xml links the Javadoc to bacnet-common")
                .contains("<location>${project.basedir}/" + directory + "</location>")
                .contains("<url>https://maven.monindo.com/com/monindo/protocol/bacnet-common/"
                        + "${bacnet-common.version}/javadoc/</url>");
        Path jar = Path.of(ObjectIdentifier.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        ModuleDescriptor common = ModuleFinder.of(jar).findAll().iterator().next().descriptor();
        List<String> expected = new ArrayList<>(List.of("module:" + common.name()));
        common.exports().stream().filter(e -> !e.isQualified()).map(ModuleDescriptor.Exports::source).sorted()
                .forEach(expected::add);
        assertThat(Files.readAllLines(base.resolve(COMMON_ELEMENT_LIST), StandardCharsets.UTF_8))
                .as(COMMON_ELEMENT_LIST).isEqualTo(expected);
    }

    private static List<Path> mainSources(Path base) throws IOException {
        try (Stream<Path> s = Files.walk(base.resolve("src/main/java"))) {
            return s.filter(p -> p.toString().endsWith(".java")).sorted().toList();
        }
    }

    /** The lines of a region, without the common indentation; {@code null} if the region does not exist. */
    private static List<String> region(List<String> lines, String name) {
        List<String> code = null;
        for (String line : lines) {
            Matcher start = REGION_START.matcher(line);
            if (code == null && start.find() && start.group(1).equals(name)) {
                code = new ArrayList<>();
            } else if (code != null && line.strip().matches("//\\s*@end.*")) {
                return dedent(code);
            } else if (code != null) {
                code.add(line);
            }
        }
        return null;
    }

    private static List<String> regionInFiles(Path dir, String name) throws IOException {
        if (!Files.isDirectory(dir)) {
            return null;
        }
        try (Stream<Path> s = Files.walk(dir)) {
            for (Path file : s.filter(p -> p.toString().endsWith(".java")).sorted().toList()) {
                List<String> code = region(Files.readAllLines(file, StandardCharsets.UTF_8), name);
                if (code != null) {
                    return code;
                }
            }
        }
        return null;
    }

    /** The code of an inline snippet that starts at {@code from}: comment lines up to its closing brace. */
    private static List<String> inlineBody(String text, int from) {
        List<String> code = new ArrayList<>();
        int depth = 0;
        for (String line : text.substring(text.indexOf('\n', from) + 1).split("\n", -1)) {
            String content = line.replaceFirst("^\\s*\\* ?", "");
            for (char c : content.toCharArray()) {
                depth += c == '{' ? 1 : c == '}' ? -1 : 0;
            }
            if (depth < 0) {
                break;
            }
            code.add(content);
        }
        return dedent(code);
    }

    private static List<String> dedent(List<String> lines) {
        int indent = lines.stream().filter(l -> !l.isBlank())
                .mapToInt(l -> l.length() - l.stripLeading().length()).min().orElse(0);
        return lines.stream().map(l -> l.isBlank() ? "" : l.substring(indent).stripTrailing()).toList();
    }

    /**
     * {@code true} if .gitattributes marks the path {@code export-ignore}. Patterns are a path, or a directory with
     * a trailing {@code /} or {@code /**}, relative to the repository root. In a public release these paths do not
     * exist.
     */
    static boolean exportIgnored(Path base, String path) throws IOException {
        Path attributes = base.resolve(".gitattributes");
        List<String> patterns = new ArrayList<>();
        if (Files.isRegularFile(attributes)) {
            for (String line : Files.readAllLines(attributes, StandardCharsets.UTF_8)) {
                String[] f = line.strip().split("\\s+");
                if (f.length >= 2 && !f[0].startsWith("#") && List.of(f).contains("export-ignore")) {
                    String p = f[0].startsWith("/") ? f[0].substring(1) : f[0];
                    patterns.add(p.endsWith("/**") ? p.substring(0, p.length() - 2) : p); // dir/** = dir/
                }
            }
        } else {
            patterns.addAll(List.of("internal/", "AGENTS.md")); // a public release has no .gitattributes
        }
        for (String p : patterns) {
            if (p.endsWith("/") ? path.startsWith(p) || path.equals(p.substring(0, p.length() - 1)) : path.equals(p)) {
                return true;
            }
        }
        return false;
    }

    /**
     * CHANGELOG.md has one section for each released version, the most recent first: {@code ## X.Y.Z - YYYY-MM-DD}. A
     * release version in pom.xml (no {@code -SNAPSHOT}) is the first section, so that the release build stops when the
     * changelog of the version is missing. A snapshot version is not lower than the first section.
     */
    public static void changelogIsCurrent() throws IOException {
        Path base = Kb.basedir();
        Path file = base.resolve("CHANGELOG.md");
        assertThat(file).as("CHANGELOG.md").isRegularFile();
        List<String> problems = new ArrayList<>();
        List<String> versions = new ArrayList<>();
        String date = null;
        for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
            if (!line.startsWith("## ")) {
                continue;
            }
            Matcher m = CHANGELOG_SECTION.matcher(line);
            if (!m.matches()) {
                problems.add("a section is not \"## X.Y.Z - YYYY-MM-DD\": " + line);
                continue;
            }
            try {
                LocalDate.parse(m.group(2));
            } catch (DateTimeParseException e) {
                problems.add("not a date: " + line);
            }
            if (!versions.isEmpty() && compareVersions(m.group(1), versions.get(versions.size() - 1)) >= 0) {
                problems.add("not lower than the version above it: " + line);
            }
            if (date != null && m.group(2).compareTo(date) > 0) {
                problems.add("later than the date above it: " + line);
            }
            versions.add(m.group(1));
            date = m.group(2);
        }
        Matcher pom = PROJECT_VERSION.matcher(Files.readString(base.resolve("pom.xml"), StandardCharsets.UTF_8));
        if (versions.isEmpty()) {
            problems.add("CHANGELOG.md has no version section");
        } else if (!pom.find()) {
            problems.add("pom.xml has no project version");
        } else if (pom.group(2) == null && !pom.group(1).equals(versions.get(0))) {
            problems.add("the release version " + pom.group(1) + " is not the first section of CHANGELOG.md");
        } else if (pom.group(2) != null && compareVersions(pom.group(1), versions.get(0)) < 0) {
            problems.add("the version " + pom.group(1) + "-SNAPSHOT is lower than " + versions.get(0)
                    + ", the first section of CHANGELOG.md");
        }
        assertThat(problems).isEmpty();
    }

    private static final Pattern CHANGELOG_SECTION =
            Pattern.compile("## (\\d+\\.\\d+\\.\\d+) - (\\d{4}-\\d{2}-\\d{2})");
    /** The version of the project: the first one at the indentation of a child of {@code <project>}. */
    private static final Pattern PROJECT_VERSION =
            Pattern.compile("(?m)^    <version>(\\d+\\.\\d+\\.\\d+)(-SNAPSHOT)?</version>");

    private static int compareVersions(String a, String b) {
        String[] x = a.split("\\.");
        String[] y = b.split("\\.");
        for (int i = 0; i < 3; i++) {
            int c = Integer.compare(Integer.parseInt(x[i]), Integer.parseInt(y[i]));
            if (c != 0) {
                return c;
            }
        }
        return 0;
    }

    private static List<Path> markdown(Path dir) throws IOException {
        if (!Files.isDirectory(dir)) {
            return List.of();
        }
        try (Stream<Path> s = Files.walk(dir)) {
            return s.filter(p -> p.toString().endsWith(".md")).toList();
        }
    }

    /** SEC-* statuses in the verification matrix and the 62443 mapping equal those of SECURITY_REQUIREMENTS. */
    public static void securityStatusesAgreeAcrossDocuments() throws IOException {
        Kb.assumePrivateTree("internal/security");
        Path base = Kb.basedir();
        java.util.Map<String, String> reference = statuses(base.resolve("internal/security/SECURITY_REQUIREMENTS.md"));
        assertThat(reference).isNotEmpty();
        for (String doc : List.of("internal/security/SECURITY_VERIFICATION_MATRIX.md",
                "internal/compliance/IEC_62443_REQUIREMENTS_MAPPING.md")) {
            assertThat(statuses(base.resolve(doc))).as(doc).isEqualTo(reference);
        }
    }

    /** SEC id → last table cell, for every table row starting with "| SEC-". */
    private static java.util.Map<String, String> statuses(Path doc) throws IOException {
        java.util.Map<String, String> m = new java.util.TreeMap<>();
        for (String line : Files.readAllLines(doc, StandardCharsets.UTF_8)) {
            if (line.startsWith("| SEC-")) {
                String[] cells = line.split("\\|");
                m.put(cells[1].strip(), cells[cells.length - 1].strip());
            }
        }
        return m;
    }

    /**
     * AGENTS.md quotes the given commands, the pom has the security-scan profile and the KB properties, the named
     * files exist, and the coverage ratchet quoted in building.md is the pom's.
     */
    public static void agentsCommandsMatchTheBuild(List<String> commands, List<String> files) throws IOException {
        Kb.assumePrivateTree("AGENTS.md");
        Path base = Kb.basedir();
        String agents = Files.readString(base.resolve("AGENTS.md"), StandardCharsets.UTF_8);
        String pom = Files.readString(base.resolve("pom.xml"), StandardCharsets.UTF_8);
        assertThat(agents).contains(commands);
        assertThat(pom).contains("<id>security-scan</id>", "<bacnet.kb.optional>", "<bacnet.kb.dir>");
        for (String f : files) {
            assertThat(base.resolve(f)).as(f).exists();
        }
        String building = Files.readString(base.resolve("internal/bacnet/building.md"), StandardCharsets.UTF_8);
        Matcher line = Pattern.compile("<jacoco.line.minimum>([0-9.]+)<").matcher(pom);
        Matcher branch = Pattern.compile("<jacoco.branch.minimum>([0-9.]+)<").matcher(pom);
        assertThat(line.find() && branch.find()).isTrue();
        assertThat(building).contains("lines ≥ " + line.group(1) + ", branches ≥ " + branch.group(1));
    }
}
