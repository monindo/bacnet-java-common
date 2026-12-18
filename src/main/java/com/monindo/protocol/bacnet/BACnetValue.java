package com.monindo.protocol.bacnet;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;

/**
 * A BACnet value, as a property read gives it and a property write takes it.
 *
 * <p>There is one record or class for each of the 13 application datatypes, from {@link Null} to {@link ObjectId}.
 * Three more types keep data whose datatype only the enclosing structure gives: {@link Context},
 * {@link Constructed} and {@link ValueList}. The decoder never drops data that it does not understand, so a value
 * that is read and written back is the same.
 *
 * {@snippet class=JavadocSnippetsTest region=describe-value}
 *
 * <p>To convert a constructed value, such as a schedule or a list of recipients, to a Java record, use the
 * {@linkplain com.monindo.protocol.bacnet.type datatypes}.
 *
 * <p>All implementations are immutable and thread-safe. A constructor or factory copies the arrays that it gets,
 * and each getter returns a copy. Unsigned and enumerated numbers have up to 64 bits: a {@code long} holds them as
 * unsigned numbers.
 */
public sealed interface BACnetValue {

    /** The NULL value (application tag 0). In a priority array, it means that the slot is empty. */
    record Null() implements BACnetValue {
        /** The only instance that an application needs. */
        public static final Null INSTANCE = new Null();
    }

    /**
     * A BOOLEAN value (application tag 1).
     *
     * @param value the value
     */
    record Bool(boolean value) implements BACnetValue {
    }

    /**
     * An Unsigned Integer value (application tag 2), up to 64 bits.
     *
     * @param value the value, read as unsigned: a negative {@code long} stands for a value of 2<sup>63</sup> or more.
     *              Use {@link Long#toUnsignedString(long)} to show it.
     */
    record Unsigned(long value) implements BACnetValue {
        @Override
        public String toString() {
            return "Unsigned[" + Long.toUnsignedString(value) + "]";
        }
    }

    /**
     * A Signed Integer value (application tag 3), up to 64 bits.
     *
     * @param value the value
     */
    record Signed(long value) implements BACnetValue {
    }

    /**
     * A REAL value (application tag 4): an IEEE 754 binary32 number. The library keeps NaN, the infinities and
     * {@code -0.0} bit for bit.
     *
     * @param value the value
     */
    record Real(float value) implements BACnetValue {
    }

    /**
     * A Double value (application tag 5): an IEEE 754 binary64 number.
     *
     * @param value the value
     */
    record DoubleValue(double value) implements BACnetValue {
    }

    /** An OCTET STRING value (application tag 6). Two values are equal when their octets are equal. */
    final class OctetString implements BACnetValue {
        private final byte[] octets;

        /**
         * Makes an octet string from a copy of {@code octets}.
         *
         * @param octets the octets; the value keeps a copy
         */
        public OctetString(byte[] octets) {
            this.octets = Objects.requireNonNull(octets, "octets").clone();
        }

        /**
         * The octets.
         *
         * @return a copy of the octets
         */
        public byte[] octets() {
            return octets.clone();
        }

        /**
         * The number of octets.
         *
         * @return the number of octets, 0 or more
         */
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
     * A CharacterString value (application tag 7): the number of a character set and the encoded text.
     *
     * <table class="striped">
     *   <caption>Character sets</caption>
     *   <thead>
     *     <tr><th scope="col">Number</th><th scope="col">Character set</th><th scope="col">{@link #text()}</th></tr>
     *   </thead>
     *   <tbody>
     *     <tr><th scope="row">0</th><td>UTF-8 ({@link #UTF_8})</td><td>decoded</td></tr>
     *     <tr><th scope="row">1</th><td>IBM/Microsoft DBCS</td><td>{@code null}</td></tr>
     *     <tr><th scope="row">2</th><td>JIS X 0208</td><td>{@code null}</td></tr>
     *     <tr><th scope="row">3</th><td>UCS-4, big-endian ({@link #UCS_4})</td><td>decoded</td></tr>
     *     <tr><th scope="row">4</th><td>UCS-2, big-endian ({@link #UCS_2})</td><td>decoded</td></tr>
     *     <tr><th scope="row">5</th><td>ISO 8859-1 ({@link #ISO_8859_1})</td><td>decoded</td></tr>
     *     <tr><th scope="row">other</th><td>unknown</td><td>{@code null}</td></tr>
     *   </tbody>
     * </table>
     *
     * <p>{@link #encoded()} always gives the octets as received. Two values are equal when their character sets and
     * their octets are equal.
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

        /**
         * A string in UTF-8 (character set 0). Use this for a value that you write.
         *
         * @param text the text
         * @return the value
         */
        public static CharacterString of(String text) {
            return of(UTF_8, text);
        }

        /**
         * A string in a character set that the library can encode.
         *
         * @param charset the character set: {@link #UTF_8}, {@link #UCS_4}, {@link #UCS_2} or {@link #ISO_8859_1}
         * @param text    the text; a character that the set cannot hold becomes a replacement character
         * @return the value
         * @throws IllegalArgumentException if the library cannot encode the character set
         */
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
         * A string as a device sent it. The library decodes the text of a character set in the table above, and
         * puts replacement characters for malformed input. For another character set, {@link #text()} is
         * {@code null}.
         *
         * @param charset the character set, 0 to 255
         * @param encoded the octets after the character-set octet; the value keeps a copy
         * @return the value
         * @throws IllegalArgumentException if {@code charset} is outside 0 to 255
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

        /**
         * The number of the character set.
         *
         * @return the character set, 0 to 255
         */
        public int charset() {
            return charset;
        }

        /**
         * The text.
         *
         * @return the text, or {@code null} if the library does not decode the character set. The length of the
         *         octets must also fit the set: a UCS-2 string has an even number of octets.
         */
        public String text() {
            return text;
        }

        /**
         * The encoded text.
         *
         * @return a copy of the octets after the character-set octet
         */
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

    /**
     * A BIT STRING value (application tag 8). Bit 0 is the first bit on the wire, the most significant bit of the
     * first octet. For a bit string with named bits, such as Status_Flags, use the record of the
     * {@linkplain com.monindo.protocol.bacnet.type datatype}: for example
     * {@link com.monindo.protocol.bacnet.type.StatusFlags}.
     */
    final class BitString implements BACnetValue {
        private final boolean[] bits;

        /**
         * Makes a bit string from a copy of {@code bits}.
         *
         * @param bits the bits, bit 0 first; the value keeps a copy
         */
        public BitString(boolean... bits) {
            this.bits = bits.clone();
        }

        /**
         * The number of bits.
         *
         * @return the number of bits, 0 or more
         */
        public int length() {
            return bits.length;
        }

        /**
         * One bit.
         *
         * @param index the number of the bit, 0 to {@code length() - 1}
         * @return {@code true} if the bit is set
         * @throws ArrayIndexOutOfBoundsException if {@code index} is out of range
         */
        public boolean get(int index) {
            return bits[index];
        }

        /**
         * All bits.
         *
         * @return a copy of the bits, bit 0 first
         */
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

    /**
     * An ENUMERATED value (application tag 9), as its number. The property gives the enumeration: for example,
     * Event_State holds an {@link EventState} number.
     *
     * @param value the number, read as unsigned as for {@link Unsigned}
     */
    record Enumerated(long value) implements BACnetValue {
        @Override
        public String toString() {
            return "Enumerated[" + Long.toUnsignedString(value) + "]";
        }
    }

    /**
     * A Date value (application tag 10). Each field holds its value, or {@link #UNSPECIFIED} for a field that
     * matches any value. Some fields also have special values, which a calendar entry or a schedule uses.
     *
     * <table class="striped">
     *   <caption>Fields of a date</caption>
     *   <thead>
     *     <tr><th scope="col">Field</th><th scope="col">Values</th></tr>
     *   </thead>
     *   <tbody>
     *     <tr><th scope="row">{@code year}</th><td>1900 to 2154</td></tr>
     *     <tr><th scope="row">{@code month}</th><td>1 to 12; 13: each odd month; 14: each even month</td></tr>
     *     <tr><th scope="row">{@code day}</th><td>1 to 31; 32: the last day of the month; 33: each odd day;
     *         34: each even day</td></tr>
     *     <tr><th scope="row">{@code dayOfWeek}</th><td>1 (Monday) to 7 (Sunday)</td></tr>
     *   </tbody>
     * </table>
     *
     * @param year      the year, 1900 to 2154, or {@link #UNSPECIFIED}
     * @param month     the month, 1 to 14, or {@link #UNSPECIFIED}
     * @param day       the day of the month, 1 to 34, or {@link #UNSPECIFIED}
     * @param dayOfWeek the day of the week, 1 (Monday) to 7 (Sunday), or {@link #UNSPECIFIED}
     */
    record Date(int year, int month, int day, int dayOfWeek) implements BACnetValue {
        /** A field that matches any value (0xFF on the wire). */
        public static final int UNSPECIFIED = -1;

        /**
         * Checks the range of each field.
         *
         * @throws IllegalArgumentException if a field is out of range
         */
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

    /**
     * A Time value (application tag 11). Each field holds its value, or {@link #UNSPECIFIED} for a field that
     * matches any value.
     *
     * @param hour       the hour, 0 to 23, or {@link #UNSPECIFIED}
     * @param minute     the minute, 0 to 59, or {@link #UNSPECIFIED}
     * @param second     the second, 0 to 59, or {@link #UNSPECIFIED}
     * @param hundredths the hundredths of a second, 0 to 99, or {@link #UNSPECIFIED}
     */
    record Time(int hour, int minute, int second, int hundredths) implements BACnetValue {
        /** A field that matches any value (0xFF on the wire). */
        public static final int UNSPECIFIED = -1;

        /**
         * Checks the range of each field.
         *
         * @throws IllegalArgumentException if a field is out of range
         */
        public Time {
            Date.check(hour, 0, 23, "hour");
            Date.check(minute, 0, 59, "minute");
            Date.check(second, 0, 59, "second");
            Date.check(hundredths, 0, 99, "hundredths");
        }
    }

    /**
     * A BACnetObjectIdentifier value (application tag 12).
     *
     * @param value the object identifier
     */
    record ObjectId(ObjectIdentifier value) implements BACnetValue {
        /**
         * Checks the identifier.
         *
         * @throws NullPointerException if {@code value} is {@code null}
         */
        public ObjectId {
            Objects.requireNonNull(value, "value");
        }
    }

    /**
     * A context-tagged primitive value: the tag number and the content octets. The structure that holds the value
     * gives its datatype; the decoder keeps the octets because it does not know that structure. The
     * {@linkplain com.monindo.protocol.bacnet.type datatypes} decode it.
     */
    final class Context implements BACnetValue {
        private final int tagNumber;
        private final byte[] content;

        /**
         * Makes a context-tagged value from a copy of {@code content}.
         *
         * @param tagNumber the context tag number, 0 to 254
         * @param content   the content octets, without the tag; the value keeps a copy
         * @throws IllegalArgumentException if {@code tagNumber} is outside 0 to 254
         */
        public Context(int tagNumber, byte[] content) {
            if (tagNumber < 0 || tagNumber > 254) {
                throw new IllegalArgumentException("tag number out of range 0..254: " + tagNumber);
            }
            this.tagNumber = tagNumber;
            this.content = content.clone();
        }

        /**
         * The context tag number.
         *
         * @return the tag number, 0 to 254
         */
        public int tagNumber() {
            return tagNumber;
        }

        /**
         * The content.
         *
         * @return a copy of the content octets, without the tag
         */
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

    /**
     * The values between an opening and a closing context tag: a constructed field of a structure.
     *
     * @param tagNumber the context tag number, 0 to 254
     * @param values    the values in the tags, in order; the record keeps an unmodifiable copy
     */
    record Constructed(int tagNumber, List<BACnetValue> values) implements BACnetValue {
        /**
         * Checks the tag number and copies the list.
         *
         * @throws IllegalArgumentException if {@code tagNumber} is outside 0 to 254
         * @throws NullPointerException     if {@code values} or one of its elements is {@code null}
         */
        public Constructed {
            if (tagNumber < 0 || tagNumber > 254) {
                throw new IllegalArgumentException("tag number out of range 0..254: " + tagNumber);
            }
            values = List.copyOf(values);
        }
    }

    /**
     * Several values in sequence: a whole array, a list, or any property value that is not exactly one value. A
     * read of a whole array, without an array index, gives a {@code ValueList}.
     *
     * @param values the values, in order; the record keeps an unmodifiable copy
     */
    record ValueList(List<BACnetValue> values) implements BACnetValue {
        /**
         * Copies the list.
         *
         * @throws NullPointerException if {@code values} or one of its elements is {@code null}
         */
        public ValueList {
            values = List.copyOf(values);
        }
    }
}
