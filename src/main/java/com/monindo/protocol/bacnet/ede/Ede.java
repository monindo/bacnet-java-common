package com.monindo.protocol.bacnet.ede;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.Charset;
import java.util.Objects;

/**
 * Reads and writes EDE point lists: CSV text with semicolons, eight rows of header, then one row for each data point.
 *
 * <p>The column layout is not verified against the BIG-EU EDE specification: a file may not interoperate with other
 * tools. State-text files are not supported.
 */
public final class Ede {

    /** What the writer does with a text that a spreadsheet program could run as a formula. */
    public enum Formulas {
        /** Put an apostrophe before such a text. The text then reads back with the apostrophe. */
        NEUTRALISE,
        /** Write the text as it is: only for a file that no spreadsheet program opens. */
        KEEP
    }

    private Ede() {
    }

    /**
     * Reads a whole file. Either every row is read or the call fails: no row is left out, except rows that hold no
     * text at all. The stream is not closed.
     *
     * @param charset character set of the file; a byte sequence that is not valid in it is refused
     * @throws EdeFormatException when the input does not have the expected form or exceeds a limit
     * @throws IOException        when the stream fails
     */
    public static EdeDocument read(InputStream in, Charset charset, EdeLimits limits)
            throws IOException, EdeFormatException {
        Objects.requireNonNull(in, "in");
        Objects.requireNonNull(charset, "charset");
        Objects.requireNonNull(limits, "limits");
        return new EdeReader(in, charset, limits).read();
    }

    /** As {@link #write(EdeDocument, Appendable, Formulas)} with {@link Formulas#NEUTRALISE}. */
    public static void write(EdeDocument document, Appendable out) throws IOException {
        write(document, out, Formulas.NEUTRALISE);
    }

    /**
     * Writes a file, with lines that end in CR LF. The caller chooses the character set of the destination.
     *
     * <p>A text cannot hold a separator or a line break: a semicolon is written as a comma, and a control character
     * as a space.
     *
     * @throws IOException when the destination fails
     */
    public static void write(EdeDocument document, Appendable out, Formulas formulas) throws IOException {
        Objects.requireNonNull(document, "document");
        Objects.requireNonNull(out, "out");
        Objects.requireNonNull(formulas, "formulas");
        new EdeWriter(out, formulas).write(document);
    }
}
