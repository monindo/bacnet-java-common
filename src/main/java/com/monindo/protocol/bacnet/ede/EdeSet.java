package com.monindo.protocol.bacnet.ede;

import com.monindo.protocol.bacnet.ObjectType;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * A whole EDE set: the EDE file and its state-text, unit and object-type files. The record is immutable.
 *
 * {@snippet class=JavadocSnippetsTest region=ede-set}
 *
 * <p>The EDE file refers to the other files by number: a point names a row of the state-text file, a unit code and an
 * object type. {@linkplain #EdeSet(EdeDocument, List, List, List, List) The constructor} refuses a set whose references
 * do not agree. A set may list more rows and codes than its points use. {@link #of(EdeDocument, List)} fills the unit
 * and object-type files from the codes that the points use.
 *
 * <p>Equality includes the warnings: a set that the application builds has none, so a set that reads back equal to it
 * read back without a warning.
 *
 * @param document    the EDE file
 * @param stateTexts  the rows of the state-text file, each reference once. The record keeps an unmodifiable copy.
 * @param units       the rows of the unit file, codes 0 to 65535, each code once. The record keeps an unmodifiable copy.
 * @param objectTypes the rows of the object-type file, codes 0 to 1023, each code once. The record keeps an
 *                    unmodifiable copy.
 * @param warnings    what the reader reported about the four files, those of the EDE file included, in the order of
 *                    the files; empty for a set that the application builds. The record keeps an unmodifiable copy.
 */
public record EdeSet(EdeDocument document, List<EdeStateText> stateTexts, List<EdeCodeText> units,
                     List<EdeCodeText> objectTypes, List<EdeWarning> warnings) {

    /** The column of the state-text reference in a data row, counted from 1. */
    static final int REFERENCE_COLUMN = 14;

    /** Reports one fault of a set: the index of the point or row, the column from 1, a fixed reason. */
    @FunctionalInterface
    interface Fault<E extends Exception> {
        void at(int index, int column, String reason) throws E;
    }

    /**
     * Checks the references between the files, and copies the lists.
     *
     * @throws NullPointerException     if a component or an element of a list is {@code null}
     * @throws IllegalArgumentException if a state-text reference or a code is there twice in its file; if a code is
     *                                  out of the range of its file; if a point refers to a state-text row that the
     *                                  set does not have; if one row is used by a binary point (binary-input,
     *                                  binary-output, binary-value) and by a point of another type; or if a binary
     *                                  point refers to a row of more than two texts
     */
    public EdeSet {
        Objects.requireNonNull(document, "document");
        stateTexts = List.copyOf(stateTexts);
        units = List.copyOf(units);
        objectTypes = List.copyOf(objectTypes);
        warnings = List.copyOf(warnings);
        Fault<IllegalArgumentException> refuse = (index, column, reason) -> {
            throw new IllegalArgumentException(reason);
        };
        Map<Integer, EdeStateText> rows = new HashMap<>();
        for (EdeStateText row : stateTexts) {
            if (rows.putIfAbsent(row.reference(), row) != null) {
                throw new IllegalArgumentException("state-text reference " + row.reference() + " appears twice");
            }
        }
        codes(units, EdePoint.MAX_UNIT_CODE, "unit");
        codes(objectTypes, (int) ObjectType.MAX_VALUE, "object type");
        checkReferences(document.points(), rows, refuse);
    }

    /**
     * A set of this document and these state texts, with a unit file and an object-type file that list the codes
     * that the points use, in ascending order. The texts are the names of the standard, such as
     * {@code degrees-celsius} and {@code analog-input}; a code without a name has the text {@code proprietary-}<i>n</i>
     * in a proprietary range, else {@code unknown-}<i>n</i>.
     *
     * @param document   the EDE file
     * @param stateTexts the rows of the state-text file
     * @return the set, without warnings
     * @throws NullPointerException     if an argument or an element is {@code null}
     * @throws IllegalArgumentException as the constructor
     */
    public static EdeSet of(EdeDocument document, List<EdeStateText> stateTexts) {
        Set<Integer> unitCodes = new TreeSet<>();
        Map<Long, ObjectType> types = new TreeMap<>();
        for (EdePoint point : document.points()) {
            point.unitCode().ifPresent(unitCodes::add);
            types.putIfAbsent(point.object().type().value(), point.object().type());
        }
        List<EdeCodeText> units = new ArrayList<>(unitCodes.size());
        for (int code : unitCodes) {
            units.add(new EdeCodeText(code, unitText(code)));
        }
        List<EdeCodeText> objectTypes = new ArrayList<>(types.size());
        for (ObjectType type : types.values()) {
            objectTypes.add(new EdeCodeText((int) type.value(), type.name()));
        }
        return new EdeSet(document, stateTexts, units, objectTypes, List.of());
    }

    /**
     * The state texts of a point, from the row it refers to. For a binary-input, binary-output or binary-value object
     * the list has two texts: the Inactive_Text, then the Active_Text (an empty text when the row has fewer). For any
     * other object, text <i>n</i> is the text of state <i>n</i>, from 1.
     *
     * @param point a point, usually of this set
     * @return the texts, or empty if the point has no state-text reference, or this set has no row for it
     * @throws NullPointerException if {@code point} is {@code null}
     */
    public Optional<List<String>> stateTexts(EdePoint point) {
        if (point.stateTextReference().isEmpty()) {
            return Optional.empty();
        }
        int reference = point.stateTextReference().getAsInt();
        for (EdeStateText row : stateTexts) {
            if (row.reference() == reference) {
                if (!isBinary(point.object().type())) {
                    return Optional.of(row.texts());
                }
                List<String> texts = row.texts();
                return Optional.of(List.of(texts.isEmpty() ? "" : texts.get(0), texts.size() < 2 ? "" : texts.get(1)));
            }
        }
        return Optional.empty();
    }

    /**
     * This set with another header. The points, the other files and the warnings stay.
     *
     * @param header the new header
     * @return the copy
     * @throws NullPointerException if {@code header} is {@code null}
     */
    public EdeSet withHeader(EdeHeader header) {
        return new EdeSet(new EdeDocument(header, document.points(), document.warnings()), stateTexts, units,
                objectTypes, warnings);
    }

    /** Whether the state texts of an object of this type are an Inactive_Text and an Active_Text. */
    static boolean isBinary(ObjectType type) {
        return type.equals(ObjectType.BINARY_INPUT) || type.equals(ObjectType.BINARY_OUTPUT)
                || type.equals(ObjectType.BINARY_VALUE);
    }

    /** The text of a unit code in a unit file that the library writes. */
    static String unitText(int code) {
        String name = EdeUnits.name(code);
        if (name != null) {
            return name;
        }
        boolean standard = code <= 255 || (code >= 47_808 && code <= 49_999);
        return (standard ? "unknown-" : "proprietary-") + code;
    }

    /** Checks the state-text references of the points, in order; the first fault ends the check. */
    static <E extends Exception> void checkReferences(List<EdePoint> points, Map<Integer, EdeStateText> rows,
                                                      Fault<E> fault) throws E {
        Map<Integer, Boolean> binaryRows = new HashMap<>();
        for (int i = 0; i < points.size(); i++) {
            EdePoint point = points.get(i);
            if (point.stateTextReference().isEmpty()) {
                continue;
            }
            int reference = point.stateTextReference().getAsInt();
            EdeStateText row = rows.get(reference);
            if (row == null) {
                fault.at(i, REFERENCE_COLUMN, "state-text reference without a row in the state-text file");
                continue;
            }
            boolean binary = isBinary(point.object().type());
            Boolean before = binaryRows.putIfAbsent(reference, binary);
            if (before != null && before != binary) {
                fault.at(i, REFERENCE_COLUMN, "a state-text row is used by binary and by multi-state points");
            }
            if (binary && row.texts().size() > 2) {
                fault.at(i, REFERENCE_COLUMN, "a binary point refers to a state-text row of more than two texts");
            }
        }
    }

    private static void codes(List<EdeCodeText> codes, int max, String name) {
        Set<Integer> seen = new HashSet<>();
        for (EdeCodeText code : codes) {
            if (code.code() > max) {
                throw new IllegalArgumentException(name + " code out of range 0.." + max + ": " + code.code());
            }
            if (!seen.add(code.code())) {
                throw new IllegalArgumentException(name + " code " + code.code() + " appears twice");
            }
        }
    }
}
