package com.monindo.protocol.bacnet;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;

/**
 * A BACnet value. Application-tagged primitives carry their datatype; {@link Context} and {@link Constructed} keep
 * context-tagged data whose datatype depends on the enclosing production, so nothing received is lost.
 *
 * <p>Unsigned and enumerated values are held in a {@code long} read as unsigned (up to 64 bits on the wire). All
 * implementations are immutable; arrays are copied in and out.
 */
public sealed interface BACnetValue {

    /** Application tag 0. */
    record Null() implements BACnetValue {
        /** The only instance needed. */
        public static final Null INSTANCE = new Null();
    }

    /** Application tag 1. */
    record Bool(boolean value) implements BACnetValue {
    }

    /** Application tag 2. {@code value} is unsigned: a negative {@code long} stands for a value of 2^63 or more. */
    record Unsigned(long value) implements BACnetValue {
        @Override
        public String toString() {
            return "Unsigned[" + Long.toUnsignedString(value) + "]";
        }
    }

    /** Application tag 3. */
    record Signed(long value) implements BACnetValue {
    }

    /** Application tag 4, IEEE-754 binary32. NaN, infinities and -0.0 are kept bit for bit. */
    record Real(float value) implements BACnetValue {
    }

    /** Application tag 5, IEEE-754 binary64. */
    record DoubleValue(double value) implements BACnetValue {
    }

    /** Application tag 6. */
    final class OctetString implements BACnetValue {
        private final byte[] octets;

        public OctetString(byte[] octets) {
            this.octets = Objects.requireNonNull(octets, "octets").clone();
        }

        public byte[] octets() {
            return octets.clone();
        }

        public int length() {
            return octets.length;
        }

        @Override
        public boolean equals(Object o) {
            return o instanceof OctetString s && Arrays.equals(s.octets, octets);
        }

        @Override
        public int hashCode() {
            return Arrays.hashCode(octets);
        }

        @Override
        public String toString() {
            return "OctetString[" + HexFormat.of().formatHex(octets, 0, Math.min(octets.length, 64))
                    + (octets.length > 64 ? "..." : "") + "]";
        }
    }

    /**
     * Application tag 7. {@link #text()} is decoded for the character sets the JDK supports here (0 UTF-8,
     * 3 UCS-4, 4 UCS-2, 5 ISO 8859-1); for the others (1 DBCS, 2 JIS X 0208, unknown) it is {@code null} and only
     * {@link #encoded()} is available.
     */
    final class CharacterString implements BACnetValue {
        /** Character set 0: UTF-8 (formerly ANSI X3.4). */
        public static final int UTF_8 = 0;
        /** Character set 3: UCS-4, big-endian. */
        public static final int UCS_4 = 3;
        /** Character set 4: UCS-2, big-endian. */
        public static final int UCS_2 = 4;
        /** Character set 5: ISO 8859-1. */
        public static final int ISO_8859_1 = 5;

        private final int charset;
        private final String text;
        private final byte[] encoded;

        private CharacterString(int charset, String text, byte[] encoded) {
            this.charset = charset;
            this.text = text;
            this.encoded = encoded;
        }

        /** A UTF-8 string (character set 0). */
        public static CharacterString of(String text) {
            return of(UTF_8, text);
        }

        /** A string in a character set the library can encode (0, 3, 4 or 5). */
        public static CharacterString of(int charset, String text) {
            Objects.requireNonNull(text, "text");
            Charset cs = javaCharset(charset);
            if (cs == null) {
                throw new IllegalArgumentException("character set " + charset + " cannot be encoded");
            }
            byte[] bytes = text.getBytes(cs);
            return new CharacterString(charset, text, bytes);
        }

        /**
         * A string as received: {@code encoded} are the octets after the character-set octet. Malformed input in a
         * supported set is decoded with replacement characters; an unsupported set leaves {@link #text()} null.
         */
        public static CharacterString fromEncoded(int charset, byte[] encoded) {
            if (charset < 0 || charset > 255) {
                throw new IllegalArgumentException("character set out of range 0..255: " + charset);
            }
            byte[] copy = encoded.clone();
            Charset cs = javaCharset(charset);
            String text = null;
            if (cs != null && (charset != UCS_2 || copy.length % 2 == 0) && (charset != UCS_4 || copy.length % 4 == 0)) {
                text = new String(copy, cs);
            }
            return new CharacterString(charset, text, copy);
        }

        static Charset javaCharset(int charset) {
            return switch (charset) {
                case UTF_8 -> StandardCharsets.UTF_8;
                case UCS_2 -> StandardCharsets.UTF_16BE;
                case UCS_4 -> Charset.isSupported("UTF-32BE") ? Charset.forName("UTF-32BE") : null;
                case ISO_8859_1 -> StandardCharsets.ISO_8859_1;
                default -> null;
            };
        }

        public int charset() {
            return charset;
        }

        /** The text, or {@code null} when the character set is not decoded by the library. */
        public String text() {
            return text;
        }

        /** The octets after the character-set octet (a copy). */
        public byte[] encoded() {
            return encoded.clone();
        }

        @Override
        public boolean equals(Object o) {
            return o instanceof CharacterString s && s.charset == charset && Arrays.equals(s.encoded, encoded);
        }

        @Override
        public int hashCode() {
            return 31 * charset + Arrays.hashCode(encoded);
        }

        @Override
        public String toString() {
            return "CharacterString[" + (text != null ? '"' + text + '"' : "charset " + charset + ", "
                    + encoded.length + " octets") + "]";
        }
    }

    /** Application tag 8. Bit 0 is the first (most significant) bit on the wire. */
    final class BitString implements BACnetValue {
        private final boolean[] bits;

        public BitString(boolean... bits) {
            this.bits = bits.clone();
        }

        public int length() {
            return bits.length;
        }

        public boolean get(int index) {
            return bits[index];
        }

        public boolean[] bits() {
            return bits.clone();
        }

        @Override
        public boolean equals(Object o) {
            return o instanceof BitString b && Arrays.equals(b.bits, bits);
        }

        @Override
        public int hashCode() {
            return Arrays.hashCode(bits);
        }

        @Override
        public String toString() {
            StringBuilder sb = new StringBuilder("BitString[");
            for (boolean b : bits) {
                sb.append(b ? '1' : '0');
            }
            return sb.append(']').toString();
        }
    }

    /** Application tag 9. {@code value} is unsigned, as for {@link Unsigned}. */
    record Enumerated(long value) implements BACnetValue {
        @Override
        public String toString() {
            return "Enumerated[" + Long.toUnsignedString(value) + "]";
        }
    }

    /**
     * Application tag 10. Each field is {@link #UNSPECIFIED} or its value: year 1900..2154, month 1..14
     * (13 odd, 14 even months), day 1..34 (32 last day, 33 odd, 34 even days), day of week 1 (Monday)..7.
     */
    record Date(int year, int month, int day, int dayOfWeek) implements BACnetValue {
        /** An unspecified field (0xFF on the wire). */
        public static final int UNSPECIFIED = -1;

        public Date {
            check(year, 1900, 2154, "year");
            check(month, 1, 14, "month");
            check(day, 1, 34, "day");
            check(dayOfWeek, 1, 7, "day of week");
        }

        private static void check(int value, int min, int max, String what) {
            if (value != UNSPECIFIED && (value < min || value > max)) {
                throw new IllegalArgumentException(what + " out of range " + min + ".." + max + ": " + value);
            }
        }
    }

    /** Application tag 11. Each field is {@link #UNSPECIFIED} or its value (hour 0..23, minute/second 0..59, hundredths 0..99). */
    record Time(int hour, int minute, int second, int hundredths) implements BACnetValue {
        /** An unspecified field (0xFF on the wire). */
        public static final int UNSPECIFIED = -1;

        public Time {
            Date.check(hour, 0, 23, "hour");
            Date.check(minute, 0, 59, "minute");
            Date.check(second, 0, 59, "second");
            Date.check(hundredths, 0, 99, "hundredths");
        }
    }

    /** Application tag 12. */
    record ObjectId(ObjectIdentifier value) implements BACnetValue {
        public ObjectId {
            Objects.requireNonNull(value, "value");
        }
    }

    /** A context-tagged primitive whose datatype is not known to the decoder: tag number and raw content. */
    final class Context implements BACnetValue {
        private final int tagNumber;
        private final byte[] content;

        public Context(int tagNumber, byte[] content) {
            if (tagNumber < 0 || tagNumber > 254) {
                throw new IllegalArgumentException("tag number out of range 0..254: " + tagNumber);
            }
            this.tagNumber = tagNumber;
            this.content = content.clone();
        }

        public int tagNumber() {
            return tagNumber;
        }

        public byte[] content() {
            return content.clone();
        }

        @Override
        public boolean equals(Object o) {
            return o instanceof Context c && c.tagNumber == tagNumber && Arrays.equals(c.content, content);
        }

        @Override
        public int hashCode() {
            return 31 * tagNumber + Arrays.hashCode(content);
        }

        @Override
        public String toString() {
            return "Context[" + tagNumber + ": " + HexFormat.of().formatHex(content) + "]";
        }
    }

    /** Values between an opening and a closing context tag. */
    record Constructed(int tagNumber, List<BACnetValue> values) implements BACnetValue {
        public Constructed {
            if (tagNumber < 0 || tagNumber > 254) {
                throw new IllegalArgumentException("tag number out of range 0..254: " + tagNumber);
            }
            values = List.copyOf(values);
        }
    }

    /**
     * Several values where the protocol carries a sequence: a whole array, a list, or any property value that is not
     * exactly one element.
     */
    record ValueList(List<BACnetValue> values) implements BACnetValue {
        public ValueList {
            values = List.copyOf(values);
        }
    }
}
