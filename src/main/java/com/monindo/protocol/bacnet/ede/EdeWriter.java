package com.monindo.protocol.bacnet.ede;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;

/** One write of one document. Every text goes through {@link #text}: it often comes from a device. */
final class EdeWriter {

    /** First characters of a formula, the full-width forms and the quote that opens a quoted cell included. */
    private static final String FORMULA_STARTS = "=+-@\"＝＋－＠";

    private static final List<String> TITLES = List.of("keyname", "device instance", "object name", "object type",
            "object instance", "description", "present value default", "present value minimum",
            "present value maximum", "commandable", "supports COV", "high limit", "low limit",
            "state text reference", "unit code", "vendor address", "notification class");

    private final Appendable out;
    private final Ede.Formulas formulas;

    EdeWriter(Appendable out, Ede.Formulas formulas) {
        this.out = out;
        this.formulas = formulas;
    }

    void write(EdeDocument document) throws IOException {
        EdeHeader h = document.header();
        boolean withClass = h.layoutVersion() >= EdeHeader.NOTIFICATION_CLASS_LAYOUT;
        line(List.of("BACnet engineering data exchange"));
        line(List.of("PROJECT_NAME", text(h.projectName())));
        line(List.of("VERSION_OF_REFERENCEFILE", text(h.referenceVersion())));
        line(List.of("TIMESTAMP_OF_LAST_CHANGE", text(h.lastChanged())));
        line(List.of("AUTHOR_OF_LAST_CHANGE", text(h.author())));
        line(List.of("VERSION_OF_LAYOUT", Integer.toString(h.layoutVersion())));
        line(List.of("", ""));
        line(withClass ? TITLES : TITLES.subList(0, TITLES.size() - 1));
        for (EdePoint p : document.points()) {
            List<String> fields = new ArrayList<>(TITLES.size());
            fields.add(text(p.keyName()));
            fields.add(Integer.toString(p.deviceInstance()));
            fields.add(text(p.objectName()));
            fields.add(Long.toString(p.object().type().value()));
            fields.add(Integer.toString(p.object().instance()));
            fields.add(text(p.description().orElse("")));
            fields.add(number(p.presentValueDefault()));
            fields.add(number(p.minPresentValue()));
            fields.add(number(p.maxPresentValue()));
            fields.add(flag(p.commandable()));
            fields.add(flag(p.supportsCov()));
            fields.add(number(p.highLimit()));
            fields.add(number(p.lowLimit()));
            fields.add(text(p.stateTextReference().orElse("")));
            fields.add(number(p.unitCode()));
            fields.add(text(p.vendorAddress().orElse("")));
            if (withClass) {
                fields.add(number(p.notificationClass()));
            }
            line(fields);
        }
    }

    private void line(List<String> fields) throws IOException {
        out.append(String.join(";", fields)).append("\r\n");
    }

    private String text(String value) {
        StringBuilder safe = new StringBuilder(value.length() + 1);
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == ';') {
                safe.append(',');
            } else if (Character.isISOControl(c) || c == ' ' || c == ' ') {
                safe.append(' ');
            } else {
                safe.append(c);
            }
        }
        if (formulas == Ede.Formulas.NEUTRALISE && startsLikeAFormula(safe)) {
            safe.insert(0, '\'');
        }
        return safe.toString();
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
