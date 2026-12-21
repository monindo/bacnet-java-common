package com.monindo.protocol.bacnet.ede;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.Objects;

/**
 * How to write an EDE file or set. The record is immutable; the {@code with} methods return a copy.
 *
 * @param separator the field separator: {@code ;} (the default), {@code ,}, a tab or {@code |}. In a text, the writer
 *                  replaces it: a semicolon with a comma, a comma with a semicolon, a tab with a space, {@code |} with
 *                  {@code /}.
 * @param formulas  what the writer does with a text that a spreadsheet program could run as a formula; the default
 *                  puts an apostrophe before it
 * @param charset   the character set of the files that {@link Ede#writeSet Ede.writeSet} writes; a text that it cannot encode
 *                  fails the write. The methods that write to an {@link Appendable} write characters, and the caller
 *                  encodes them.
 */
public record EdeWriteOptions(char separator, Ede.Formulas formulas, Charset charset) {

    /** Semicolon, {@link Ede.Formulas#NEUTRALISE}, UTF-8. */
    public static final EdeWriteOptions DEFAULT = new EdeWriteOptions(';', Ede.Formulas.NEUTRALISE,
            StandardCharsets.UTF_8);

    /**
     * Checks the options.
     *
     * @throws NullPointerException     if {@code formulas} or {@code charset} is {@code null}
     * @throws IllegalArgumentException if the separator is not one of {@code ;}, {@code ,}, tab and {@code |}
     */
    public EdeWriteOptions {
        Objects.requireNonNull(formulas, "formulas");
        Objects.requireNonNull(charset, "charset");
        EdeReadOptions.checkSeparator(separator);
    }

    /**
     * These options with another separator.
     *
     * @param value {@code ;}, {@code ,}, a tab or {@code |}
     * @return the copy
     * @throws IllegalArgumentException for any other character
     */
    public EdeWriteOptions withSeparator(char value) {
        return new EdeWriteOptions(value, formulas, charset);
    }

    /**
     * These options with another treatment of formulas.
     *
     * @param value what to do with a text that a spreadsheet program could run as a formula
     * @return the copy
     * @throws NullPointerException if {@code value} is {@code null}
     */
    public EdeWriteOptions withFormulas(Ede.Formulas value) {
        return new EdeWriteOptions(separator, value, charset);
    }

    /**
     * These options with another character set for {@link Ede#writeSet Ede.writeSet}.
     *
     * @param value the character set
     * @return the copy
     * @throws NullPointerException if {@code value} is {@code null}
     */
    public EdeWriteOptions withCharset(Charset value) {
        return new EdeWriteOptions(separator, formulas, value);
    }
}
