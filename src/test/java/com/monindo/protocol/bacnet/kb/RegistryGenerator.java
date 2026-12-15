package com.monindo.protocol.bacnet.kb;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Generates the open-enumeration classes of the public API from the knowledge-base registries.
 *
 * <p>Test scope only: {@code RegistryDriftTest} regenerates the sources in memory and fails when the committed files
 * differ from the KB; {@code -Dbacnet.regen=true} rewrites them. The first generation (before the main sources
 * compile) uses the JDK source launcher:
 * <pre>java src/test/java/com/monindo/protocol/bacnet/kb/RegistryGenerator.java ../bacnet-specs/knowledge-base src/main/java</pre>
 */
public final class RegistryGenerator {

    static final String PACKAGE = "com.monindo.protocol.bacnet";

    /** One generated type: which registry file and array, its numeric bounds and its proprietary range. */
    record Spec(String className, String file, String arrayKey, long maxValue, String proprietaryKey, String summary) {
    }

    static final List<Spec> SPECS = List.of(
            new Spec("ObjectType", "object-types.json", "object_types", 1023L, "proprietary_range",
                    "BACnet object type (10-bit field of an object identifier)."),
            new Spec("PropertyIdentifier", "property-identifiers.json", "property_identifiers", 0xFFFF_FFFFL,
                    "proprietary_range",
                    "BACnet property identifier. Encoded as an enumeration of any size: values above 22 bits exist."),
            new Spec("ErrorClass", "error-codes.json", "error_classes", 0xFFFFL, "error_class",
                    "Error class of an Error PDU or of an inline property-access error."),
            new Spec("ErrorCode", "error-codes.json", "error_codes", 0xFFFFL, "error_code",
                    "Error code of an Error PDU or of an inline property-access error."),
            new Spec("RejectReason", "error-codes.json", "reject_reasons", 0xFFL, "reject_reason",
                    "Reason carried by a Reject PDU: the request could not be parsed and was not executed."),
            new Spec("AbortReason", "error-codes.json", "abort_reasons", 0xFFL, "abort_reason",
                    "Reason carried by an Abort PDU: the transaction was terminated."));

    private RegistryGenerator() {
    }

    public static void main(String[] args) throws IOException {
        if (args.length != 2) {
            System.err.println("usage: RegistryGenerator <knowledge-base dir> <src/main/java dir>");
            System.exit(2);
        }
        Path kb = Path.of(args[0]);
        Path out = Path.of(args[1]).resolve(PACKAGE.replace('.', '/'));
        for (Map.Entry<String, String> e : generateAll(kb).entrySet()) {
            Files.writeString(out.resolve(e.getKey()), e.getValue(), StandardCharsets.UTF_8);
            System.out.println("wrote " + out.resolve(e.getKey()));
        }
    }

    /** File name → generated source, for every spec. */
    public static Map<String, String> generateAll(Path kb) throws IOException {
        Map<String, String> result = new LinkedHashMap<>();
        for (Spec spec : SPECS) {
            Map<String, Object> root = MiniJson.object(MiniJson.parse(kb.resolve("registries").resolve(spec.file())));
            result.put(spec.className() + ".java", generate(spec, root));
        }
        return result;
    }

    record Entry(long value, String name, String source, String confidence, boolean needsVerification,
                 String crosscheck) {
    }

    static String generate(Spec spec, Map<String, Object> root) {
        List<Entry> entries = new ArrayList<>();
        for (Object o : MiniJson.array(root.get(spec.arrayKey()))) {
            Map<String, Object> m = MiniJson.object(o);
            Map<String, Object> prov = m.get("provenance") == null ? Map.of() : MiniJson.object(m.get("provenance"));
            entries.add(new Entry(MiniJson.asLong(m.get("value")), (String) m.get("name"),
                    String.valueOf(prov.getOrDefault("source", "unknown")),
                    String.valueOf(m.getOrDefault("confidence", "unspecified")),
                    Boolean.TRUE.equals(m.get("needs_verification")),
                    prov.get("crosscheck") == null ? null : String.valueOf(prov.get("crosscheck"))));
        }
        entries.sort(Comparator.comparingLong(Entry::value));

        Map<String, Object> range = proprietaryRange(spec, root);
        long propMin = MiniJson.asLong(range.get("min"));
        long propMax = MiniJson.asLong(range.get("max"));

        // A name used twice gets its plain constant for the most trusted entry; the others get a value suffix.
        Map<String, Entry> preferred = new HashMap<>();
        for (Entry e : entries) {
            Entry current = preferred.get(e.name());
            if (current == null || rank(e) > rank(current)) {
                preferred.put(e.name(), e);
            }
        }
        Map<Entry, String> constantNames = new LinkedHashMap<>();
        Set<String> used = new HashSet<>();
        for (Entry e : entries) {
            String constant = e.name().toUpperCase(Locale.ROOT).replace('-', '_');
            if (preferred.get(e.name()) != e) {
                constant = constant + "_" + e.value();
            }
            if (!used.add(constant)) {
                throw new IllegalStateException("constant clash " + constant + " in " + spec.file());
            }
            constantNames.put(e, constant);
        }

        String cls = spec.className();
        StringBuilder sb = new StringBuilder(64 * 1024);
        // No source path or version: the header ships in the public sources.
        sb.append("// GENERATED by RegistryGenerator from the registries of the BACnet standard. Do not edit.\n");
        sb.append("// Regenerate: mvn test -Dtest=RegistryDriftTest -Dbacnet.regen=true\n");
        sb.append("package ").append(PACKAGE).append(";\n\n");
        sb.append("import java.util.List;\nimport java.util.Map;\nimport java.util.Optional;\n");
        sb.append("import java.util.function.Function;\nimport java.util.stream.Collectors;\n\n");
        sb.append("/**\n * ").append(spec.summary()).append("\n *\n");
        sb.append(" * <p>Open enumeration: {@link #of(long)} accepts every value in 0..")
                .append(spec.maxValue()).append(";\n * values not listed below are kept as they are. Proprietary range: ")
                .append(propMin).append("..").append(propMax).append(".\n *\n");
        sb.append(" * <p>Each constant names its registry provenance and confidence. Values marked\n");
        sb.append(" * {@code needs verification} come from a single source and were not confirmed by a second one.\n */\n");
        sb.append("public final class ").append(cls).append(" extends OpenEnumeration {\n\n");
        sb.append("    /** Largest value this type accepts. */\n");
        sb.append("    public static final long MAX_VALUE = ").append(spec.maxValue()).append("L;\n");
        sb.append("    /** First value of the proprietary range. */\n");
        sb.append("    public static final long PROPRIETARY_MIN = ").append(propMin).append("L;\n");
        sb.append("    /** Last value of the proprietary range. */\n");
        sb.append("    public static final long PROPRIETARY_MAX = ").append(propMax).append("L;\n\n");
        for (Map.Entry<Entry, String> ce : constantNames.entrySet()) {
            Entry e = ce.getKey();
            sb.append("    /** {@code ").append(e.name()).append("} (").append(e.value()).append("). Source ")
                    .append(e.source()).append(", confidence ").append(e.confidence());
            if (e.crosscheck() != null) {
                sb.append(", cross-check ").append(e.crosscheck());
            }
            if (e.needsVerification()) {
                sb.append(", needs verification");
            }
            sb.append(". */\n");
            sb.append("    public static final ").append(cls).append(' ').append(ce.getValue()).append(" = new ")
                    .append(cls).append('(').append(e.value()).append("L, \"").append(e.name()).append("\");\n");
        }
        sb.append("\n    private static final List<").append(cls).append("> KNOWN = List.of(\n");
        int i = 0;
        for (String constant : constantNames.values()) {
            sb.append("            ").append(constant).append(++i < constantNames.size() ? ",\n" : ");\n");
        }
        sb.append("\n    private static final Map<Long, ").append(cls).append("> BY_VALUE = KNOWN.stream()\n");
        sb.append("            .collect(Collectors.toUnmodifiableMap(").append(cls)
                .append("::value, Function.identity()));\n\n");
        List<String> shadowed = constantNames.entrySet().stream()
                .filter(ce -> preferred.get(ce.getKey().name()) != ce.getKey()).map(Map.Entry::getValue).toList();
        sb.append("    /** Constants whose name is also used by a more trusted value; {@link #byName} ignores them. */\n");
        sb.append("    private static final List<").append(cls).append("> SHADOWED = List.of(")
                .append(String.join(", ", shadowed)).append(");\n\n");
        sb.append("    private static final Map<String, ").append(cls).append("> BY_NAME = KNOWN.stream()\n");
        sb.append("            .filter(c -> !SHADOWED.contains(c))\n");
        sb.append("            .collect(Collectors.toUnmodifiableMap(").append(cls)
                .append("::name, Function.identity()));\n\n");
        sb.append("    private ").append(cls).append("(long value, String name) {\n        super(value, name);\n    }\n\n");
        sb.append("    /**\n     * The constant for {@code value}, or a new instance for a value the registry does not list.\n");
        sb.append("     *\n     * @throws IllegalArgumentException if {@code value} is outside 0..{@link #MAX_VALUE}\n     */\n");
        sb.append("    public static ").append(cls).append(" of(long value) {\n");
        sb.append("        checkRange(value, MAX_VALUE, \"").append(cls).append("\");\n");
        sb.append("        ").append(cls).append(" known = BY_VALUE.get(value);\n");
        sb.append("        return known != null ? known : new ").append(cls).append("(value, null);\n    }\n\n");
        sb.append("    /** The constant registered under {@code name} (for example {@code ").append(entries.get(0).name())
                .append("}). */\n");
        sb.append("    public static Optional<").append(cls).append("> byName(String name) {\n");
        sb.append("        return Optional.ofNullable(BY_NAME.get(name));\n    }\n\n");
        sb.append("    /** Every value listed in the registry, in ascending order. */\n");
        sb.append("    public static List<").append(cls).append("> known() {\n        return KNOWN;\n    }\n\n");
        sb.append("    @Override\n    public boolean isProprietary() {\n");
        sb.append("        return value() >= PROPRIETARY_MIN && value() <= PROPRIETARY_MAX;\n    }\n");
        sb.append("}\n");
        return sb.toString();
    }

    private static Map<String, Object> proprietaryRange(Spec spec, Map<String, Object> root) {
        Object direct = root.get(spec.proprietaryKey());
        if (direct instanceof List<?> ranges) {
            // property-identifiers.json lists ranges; the generated type models exactly one.
            if (ranges.size() != 1) {
                throw new IllegalStateException(spec.file() + ": expected one proprietary range, got " + ranges);
            }
            return MiniJson.object(ranges.get(0));
        }
        if (direct != null) {
            return MiniJson.object(direct);
        }
        return MiniJson.object(MiniJson.object(root.get("proprietary_ranges")).get(spec.proprietaryKey()));
    }

    private static int rank(Entry e) {
        int base = switch (e.confidence()) {
            case "high" -> 300;
            case "medium" -> 200;
            case "low" -> 100;
            default -> 0;
        };
        return base - (e.needsVerification() ? 50 : 0);
    }
}
