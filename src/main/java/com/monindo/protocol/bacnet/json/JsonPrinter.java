package com.monindo.protocol.bacnet.json;

import java.util.HexFormat;
import java.util.Map;

/** Writes a JSON value without white space. It refuses a nesting that the default reader would refuse. */
final class JsonPrinter {

    private final StringBuilder out = new StringBuilder();

    private JsonPrinter() {
    }

    static String print(Json value) {
        JsonPrinter printer = new JsonPrinter();
        printer.value(value, 0);
        return printer.out.toString();
    }

    static IllegalArgumentException tooDeep() {
        return new IllegalArgumentException("the value nests deeper than " + JsonLimits.DEFAULT.maxDepth()
                + " JSON levels");
    }

    private void value(Json value, int depth) {
        switch (value) {
            case Json.Obj o -> {
                open('{', depth);
                String separator = "";
                for (Map.Entry<String, Json> member : o.members().entrySet()) {
                    out.append(separator);
                    string(member.getKey());
                    out.append(':');
                    value(member.getValue(), depth + 1);
                    separator = ",";
                }
                out.append('}');
            }
            case Json.Arr a -> {
                open('[', depth);
                String separator = "";
                for (Json element : a.elements()) {
                    out.append(separator);
                    value(element, depth + 1);
                    separator = ",";
                }
                out.append(']');
            }
            case Json.Str s -> string(s.value());
            case Json.Num n -> out.append(n.literal());
            case Json.Bool b -> out.append(b.value());
            case Json.Nul n -> out.append("null");
        }
    }

    private void open(char bracket, int depth) {
        if (depth >= JsonLimits.DEFAULT.maxDepth()) {
            throw tooDeep();
        }
        out.append(bracket);
    }

    private void string(String s) {
        out.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\b' -> out.append("\\b");
                case '\f' -> out.append("\\f");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                default -> {
                    if (c < 0x20) {
                        out.append("\\u").append(HexFormat.of().toHexDigits(c));
                    } else {
                        out.append(c);
                    }
                }
            }
        }
        out.append('"');
    }
}
