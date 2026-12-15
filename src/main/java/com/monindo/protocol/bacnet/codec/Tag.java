package com.monindo.protocol.bacnet.codec;

/**
 * A decoded tag header (clause 20.2.1). For a primitive tag, {@link #length()} content octets follow and have been
 * checked to be present. An application BOOLEAN has length 0 and its value in {@link #lvt()}.
 *
 * @param number  tag number 0..254
 * @param context {@code true} for a context-specific tag, {@code false} for an application tag
 * @param kind    primitive, opening or closing
 * @param length  content length (0 for opening and closing tags)
 * @param lvt     the raw length/value/type field
 */
public record Tag(int number, boolean context, Kind kind, int length, int lvt) {

    /** Shape of a tag. */
    public enum Kind {
        PRIMITIVE, OPENING, CLOSING
    }

    /** Application tag numbers (datatypes). */
    public static final int NULL = 0;
    public static final int BOOLEAN = 1;
    public static final int UNSIGNED = 2;
    public static final int SIGNED = 3;
    public static final int REAL = 4;
    public static final int DOUBLE = 5;
    public static final int OCTET_STRING = 6;
    public static final int CHARACTER_STRING = 7;
    public static final int BIT_STRING = 8;
    public static final int ENUMERATED = 9;
    public static final int DATE = 10;
    public static final int TIME = 11;
    public static final int OBJECT_IDENTIFIER = 12;

    public boolean isPrimitive() {
        return kind == Kind.PRIMITIVE;
    }

    public boolean isOpening(int n) {
        return kind == Kind.OPENING && number == n;
    }

    public boolean isClosing(int n) {
        return kind == Kind.CLOSING && number == n;
    }

    public boolean isContextPrimitive(int n) {
        return kind == Kind.PRIMITIVE && context && number == n;
    }

    public boolean isApplication(int datatype) {
        return kind == Kind.PRIMITIVE && !context && number == datatype;
    }
}
