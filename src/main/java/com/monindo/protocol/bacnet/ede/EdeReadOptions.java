package com.monindo.protocol.bacnet.ede;

import java.nio.charset.Charset;
import java.util.Objects;

/**
 * How to read an EDE file or set. The record is immutable; the {@code with} methods return a copy.
 *
 * <p>No document fixes the separator or the character set of an EDE file: the parties agree on them. The usual
 * separator is the semicolon. A tool on Windows often writes windows-1252.
 *
 * @param charset   the character set of the files; the reader refuses a byte sequence that is not valid in it
 * @param separator the field separator: {@code ;} (the default), {@code ,}, a tab or {@code |}. Unless it is the
 *                  comma, a number can have a decimal comma.
 * @param strict    {@code false} (the default): report as a warning what plant data often has, such as a keyname used
 *                  twice, an empty keyname or object-name, a flag other than {@code Y} or {@code N}, a header label
 *                  that is missing, a row of column titles without {@code #}, or a unit code that the unit file
 *                  does not list. {@code true}: refuse the file or set instead.
 * @param limits    the limits of the reader, for each file
 */
public record EdeReadOptions(Charset charset, char separator, boolean strict, EdeLimits limits) {

    /** The field separators that the library accepts. */
    static final String SEPARATORS = ";,\t|";

    /**
     * Checks the options.
     *
     * @throws NullPointerException     if {@code charset} or {@code limits} is {@code null}
     * @throws IllegalArgumentException if the separator is not one of {@code ;}, {@code ,}, tab and {@code |}
     */
    public EdeReadOptions {
        Objects.requireNonNull(charset, "charset");
        Objects.requireNonNull(limits, "limits");
        checkSeparator(separator);
    }

    /**
     * The default options for files in this character set: semicolon, not strict, {@link EdeLimits#DEFAULT}.
     *
     * @param charset the character set of the files
     * @return the options
     * @throws NullPointerException if {@code charset} is {@code null}
     */
    public static EdeReadOptions of(Charset charset) {
        return new EdeReadOptions(charset, ';', false, EdeLimits.DEFAULT);
    }

    /**
     * These options with another separator.
     *
     * @param value {@code ;}, {@code ,}, a tab or {@code |}
     * @return the copy
     * @throws IllegalArgumentException for any other character
     */
    public EdeReadOptions withSeparator(char value) {
        return new EdeReadOptions(charset, value, strict, limits);
    }

    /**
     * These options with a strict or a lenient reading.
     *
     * @param value {@code true} to refuse what the default reading reports as a warning
     * @return the copy
     */
    public EdeReadOptions withStrict(boolean value) {
        return new EdeReadOptions(charset, separator, value, limits);
    }

    /**
     * These options with other limits.
     *
     * @param value the limits, for each file
     * @return the copy
     * @throws NullPointerException if {@code value} is {@code null}
     */
    public EdeReadOptions withLimits(EdeLimits value) {
        return new EdeReadOptions(charset, separator, strict, value);
    }

    static void checkSeparator(char separator) {
        if (SEPARATORS.indexOf(separator) < 0) {
            throw new IllegalArgumentException("separator must be ; , tab or |");
        }
    }
}
