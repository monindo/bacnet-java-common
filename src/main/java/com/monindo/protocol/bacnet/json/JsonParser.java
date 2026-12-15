package com.monindo.protocol.bacnet.json;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * A strict, bounded reader of RFC 8259 JSON: no duplicate member, no lone surrogate, nothing after the value. It
 * recurses at most {@link JsonLimits#maxDepth()} deep.
 */
final class JsonParser {

    static final int MAX_NUMBER_LENGTH = 64;

    private final String text;
    private final JsonLimits limits;
    private int pos;
    private int nodes;

    private JsonParser(String text, JsonLimits limits) {
        this.text = text;
        this.limits = limits;
    }

    static Json parse(String text, JsonLimits limits) throws JsonFormatException {
        if (text.length() > limits.maxChars()) {
            throw new JsonFormatException("document longer than " + limits.maxChars() + " characters", 0);
        }
        JsonParser parser = new JsonParser(text, limits);
        parser.skipWhitespace();
        Json value = parser.value(0);
        parser.skipWhitespace();
        if (parser.pos != text.length()) {
            throw parser.error("content after the value");
        }
        return value;
    }

    private Json value(int depth) throws JsonFormatException {
        if (++nodes > limits.maxNodes()) {
            throw error("more than " + limits.maxNodes() + " values");
        }
        int start = pos;
        return switch (peek()) {
            case '{' -> object(depth + 1);
            case '[' -> array(depth + 1);
            case '"' -> new Json.Str(string(), start);
            case 't' -> {
                literal("true");
                yield new Json.Bool(true, start);
            }
            case 'f' -> {
                literal("false");
                yield new Json.Bool(false, start);
            }
            case 'n' -> {
                literal("null");
                yield new Json.Nul(start);
            }
            default -> number();
        };
    }

    private Json object(int depth) throws JsonFormatException {
        checkDepth(depth);
        int start = pos++;
        Map<String, Json> members = new LinkedHashMap<>();
        skipWhitespace();
        if (peek() == '}') {
            pos++;
            return new Json.Obj(members, start);
        }
        while (true) {
            skipWhitespace();
            if (peek() != '"') {
                throw error("member name expected");
            }
            int at = pos;
            String name = string();
            skipWhitespace();
            if (next() != ':') {
                throw error("':' expected");
            }
            skipWhitespace();
            if (members.put(name, value(depth)) != null) {
                throw new JsonFormatException("duplicate member", at);
            }
            skipWhitespace();
            char c = next();
            if (c == '}') {
                return new Json.Obj(members, start);
            }
            if (c != ',') {
                throw error("',' or '}' expected");
            }
        }
    }

    private Json array(int depth) throws JsonFormatException {
        checkDepth(depth);
        int start = pos++;
        List<Json> elements = new ArrayList<>();
        skipWhitespace();
        if (peek() == ']') {
            pos++;
            return new Json.Arr(elements, start);
        }
        while (true) {
            skipWhitespace();
            elements.add(value(depth));
            skipWhitespace();
            char c = next();
            if (c == ']') {
                return new Json.Arr(elements, start);
            }
            if (c != ',') {
                throw error("',' or ']' expected");
            }
        }
    }

    private void checkDepth(int depth) throws JsonFormatException {
        if (depth > limits.maxDepth()) {
            throw error("nesting deeper than " + limits.maxDepth());
        }
    }

    private String string() throws JsonFormatException {
        int start = pos++;
        StringBuilder sb = new StringBuilder();
        while (true) {
            char c = next();
            if (c == '"') {
                break;
            }
            if (c < 0x20) {
                throw error("control character in a string");
            }
            if (sb.length() >= limits.maxStringLength()) {
                throw error("string longer than " + limits.maxStringLength() + " characters");
            }
            sb.append(c == '\\' ? escape() : c);
        }
        String value = sb.toString();
        if (!wellFormed(value)) {
            throw new JsonFormatException("lone surrogate in a string", start);
        }
        return value;
    }

    private char escape() throws JsonFormatException {
        return switch (next()) {
            case '"' -> '"';
            case '\\' -> '\\';
            case '/' -> '/';
            case 'b' -> '\b';
            case 'f' -> '\f';
            case 'n' -> '\n';
            case 'r' -> '\r';
            case 't' -> '\t';
            case 'u' -> (char) (hexDigit() << 12 | hexDigit() << 8 | hexDigit() << 4 | hexDigit());
            default -> throw error("unknown escape");
        };
    }

    private int hexDigit() throws JsonFormatException {
        char c = next();
        if (c >= '0' && c <= '9') {
            return c - '0';
        }
        if (c >= 'a' && c <= 'f') {
            return c - 'a' + 10;
        }
        if (c >= 'A' && c <= 'F') {
            return c - 'A' + 10;
        }
        throw error("hexadecimal digit expected");
    }

    static boolean wellFormed(String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (Character.isHighSurrogate(c)) {
                if (i + 1 >= s.length() || !Character.isLowSurrogate(s.charAt(i + 1))) {
                    return false;
                }
                i++;
            } else if (Character.isLowSurrogate(c)) {
                return false;
            }
        }
        return true;
    }

    private Json number() throws JsonFormatException {
        int start = pos;
        skip('-');
        if (!skip('0') && digits() == 0) {
            throw error("value expected");
        }
        if (skip('.') && digits() == 0) {
            throw error("digit expected");
        }
        if (skip('e') || skip('E')) {
            if (!skip('+')) {
                skip('-');
            }
            if (digits() == 0) {
                throw error("digit expected");
            }
        }
        if (pos - start > MAX_NUMBER_LENGTH) {
            throw new JsonFormatException("number longer than " + MAX_NUMBER_LENGTH + " characters", start);
        }
        return new Json.Num(text.substring(start, pos), start);
    }

    /** Skips digits, at most one more than a number may have. */
    private int digits() {
        int start = pos;
        while (pos < text.length() && pos - start <= MAX_NUMBER_LENGTH && text.charAt(pos) >= '0'
                && text.charAt(pos) <= '9') {
            pos++;
        }
        return pos - start;
    }

    private boolean skip(char c) {
        if (pos < text.length() && text.charAt(pos) == c) {
            pos++;
            return true;
        }
        return false;
    }

    private void literal(String word) throws JsonFormatException {
        if (!text.startsWith(word, pos)) {
            throw error("value expected");
        }
        pos += word.length();
    }

    private void skipWhitespace() {
        while (pos < text.length()) {
            char c = text.charAt(pos);
            if (c != ' ' && c != '\n' && c != '\r' && c != '\t') {
                return;
            }
            pos++;
        }
    }

    private char peek() throws JsonFormatException {
        if (pos >= text.length()) {
            throw error("unexpected end");
        }
        return text.charAt(pos);
    }

    private char next() throws JsonFormatException {
        char c = peek();
        pos++;
        return c;
    }

    private JsonFormatException error(String reason) {
        return new JsonFormatException(reason, pos);
    }
}
