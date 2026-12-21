package com.monindo.protocol.bacnet.ede;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;

/** Writes the files of a set. Every text goes through {@link #text}: it often comes from a device. */
final class EdeWriter {

    /** First characters of a formula, the full-width forms and the quote that opens a quoted cell included. */
    private static final String FORMULA_STARTS = "=+-@\"＝＋－＠";
    private static final String TITLE = "# BACnet engineering data exchange (EDE) layout 2.3";

    /** The column titles of layout 2.3, as the description names the columns. */
    private static final List<String> TITLES = List.of("keyname", "device obj.-instance", "object-name",
            "object-type", "object-instance", "description", "present-value-default", "min-present-value",
            "max-present-value", "settable", "supports COV", "hi-limit", "low-limit", "state-text-reference",
            "unit-code", "vendor-specific-address", "notification-class");
    private static final int MANDATORY_COLUMNS = 5;
    private static final int STATE_TEXT_COLUMNS = 3;

    private final Appendable out;
    private final EdeWriteOptions options;
    private final char separator;

    EdeWriter(Appendable out, EdeWriteOptions options) {
        this.out = out;
        this.options = options;
        this.separator = options.separator();
    }

    void document(EdeDocument document) throws IOException {
        int width = TITLES.size();
        EdeHeader h = document.header();
        line(List.of(TITLE), width);
        line(List.of("PROJECT_NAME", text(h.projectName())), width);
        line(List.of("VERSION_OF_REFERENCEFILE", text(h.referenceVersion())), width);
        line(List.of("TIMESTAMP_OF_LAST_CHANGE", text(h.lastChanged())), width);
        line(List.of("AUTHOR_OF_LAST_CHANGE", text(h.author())), width);
        line(List.of("VERSION_OF_LAYOUT", EdeLayout.V2_3.text()), width);
        List<String> kinds = new ArrayList<>(Collections.nCopies(width, "optional"));
        for (int i = 0; i < MANDATORY_COLUMNS; i++) {
            kinds.set(i, "mandatory");
        }
        kinds.set(0, "#mandatory");
        line(kinds, width);
        List<String> titles = new ArrayList<>(TITLES);
        titles.set(0, "#" + titles.get(0));
        line(titles, width);
        for (EdePoint p : document.points()) {
            List<String> fields = new ArrayList<>(width);
            fields.add(keyName(p.keyName()));
            fields.add(Integer.toString(p.deviceInstance()));
            fields.add(text(p.objectName()));
            fields.add(Long.toString(p.object().type().value()));
            fields.add(Integer.toString(p.object().instance()));
            fields.add(text(p.description().orElse("")));
            fields.add(number(p.presentValueDefault()));
            fields.add(number(p.minPresentValue()));
            fields.add(number(p.maxPresentValue()));
            fields.add(flag(p.settable()));
            fields.add(flag(p.supportsCov()));
            fields.add(number(p.highLimit()));
            fields.add(number(p.lowLimit()));
            fields.add(number(p.stateTextReference()));
            fields.add(number(p.unitCode()));
            fields.add(text(p.vendorAddress().orElse("")));
            fields.add(number(p.notificationClass()));
            line(fields, width);
        }
    }

    void stateTexts(List<EdeStateText> rows) throws IOException {
        int width = STATE_TEXT_COLUMNS;
        for (EdeStateText row : rows) {
            width = Math.max(width, row.texts().size() + 1);
        }
        line(List.of("# BACnet engineering data exchange (EDE) state texts"), width);
        List<String> titles = new ArrayList<>(width);
        titles.add("#reference");
        titles.add("text 1 or inactive text");
        titles.add("text 2 or active text");
        for (int i = STATE_TEXT_COLUMNS; i < width; i++) {
            titles.add("text " + i);
        }
        line(titles, width);
        for (EdeStateText row : rows) {
            List<String> fields = new ArrayList<>(width);
            fields.add(Integer.toString(row.reference()));
            for (String t : row.texts()) {
                fields.add(text(t));
            }
            line(fields, width);
        }
    }

    void codes(EdeFile file, List<EdeCodeText> rows) throws IOException {
        boolean units = file == EdeFile.UNITS;
        line(List.of(units ? "# BACnet engineering data exchange (EDE) engineering units"
                : "# BACnet engineering data exchange (EDE) object types"), 2);
        line(List.of("#code", units ? "unit text" : "object type"), 2);
        for (EdeCodeText row : rows) {
            line(List.of(Integer.toString(row.code()), text(row.text())), 2);
        }
    }

    /** One line, padded with separators to {@code width} fields. */
    private void line(List<String> fields, int width) throws IOException {
        for (int i = 0; i < Math.max(width, fields.size()); i++) {
            if (i > 0) {
                out.append(separator);
            }
            if (i < fields.size()) {
                out.append(fields.get(i));
            }
        }
        out.append("\r\n");
    }

    /**
     * The first field of a data row: an apostrophe goes before a keyname that the reader would take for a comment, a
     * header label or a row of column titles.
     */
    private String keyName(String value) {
        String safe = text(value);
        String label = EdeReader.normalise(safe);
        boolean misread = (!safe.isBlank() && safe.strip().charAt(0) == '#') || label.equals(EdeReader.TITLES)
                || label.equals(EdeReader.PROJECT_NAME) || label.equals(EdeReader.REFERENCE_VERSION)
                || label.equals(EdeReader.LAST_CHANGE) || label.equals(EdeReader.AUTHOR)
                || label.equals(EdeReader.LAYOUT);
        return misread ? "'" + safe : safe;
    }

    private String text(String value) {
        StringBuilder safe = new StringBuilder(value.length() + 1);
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == separator) {
                safe.append(substitute(separator));
            } else if (Character.isISOControl(c) || c == '\u2028' || c == '\u2029') {
                safe.append(' ');
            } else {
                safe.append(c);
            }
        }
        if (options.formulas() == Ede.Formulas.NEUTRALISE && startsLikeAFormula(safe)) {
            safe.insert(0, '\'');
        }
        return safe.toString();
    }

    /** What a separator becomes inside a text. */
    static char substitute(char separator) {
        return switch (separator) {
            case ';' -> ',';
            case ',' -> ';';
            case '|' -> '/';
            default -> ' ';
        };
    }

    private static boolean startsLikeAFormula(CharSequence text) {
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (!Character.isSpaceChar(c)) {
                return FORMULA_STARTS.indexOf(c) >= 0;
            }
        }
        return false;
    }

    private static String number(Optional<Double> value) {
        return value.map(v -> {
            String s = Double.toString(v);
            return s.endsWith(".0") ? s.substring(0, s.length() - 2) : s;
        }).orElse("");
    }

    private static String number(OptionalInt value) {
        return value.isPresent() ? Integer.toString(value.getAsInt()) : "";
    }

    private static String flag(Optional<Boolean> value) {
        return value.map(v -> v ? "Y" : "N").orElse("");
    }
}
