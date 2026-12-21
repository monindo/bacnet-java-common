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

    /**
     * One generated type: which registry file and array, its numeric bounds and its proprietary range, the first
     * sentence of its Javadoc, and the noun that the Javadoc of a constant uses.
     */
    record Spec(String className, String file, String arrayKey, long maxValue, String proprietaryKey, String summary,
                String noun) {
    }

    static final List<Spec> SPECS = List.of(
            new Spec("ObjectType", "object-types.json", "object_types", 1023L, "proprietary_range",
                    "The type of a BACnet object: the 10-bit type field of an {@link ObjectIdentifier}.",
                    "object type"),
            new Spec("PropertyIdentifier", "property-identifiers.json", "property_identifiers", 0xFFFF_FFFFL,
                    "proprietary_range",
                    "The identifier of a BACnet property. The value is an enumeration of up to 32 bits: values"
                            + "\n * above 22 bits exist.",
                    "property"),
            new Spec("ErrorClass", "error-codes.json", "error_classes", 0xFFFFL, "error_class",
                    "The error class of an Error PDU, or of the error of one property in a multiple read or write."
                            + "\n * See {@link BACnetError}.",
                    "error class"),
            new Spec("ErrorCode", "error-codes.json", "error_codes", 0xFFFFL, "error_code",
                    "The error code of an Error PDU, or of the error of one property in a multiple read or write."
                            + "\n * See {@link BACnetError}.",
                    "error code"),
            new Spec("RejectReason", "error-codes.json", "reject_reasons", 0xFFL, "reject_reason",
                    "The reason of a Reject PDU: the device could not parse the request and did not execute it."
                            + "\n * See {@link BACnetRejectException}.",
                    "reject reason"),
            new Spec("AbortReason", "error-codes.json", "abort_reasons", 0xFFL, "abort_reason",
                    "The reason of an Abort PDU: a device ended the transaction. See {@link BACnetAbortException}.",
                    "abort reason"));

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

    /** The package of the EDE files, and the class of its unit-name table. */
    public static final String EDE_PACKAGE = PACKAGE + ".ede";
    public static final String EDE_UNITS = "EdeUnits.java";

    /**
     * The package-private table of unit names of the {@code ede} package: BACnetEngineeringUnits of
     * {@code registries/enumerations.json}, in ascending order of code.
     */
    public static String generateEdeUnits(Path kb) throws IOException {
        Map<String, Object> root = MiniJson.object(MiniJson.parse(kb.resolve("registries").resolve("enumerations.json")));
        Map<String, Object> units = MiniJson.object(
                MiniJson.object(root.get("enumerations")).get("BACnetEngineeringUnits"));
        Map<Long, String> byCode = new java.util.TreeMap<>();
        for (Object o : MiniJson.array(units.get("entries"))) {
            Map<String, Object> m = MiniJson.object(o);
            long code = MiniJson.asLong(m.get("value"));
            String name = (String) m.get("name");
            if (code < 0 || code > 0xFFFF || !name.matches("[a-z0-9-]+") || byCode.put(code, name) != null) {
                throw new IllegalStateException("bad or repeated engineering unit " + code + " " + name);
            }
        }
        StringBuilder sb = new StringBuilder(16 * 1024);
        sb.append("// GENERATED by RegistryGenerator from the registries of the BACnet standard. Do not edit.\n");
        sb.append("// Regenerate: mvn test -Dtest=RegistryDriftTest -Dbacnet.regen=true\n");
        sb.append("package ").append(EDE_PACKAGE).append(";\n\n");
        sb.append("import java.util.Arrays;\n\n");
        sb.append("/** The names of the engineering units of the standard, for the unit file of an EDE set. */\n");
        sb.append("final class EdeUnits {\n\n");
        sb.append("    /** The unit codes that have a name, in ascending order. */\n");
        sb.append("    private static final int[] CODES = {");
        int i = 0;
        for (long code : byCode.keySet()) {
            sb.append(i % 12 == 0 ? "\n        " : " ").append(code).append(',');
            i++;
        }
        sb.append("\n    };\n\n");
        sb.append("    /** The name of each code of {@link #CODES}, at the same index. */\n");
        sb.append("    private static final String[] NAMES = {\n");
        for (Map.Entry<Long, String> e : byCode.entrySet()) {
            sb.append("        \"").append(e.getValue()).append("\", // ").append(e.getKey()).append('\n');
        }
        sb.append("    };\n\n");
        sb.append("    private EdeUnits() {\n    }\n\n");
        sb.append("    /** The name of a unit code, such as {@code degrees-celsius}, or {@code null} if the code has none. */\n");
        sb.append("    static String name(int code) {\n");
        sb.append("        int i = Arrays.binarySearch(CODES, code);\n");
        sb.append("        return i >= 0 ? NAMES[i] : null;\n");
        sb.append("    }\n}\n");
        return sb.toString();
    }

    /** One registry entry: the confidence decides which entry keeps the plain name when two share it. */
    record Entry(long value, String name, String confidence, boolean needsVerification) {
    }

    static String generate(Spec spec, Map<String, Object> root) {
        List<Entry> entries = new ArrayList<>();
        for (Object o : MiniJson.array(root.get(spec.arrayKey()))) {
            Map<String, Object> m = MiniJson.object(o);
            entries.add(new Entry(MiniJson.asLong(m.get("value")), (String) m.get("name"),
                    String.valueOf(m.getOrDefault("confidence", "unspecified")),
                    Boolean.TRUE.equals(m.get("needs_verification"))));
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
        // The Javadoc is public: it names no registry source, confidence or cross-check.
        sb.append("/**\n * ").append(spec.summary()).append("\n *\n");
        sb.append(" * <p>The enumeration is open. {@link #of(long)} accepts each value from 0 to ").append(spec.maxValue())
                .append(",\n * also a value without a constant here: a proprietary value, or a value of a later revision of\n")
                .append(" * the standard. The library keeps such a value as it is and never changes it to a known value.\n")
                .append(" * The proprietary range is ").append(propMin).append(" to ").append(propMax).append(".\n *\n");
        sb.append(" * <p>Two instances are equal when their numbers are equal: compare them with {@code equals}, not\n");
        sb.append(" * with {@code ==}. {@link #name()} gives the name that the standard uses, such as {@code ")
                .append(entries.get(0).name()).append("}.\n */\n");
        sb.append("public final class ").append(cls).append(" extends OpenEnumeration {\n\n");
        sb.append("    /** Largest value this type accepts. */\n");
        sb.append("    public static final long MAX_VALUE = ").append(spec.maxValue()).append("L;\n");
        sb.append("    /** First value of the proprietary range. */\n");
        sb.append("    public static final long PROPRIETARY_MIN = ").append(propMin).append("L;\n");
        sb.append("    /** Last value of the proprietary range. */\n");
        sb.append("    public static final long PROPRIETARY_MAX = ").append(propMax).append("L;\n\n");
        for (Map.Entry<Entry, String> ce : constantNames.entrySet()) {
            Entry e = ce.getKey();
            sb.append("    /** The ").append(spec.noun()).append(" {@code ").append(e.name()).append("} (")
                    .append(e.value()).append("). */\n");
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
        sb.append("    /**\n     * The ").append(spec.noun()).append(" of this number: its constant, or a new instance for a number\n")
                .append("     * without a constant.\n     *\n");
        sb.append("     * @param value the number, 0 to {@value #MAX_VALUE}\n");
        sb.append("     * @return the ").append(spec.noun()).append('\n');
        sb.append("     * @throws IllegalArgumentException if {@code value} is outside 0 to {@value #MAX_VALUE}\n     */\n");
        sb.append("    public static ").append(cls).append(" of(long value) {\n");
        sb.append("        checkRange(value, MAX_VALUE, \"").append(cls).append("\");\n");
        sb.append("        ").append(cls).append(" known = BY_VALUE.get(value);\n");
        sb.append("        return known != null ? known : new ").append(cls).append("(value, null);\n    }\n\n");
        sb.append("    /**\n     * The constant of this name, as the standard writes it: for example {@code ")
                .append(entries.get(0).name()).append("}.\n     *\n");
        sb.append("     * @param name the name, in lower case with hyphens\n");
        sb.append("     * @return the constant, or empty if no constant has this name\n     */\n");
        sb.append("    public static Optional<").append(cls).append("> byName(String name) {\n");
        sb.append("        return Optional.ofNullable(BY_NAME.get(name));\n    }\n\n");
        sb.append("    /**\n     * Every ").append(spec.noun()).append(" that has a constant, in ascending order of number.\n");
        sb.append("     *\n     * @return an unmodifiable list\n     */\n");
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
