package com.monindo.protocol.bacnet.codec;

import com.monindo.protocol.bacnet.RejectReason;

/** Reads and writes tag headers. Lengths are checked against the remaining input before they are returned. */
public final class TagCodec {

    private TagCodec() {
    }

    /**
     * Reads one tag header. Rejects reserved forms: tag-number extension 255, application tags 13..254, opening or
     * closing application tags, an application BOOLEAN whose L/V/T is not 0 or 1, and a content length larger than
     * the remaining input (accepts non-minimal lengths).
     */
    public static Tag read(ByteReader r) throws DecodeException {
        int octet = r.u8();
        int number = octet >>> 4;
        boolean context = (octet & 0x08) != 0;
        int lvt = octet & 0x07;
        if (number == 15) {
            number = r.u8();
            if (number == 255) {
                throw new DecodeException(RejectReason.INVALID_TAG, "reserved extended tag number 255");
            }
        }
        if (!context && number > Tag.OBJECT_IDENTIFIER) {
            throw new DecodeException(RejectReason.INVALID_TAG, "reserved application tag " + number);
        }
        if (lvt == 6 || lvt == 7) {
            if (!context) {
                throw new DecodeException(RejectReason.INVALID_TAG, "opening/closing form on application tag " + number);
            }
            return new Tag(number, true, lvt == 6 ? Tag.Kind.OPENING : Tag.Kind.CLOSING, 0, lvt);
        }
        if (!context && number == Tag.BOOLEAN) {
            if (lvt > 1) {
                throw new DecodeException(RejectReason.INVALID_PARAMETER_DATA_TYPE, "application boolean L/V/T " + lvt);
            }
            return new Tag(number, false, Tag.Kind.PRIMITIVE, 0, lvt);
        }
        long length = lvt;
        if (lvt == 5) {
            int b = r.u8();
            if (b < 254) {
                length = b;
            } else if (b == 254) {
                length = r.u16();
            } else {
                length = r.u32();
            }
        }
        if (length > r.remaining()) {
            throw new DecodeException(RejectReason.MISSING_REQUIRED_PARAMETER,
                    "tag " + number + " length " + length + " exceeds the " + r.remaining() + " octets left");
        }
        return new Tag(number, context, Tag.Kind.PRIMITIVE, (int) length, lvt);
    }

    /** Writes a primitive tag header with a minimal length encoding. */
    public static void write(ByteWriter w, int number, boolean context, int length) {
        if (number < 0 || number > 254) {
            throw new IllegalArgumentException("tag number out of range 0..254: " + number);
        }
        if (length < 0) {
            throw new IllegalArgumentException("negative length");
        }
        int cls = context ? 0x08 : 0;
        int lvt = length <= 4 ? length : 5;
        if (number <= 14) {
            w.u8((number << 4) | cls | lvt);
        } else {
            w.u8(0xF0 | cls | lvt).u8(number);
        }
        if (lvt == 5) {
            if (length <= 253) {
                w.u8(length);
            } else if (length <= 0xFFFF) {
                w.u8(254).u16(length);
            } else {
                w.u8(255).u32(length);
            }
        }
    }

    public static void writeOpening(ByteWriter w, int number) {
        writeShape(w, number, 6);
    }

    public static void writeClosing(ByteWriter w, int number) {
        writeShape(w, number, 7);
    }

    private static void writeShape(ByteWriter w, int number, int lvt) {
        if (number < 0 || number > 254) {
            throw new IllegalArgumentException("tag number out of range 0..254: " + number);
        }
        if (number <= 14) {
            w.u8((number << 4) | 0x08 | lvt);
        } else {
            w.u8(0xF8 | lvt).u8(number);
        }
    }
}
