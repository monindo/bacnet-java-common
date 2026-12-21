package com.monindo.protocol.bacnet.ede;

import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.ObjectType;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.regex.Pattern;

/** The parsers of the four files of a set, and the checks between them. One instance reads one set or one file. */
final class EdeReader {

    static final String PROJECT_NAME = "PROJECTNAME";
    static final String REFERENCE_VERSION = "VERSIONOFREFERENCEFILE";
    static final String LAST_CHANGE = "TIMESTAMPOFLASTCHANGE";
    static final String AUTHOR = "AUTHOROFLASTCHANGE";
    static final String LAYOUT = "VERSIONOFLAYOUT";
    /** The header labels, normalised, with the name that a warning gives, in the order of the template. */
    private static final Map<String, String> LABELS = labels();
    /** The first field of a row of column titles, normalised. */
    static final String TITLES = "KEYNAME";

    private static final int MAX_NUMBER_LENGTH = 64;
    private static final Pattern INTEGER = Pattern.compile("[0-9]{1,10}");
    private static final String DECIMAL_CHARACTERS = "0123456789+-.eE";

    private final EdeReadOptions options;
    private final List<EdeWarning> warnings = new ArrayList<>();
    private EdeLines lines;

    EdeReader(EdeReadOptions options) {
        this.options = options;
    }

    private static Map<String, String> labels() {
        Map<String, String> m = new LinkedHashMap<>();
        m.put(PROJECT_NAME, "PROJECT_NAME");
        m.put(REFERENCE_VERSION, "VERSION_OF_REFERENCEFILE");
        m.put(LAST_CHANGE, "TIMESTAMP_OF_LAST_CHANGE");
        m.put(AUTHOR, "AUTHOR_OF_LAST_CHANGE");
        m.put(LAYOUT, "VERSION_OF_LAYOUT");
        return Collections.unmodifiableMap(m);
    }

    /** A label as the reader compares it: without spaces and underscores, in upper case. */
    static String normalise(String label) {
        StringBuilder b = new StringBuilder(label.length());
        for (int i = 0; i < label.length(); i++) {
            char c = label.charAt(i);
            if (c != '_' && !Character.isWhitespace(c)) {
                b.append(c);
            }
        }
        return b.toString().toUpperCase(Locale.ROOT);
    }

    /** The EDE file, and the row of each point. */
    record Read(EdeDocument document, int[] rows) {
    }

    // ------------------------------------------------------------------------------------------------- whole set

    EdeSet set(EdeSource source) throws IOException, EdeFormatException {
        Read ede;
        try (InputStream in = source.open(EdeFile.EDE)) {
            if (in == null) {
                throw new EdeFormatException("the set has no EDE file", 0, 0);
            }
            ede = document(in);
        }
        List<EdeStateText> stateTexts = List.of();
        List<EdeCodeText> units = List.of();
        List<EdeCodeText> objectTypes = List.of();
        try (InputStream in = source.open(EdeFile.STATE_TEXTS)) {
            if (in != null) {
                stateTexts = stateTexts(in);
            }
        }
        try (InputStream in = source.open(EdeFile.UNITS)) {
            if (in != null) {
                units = codes(in, EdeFile.UNITS, EdePoint.MAX_UNIT_CODE);
            }
        }
        try (InputStream in = source.open(EdeFile.OBJECT_TYPES)) {
            if (in != null) {
                objectTypes = codes(in, EdeFile.OBJECT_TYPES, (int) ObjectType.MAX_VALUE);
            }
        }
        List<EdePoint> points = ede.document().points();
        Map<Integer, EdeStateText> rows = new HashMap<>();
        for (EdeStateText row : stateTexts) {
            rows.put(row.reference(), row);
        }
        int[] pointRows = ede.rows();
        EdeSet.checkReferences(points, rows, (index, column, reason) -> {
            throw new EdeFormatException(reason, pointRows[index], column);
        });
        Map<Integer, Boolean> listedUnits = new HashMap<>();
        units.forEach(u -> listedUnits.put(u.code(), true));
        Map<Integer, Boolean> listedTypes = new HashMap<>();
        objectTypes.forEach(t -> listedTypes.put(t.code(), true));
        for (int i = 0; i < points.size(); i++) {
            EdePoint point = points.get(i);
            if (point.unitCode().isPresent() && listedUnits.putIfAbsent(point.unitCode().getAsInt(), false) == null) {
                report(EdeFile.EDE, pointRows[i], 15, "unit code not listed in the unit file");
            }
            ObjectType type = point.object().type();
            if (type.isProprietary() && listedTypes.putIfAbsent((int) type.value(), false) == null) {
                report(EdeFile.EDE, pointRows[i], 4, "proprietary object type not listed in the object-type file");
            }
        }
        List<EdeWarning> all = new ArrayList<>(ede.document().warnings());
        all.addAll(warnings);
        return new EdeSet(ede.document(), stateTexts, units, objectTypes, all);
    }

    // ------------------------------------------------------------------------------------------------- EDE file

    Read document(InputStream in) throws IOException, EdeFormatException {
        lines = new EdeLines(in, options, EdeFile.EDE);
        Map<String, String> header = new HashMap<>();
        EdeLayout layout = null;
        boolean inHeader = true;
        List<EdePoint> points = new ArrayList<>();
        List<Integer> rows = new ArrayList<>();
        Map<EdeDocument.Key, Integer> objects = new HashMap<>();
        Map<String, Integer> keyNames = new HashMap<>();
        for (List<String> fields = lines.next(); fields != null; fields = lines.next()) {
            String label = normalise(fields.get(0));
            if (inHeader && LABELS.containsKey(label)) {
                if (header.putIfAbsent(label, field(fields, 1)) != null) {
                    throw lines.failure("header label given twice", 1);
                }
                if (label.equals(LAYOUT)) {
                    layout = EdeLayout.of(field(fields, 1)).orElseThrow(
                            () -> lines.failure("layout version is not 2.0, 2.1, 2.2 or 2.3", 2));
                }
                continue;
            }
            if (inHeader && label.equals(TITLES)) {
                report(EdeFile.EDE, lines.row(), 1, "row of column titles without '#'");
                continue;
            }
            if (layout == null) {
                throw lines.failure("no VERSION_OF_LAYOUT row before the data", 0);
            }
            if (inHeader) {
                inHeader = false;
                missingLabels(header);
            }
            EdePoint point = point(fields, layout);
            Integer before = objects.putIfAbsent(new EdeDocument.Key(point.deviceInstance(), point.object()),
                    lines.row());
            if (before != null) {
                throw lines.failure("same device and object as row " + before, 0);
            }
            if (!point.keyName().isEmpty()) {
                Integer first = keyNames.putIfAbsent(point.keyName(), lines.row());
                if (first != null) {
                    report(EdeFile.EDE, lines.row(), 1, "keyname already used at row " + first);
                }
            }
            points.add(point);
            rows.add(lines.row());
        }
        if (layout == null) {
            throw new EdeFormatException("no VERSION_OF_LAYOUT row", 0, 0);
        }
        if (inHeader) {
            missingLabels(header);
        }
        EdeHeader h = new EdeHeader(header.getOrDefault(PROJECT_NAME, ""),
                header.getOrDefault(REFERENCE_VERSION, ""), header.getOrDefault(LAST_CHANGE, ""),
                header.getOrDefault(AUTHOR, ""), layout);
        List<EdeWarning> found = List.copyOf(warnings);
        warnings.clear();
        return new Read(new EdeDocument(h, points, found), rows.stream().mapToInt(Integer::intValue).toArray());
    }

    private void missingLabels(Map<String, String> header) throws EdeFormatException {
        for (Map.Entry<String, String> label : LABELS.entrySet()) {
            if (!header.containsKey(label.getKey())) {
                report(EdeFile.EDE, 0, 0, "no " + label.getValue() + " row in the header");
            }
        }
    }

    private EdePoint point(List<String> f, EdeLayout layout) throws EdeFormatException {
        int device = required(f, 1, EdePoint.MAX_INSTANCE);
        int type = required(f, 3, (int) ObjectType.MAX_VALUE);
        int instance = required(f, 4, EdePoint.MAX_INSTANCE);
        String keyName = field(f, 0);
        String objectName = field(f, 2);
        if (keyName.isBlank()) {
            report(EdeFile.EDE, lines.row(), 1, "keyname is empty");
        }
        if (objectName.isBlank()) {
            report(EdeFile.EDE, lines.row(), 3, "object-name is empty");
        }
        OptionalInt notificationClass = layout.hasNotificationClass()
                ? integer(f, 16, EdePoint.MAX_NOTIFICATION_CLASS) : OptionalInt.empty();
        return new EdePoint(keyName, device, objectName, new ObjectIdentifier(ObjectType.of(type), instance),
                Optional.of(field(f, 5)), decimal(f, 6), decimal(f, 7), decimal(f, 8), flag(f, 9), flag(f, 10),
                decimal(f, 11), decimal(f, 12), integer(f, 13, Integer.MAX_VALUE),
                integer(f, 14, EdePoint.MAX_UNIT_CODE), Optional.of(field(f, 15)), notificationClass);
    }

    // ------------------------------------------------------------------------------------------------- other files

    private List<EdeStateText> stateTexts(InputStream in) throws IOException, EdeFormatException {
        lines = new EdeLines(in, options, EdeFile.STATE_TEXTS);
        List<EdeStateText> rows = new ArrayList<>();
        Map<Integer, Integer> seen = new HashMap<>();
        for (List<String> fields = lines.next(); fields != null; fields = lines.next()) {
            if (rows.isEmpty() && isHeaderRow(fields)) {
                continue;
            }
            int reference = required(fields, 0, Integer.MAX_VALUE);
            Integer before = seen.putIfAbsent(reference, lines.row());
            if (before != null) {
                throw lines.failure("same reference as row " + before, 1);
            }
            rows.add(new EdeStateText(reference, fields.subList(1, fields.size())));
        }
        return rows;
    }

    private List<EdeCodeText> codes(InputStream in, EdeFile file, int max) throws IOException, EdeFormatException {
        lines = new EdeLines(in, options, file);
        List<EdeCodeText> rows = new ArrayList<>();
        Map<Integer, Integer> seen = new HashMap<>();
        for (List<String> fields = lines.next(); fields != null; fields = lines.next()) {
            if (rows.isEmpty() && isHeaderRow(fields)) {
                continue;
            }
            int code = required(fields, 0, max);
            Integer before = seen.putIfAbsent(code, lines.row());
            if (before != null) {
                throw lines.failure("same code as row " + before, 1);
            }
            rows.add(new EdeCodeText(code, field(fields, 1)));
        }
        return rows;
    }

    /**
     * Whether a row of a state-text, unit or object-type file, before its first data row, repeats a header row of the
     * EDE file: some tools write the five labelled rows at the top of every file of the set.
     */
    private static boolean isHeaderRow(List<String> fields) {
        return LABELS.containsKey(normalise(fields.get(0)));
    }

    // ------------------------------------------------------------------------------------------------- fields

    /** A warning, or a refusal when the reading is strict. */
    private void report(EdeFile file, int row, int column, String reason) throws EdeFormatException {
        if (options.strict()) {
            throw new EdeFormatException(file, reason, row, column);
        }
        warnings.add(new EdeWarning(file, row, column, reason));
    }

    private static String field(List<String> fields, int index) {
        return index < fields.size() ? fields.get(index) : "";
    }

    private int required(List<String> fields, int index, int max) throws EdeFormatException {
        OptionalInt value = integer(fields, index, max);
        if (value.isEmpty()) {
            throw lines.failure("required number is missing", index + 1);
        }
        return value.getAsInt();
    }

    private OptionalInt integer(List<String> fields, int index, int max) throws EdeFormatException {
        String text = field(fields, index).strip();
        if (text.isEmpty()) {
            return OptionalInt.empty();
        }
        if (!INTEGER.matcher(text).matches() || Long.parseLong(text) > max) {
            throw lines.failure("not a whole number in 0.." + max, index + 1);
        }
        return OptionalInt.of(Integer.parseInt(text));
    }

    private Optional<Double> decimal(List<String> fields, int index) throws EdeFormatException {
        // The decimal mark is normalised first: what is checked is what is parsed.
        String text = field(fields, index).strip().replace(',', '.');
        if (text.isEmpty()) {
            return Optional.empty();
        }
        if (isDecimal(text)) {
            double value = Double.parseDouble(text);
            if (Double.isFinite(value)) {
                return Optional.of(value);
            }
        }
        throw lines.failure("not a finite decimal number", index + 1);
    }

    /** ASCII sign, digits, point and exponent only: no name, hexadecimal form or type suffix. */
    private static boolean isDecimal(String text) {
        if (text.length() > MAX_NUMBER_LENGTH
                || !text.chars().allMatch(c -> DECIMAL_CHARACTERS.indexOf(c) >= 0)) {
            return false;
        }
        try {
            new BigDecimal(text);
            return true;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    private Optional<Boolean> flag(List<String> fields, int index) throws EdeFormatException {
        return switch (field(fields, index).strip()) {
            case "Y" -> Optional.of(true);
            case "N" -> Optional.of(false);
            case "" -> Optional.empty();
            default -> {
                report(EdeFile.EDE, lines.row(), index + 1, "flag is not Y or N: read as empty");
                yield Optional.empty();
            }
        };
    }
}
