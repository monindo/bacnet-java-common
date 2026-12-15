package com.monindo.protocol.bacnet.codec;

import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.RejectReason;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/**
 * Encodes and decodes {@link BACnetValue}s (clause 20.2). Decoding is iterative with an explicit stack, so nesting
 * depth is bounded by {@link DecodeLimits#maxDepth()} and never by the Java stack.
 */
public final class ValueCodec {

    private ValueCodec() {
    }

    // ---- decoding ---------------------------------------------------------------------------------------------

    /** Decodes the content of an application-tagged primitive whose header {@code tag} was just read. */
    public static BACnetValue decodeApplication(Tag tag, ByteReader r) throws DecodeException {
        if (tag.context() || !tag.isPrimitive()) {
            throw new DecodeException(RejectReason.INVALID_TAG, "not an application primitive");
        }
        int len = tag.length();
        return switch (tag.number()) {
            case Tag.NULL -> {
                expectLength(len, 0, "null");
                yield BACnetValue.Null.INSTANCE;
            }
            case Tag.BOOLEAN -> new BACnetValue.Bool(tag.lvt() == 1);
            case Tag.UNSIGNED -> new BACnetValue.Unsigned(integer(r, len, false));
            case Tag.SIGNED -> new BACnetValue.Signed(integer(r, len, true));
            case Tag.REAL -> {
                expectLength(len, 4, "real");
                yield new BACnetValue.Real(Float.intBitsToFloat((int) r.u32()));
            }
            case Tag.DOUBLE -> {
                expectLength(len, 8, "double");
                yield new BACnetValue.DoubleValue(Double.longBitsToDouble(r.signedBigEndian(8)));
            }
            case Tag.OCTET_STRING -> new BACnetValue.OctetString(r.bytes(len));
            case Tag.CHARACTER_STRING -> characterString(r, len);
            case Tag.BIT_STRING -> bitString(r, len);
            case Tag.ENUMERATED -> new BACnetValue.Enumerated(integer(r, len, false));
            case Tag.DATE -> date(r, len);
            case Tag.TIME -> time(r, len);
            case Tag.OBJECT_IDENTIFIER -> {
                expectLength(len, 4, "object identifier");
                yield new BACnetValue.ObjectId(ObjectIdentifier.fromEncoded((int) r.u32()));
            }
            default -> throw new DecodeException(RejectReason.INVALID_TAG, "reserved application tag " + tag.number());
        };
    }

    /** An Unsigned or Enumerated of 1..8 octets ({@code signed}: two's complement). */
    static long integer(ByteReader r, int len, boolean signed) throws DecodeException {
        if (len < 1 || len > 8) {
            throw new DecodeException(RejectReason.INVALID_PARAMETER_DATA_TYPE, "integer of " + len + " octets");
        }
        return signed ? r.signedBigEndian(len) : r.unsignedBigEndian(len);
    }

    private static void expectLength(int len, int expected, String what) throws DecodeException {
        if (len != expected) {
            throw new DecodeException(RejectReason.INVALID_PARAMETER_DATA_TYPE,
                    what + " with " + len + " octets (expected " + expected + ")");
        }
    }

    private static BACnetValue characterString(ByteReader r, int len) throws DecodeException {
        if (len < 1) {
            throw new DecodeException(RejectReason.INVALID_PARAMETER_DATA_TYPE, "character string without charset octet");
        }
        int charset = r.u8();
        return BACnetValue.CharacterString.fromEncoded(charset, r.bytes(len - 1L));
    }

    private static BACnetValue bitString(ByteReader r, int len) throws DecodeException {
        if (len < 1) {
            throw new DecodeException(RejectReason.INVALID_PARAMETER_DATA_TYPE, "bit string without unused-bits octet");
        }
        int unused = r.u8();
        int dataLen = len - 1;
        if (unused > 7 || (unused > 0 && dataLen == 0)) {
            throw new DecodeException(RejectReason.INVALID_PARAMETER_DATA_TYPE, "bit string unused-bit count " + unused);
        }
        byte[] data = r.bytes(dataLen);
        boolean[] bits = new boolean[dataLen * 8 - unused];
        for (int i = 0; i < bits.length; i++) {
            bits[i] = (data[i >>> 3] & (0x80 >>> (i & 7))) != 0;
        }
        return new BACnetValue.BitString(bits);
    }

    private static BACnetValue date(ByteReader r, int len) throws DecodeException {
        expectLength(len, 4, "date");
        int year = r.u8();
        int month = r.u8();
        int day = r.u8();
        int dow = r.u8();
        try {
            return new BACnetValue.Date(year == 0xFF ? -1 : 1900 + year, field(month), field(day), field(dow));
        } catch (IllegalArgumentException e) {
            throw new DecodeException(RejectReason.PARAMETER_OUT_OF_RANGE, "date field out of range");
        }
    }

    private static BACnetValue time(ByteReader r, int len) throws DecodeException {
        expectLength(len, 4, "time");
        int h = r.u8();
        int m = r.u8();
        int s = r.u8();
        int c = r.u8();
        try {
            return new BACnetValue.Time(field(h), field(m), field(s), field(c));
        } catch (IllegalArgumentException e) {
            throw new DecodeException(RejectReason.PARAMETER_OUT_OF_RANGE, "time field out of range");
        }
    }

    private static int field(int raw) {
        return raw == 0xFF ? -1 : raw;
    }

    /** Decodes every value up to the end of {@code r}; every opening tag must be closed. */
    public static List<BACnetValue> decodeAll(ByteReader r, DecodeLimits limits) throws DecodeException {
        return decode(r, -1, limits);
    }

    /**
     * Decodes values up to and including the closing tag {@code closingTag}, whose opening tag was already read.
     * The enclosing opening tag counts as one level of nesting.
     */
    public static List<BACnetValue> decodeUntilClosing(ByteReader r, int closingTag, DecodeLimits limits)
            throws DecodeException {
        return decode(r, closingTag, limits);
    }

    private record Frame(int tagNumber, List<BACnetValue> values) {
    }

    private static List<BACnetValue> decode(ByteReader r, int closingTag, DecodeLimits limits) throws DecodeException {
        Deque<Frame> stack = new ArrayDeque<>();
        Frame root = new Frame(closingTag, new ArrayList<>());
        stack.push(root);
        int baseDepth = closingTag >= 0 ? 1 : 0;
        int count = 0;
        while (true) {
            if (!r.hasRemaining()) {
                if (closingTag < 0 && stack.size() == 1) {
                    return root.values();
                }
                throw new DecodeException(RejectReason.MISSING_REQUIRED_PARAMETER,
                        "missing closing tag " + stack.peek().tagNumber());
            }
            Tag tag = TagCodec.read(r);
            Frame top = stack.peek();
            switch (tag.kind()) {
                case OPENING -> {
                    int depth = baseDepth + stack.size();
                    if (depth > limits.maxDepth()) {
                        throw new DecodeException(RejectReason.BUFFER_OVERFLOW,
                                "nesting deeper than " + limits.maxDepth());
                    }
                    stack.push(new Frame(tag.number(), new ArrayList<>()));
                }
                case CLOSING -> {
                    if (top == root) {
                        if (tag.number() == closingTag) {
                            return root.values();
                        }
                        throw new DecodeException(RejectReason.INVALID_TAG, "unbalanced closing tag " + tag.number());
                    }
                    if (tag.number() != top.tagNumber()) {
                        throw new DecodeException(RejectReason.INVALID_TAG,
                                "closing tag " + tag.number() + " does not match opening tag " + top.tagNumber());
                    }
                    stack.pop();
                    stack.peek().values().add(new BACnetValue.Constructed(top.tagNumber(), top.values()));
                    count++;
                }
                case PRIMITIVE -> {
                    BACnetValue v = tag.context()
                            ? new BACnetValue.Context(tag.number(), r.bytes(tag.length()))
                            : decodeApplication(tag, r);
                    top.values().add(v);
                    count++;
                }
            }
            if (count > limits.maxValues()) {
                throw new DecodeException(RejectReason.BUFFER_OVERFLOW, "more than " + limits.maxValues() + " values");
            }
        }
    }

    // ---- encoding ---------------------------------------------------------------------------------------------

    /**
     * Encodes a value: application primitives with their application tag, {@link BACnetValue.Context} and
     * {@link BACnetValue.Constructed} as context-tagged data, {@link BACnetValue.ValueList} as its elements in order.
     */
    public static void encode(ByteWriter w, BACnetValue value) {
        switch (value) {
            case BACnetValue.Null n -> TagCodec.write(w, Tag.NULL, false, 0);
            case BACnetValue.Bool b -> w.u8((Tag.BOOLEAN << 4) | (b.value() ? 1 : 0));
            case BACnetValue.Unsigned u -> writeUnsigned(w, Tag.UNSIGNED, false, u.value());
            case BACnetValue.Signed s -> writeSigned(w, Tag.SIGNED, false, s.value());
            case BACnetValue.Real f -> {
                TagCodec.write(w, Tag.REAL, false, 4);
                w.u32(Integer.toUnsignedLong(Float.floatToRawIntBits(f.value())));
            }
            case BACnetValue.DoubleValue d -> {
                TagCodec.write(w, Tag.DOUBLE, false, 8);
                w.bigEndian(Double.doubleToRawLongBits(d.value()), 8);
            }
            case BACnetValue.OctetString o -> {
                byte[] b = o.octets();
                TagCodec.write(w, Tag.OCTET_STRING, false, b.length);
                w.bytes(b);
            }
            case BACnetValue.CharacterString c -> writeCharacterString(w, Tag.CHARACTER_STRING, false, c);
            case BACnetValue.BitString b -> writeBitString(w, b);
            case BACnetValue.Enumerated e -> writeUnsigned(w, Tag.ENUMERATED, false, e.value());
            case BACnetValue.Date d -> {
                TagCodec.write(w, Tag.DATE, false, 4);
                w.u8(d.year() < 0 ? 0xFF : d.year() - 1900).u8(raw(d.month())).u8(raw(d.day())).u8(raw(d.dayOfWeek()));
            }
            case BACnetValue.Time t -> {
                TagCodec.write(w, Tag.TIME, false, 4);
                w.u8(raw(t.hour())).u8(raw(t.minute())).u8(raw(t.second())).u8(raw(t.hundredths()));
            }
            case BACnetValue.ObjectId o -> {
                TagCodec.write(w, Tag.OBJECT_IDENTIFIER, false, 4);
                w.u32(Integer.toUnsignedLong(o.value().encoded()));
            }
            case BACnetValue.Context c -> {
                byte[] b = c.content();
                TagCodec.write(w, c.tagNumber(), true, b.length);
                w.bytes(b);
            }
            case BACnetValue.Constructed c -> {
                TagCodec.writeOpening(w, c.tagNumber());
                for (BACnetValue v : c.values()) {
                    encode(w, v);
                }
                TagCodec.writeClosing(w, c.tagNumber());
            }
            case BACnetValue.ValueList l -> {
                for (BACnetValue v : l.values()) {
                    encode(w, v);
                }
            }
        }
    }

    private static int raw(int field) {
        return field < 0 ? 0xFF : field;
    }

    /** Octets of the minimal unsigned encoding (1..8). */
    static int unsignedLength(long v) {
        return Math.max(1, (64 - Long.numberOfLeadingZeros(v) + 7) / 8);
    }

    /** Octets of the minimal two's-complement encoding (1..8). */
    static int signedLength(long v) {
        for (int n = 1; n < 8; n++) {
            long min = -(1L << (8 * n - 1));
            long max = (1L << (8 * n - 1)) - 1;
            if (v >= min && v <= max) {
                return n;
            }
        }
        return 8;
    }

    /** An unsigned (or enumerated) value with the given tag, minimal length. */
    public static void writeUnsigned(ByteWriter w, int tagNumber, boolean context, long value) {
        int n = unsignedLength(value);
        TagCodec.write(w, tagNumber, context, n);
        w.bigEndian(value, n);
    }

    public static void writeContextUnsigned(ByteWriter w, int tagNumber, long value) {
        writeUnsigned(w, tagNumber, true, value);
    }

    public static void writeContextObjectId(ByteWriter w, int tagNumber, ObjectIdentifier oid) {
        TagCodec.write(w, tagNumber, true, 4);
        w.u32(Integer.toUnsignedLong(oid.encoded()));
    }

    /** A context-tagged BOOLEAN: one content octet, unlike the application form. */
    public static void writeContextBoolean(ByteWriter w, int tagNumber, boolean value) {
        TagCodec.write(w, tagNumber, true, 1);
        w.u8(value ? 1 : 0);
    }

    /** A signed INTEGER with the given tag, minimal two's-complement length. */
    public static void writeSigned(ByteWriter w, int tagNumber, boolean context, long value) {
        int n = signedLength(value);
        TagCodec.write(w, tagNumber, context, n);
        w.bigEndian(value, n);
    }

    /** A Time with a context tag (for example the {@code [0] time} choice of a BACnetTimeStamp). */
    public static void writeContextTime(ByteWriter w, int tagNumber, BACnetValue.Time t) {
        TagCodec.write(w, tagNumber, true, 4);
        w.u8(raw(t.hour())).u8(raw(t.minute())).u8(raw(t.second())).u8(raw(t.hundredths()));
    }

    public static void writeContextReal(ByteWriter w, int tagNumber, float value) {
        TagCodec.write(w, tagNumber, true, 4);
        w.u32(Integer.toUnsignedLong(Float.floatToRawIntBits(value)));
    }

    public static void writeCharacterString(ByteWriter w, int tagNumber, boolean context,
                                            BACnetValue.CharacterString c) {
        byte[] b = c.encoded();
        TagCodec.write(w, tagNumber, context, Math.addExact(b.length, 1));
        w.u8(c.charset()).bytes(b);
    }

    private static void writeBitString(ByteWriter w, BACnetValue.BitString b) {
        writeBitString(w, Tag.BIT_STRING, false, b);
    }

    /** A BIT STRING with the given tag (application {@link Tag#BIT_STRING} or a context tag). */
    public static void writeBitString(ByteWriter w, int tagNumber, boolean context, BACnetValue.BitString b) {
        int n = b.length();
        int dataLen = (n + 7) / 8;
        int unused = dataLen * 8 - n;
        TagCodec.write(w, tagNumber, context, dataLen + 1);
        w.u8(unused);
        boolean[] bits = b.bits();
        for (int octet = 0; octet < dataLen; octet++) {
            int v = 0;
            for (int i = 0; i < 8; i++) {
                int idx = octet * 8 + i;
                if (idx < n && bits[idx]) {
                    v |= 0x80 >>> i;
                }
            }
            w.u8(v);
        }
    }
}
