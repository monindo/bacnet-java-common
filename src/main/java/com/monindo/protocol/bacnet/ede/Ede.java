package com.monindo.protocol.bacnet.ede;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.Charset;
import java.util.Objects;

/**
 * Reads and writes EDE point lists. An EDE (Engineering Data Exchange) file is CSV text with semicolons: eight rows of
 * header, then one row for each data point.
 *
 * {@snippet class=JavadocSnippetsTest region=ede}
 *
 * <p>The reader does not trust its input: {@link EdeLimits} bounds it, and it fails only with an
 * {@link EdeFormatException} or an {@link IOException} of the stream.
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
     * Reads a whole file. The method reads each row, or fails: it leaves out only the rows that hold no text. It
     * does not close the stream.
     *
     * @param in      the file
     * @param charset the character set of the file; the method refuses a byte sequence that is not valid in it
     * @param limits  the limits of the reader, such as {@link EdeLimits#DEFAULT}
     * @return the content of the file
     * @throws EdeFormatException if the input does not have the expected form, or exceeds a limit
     * @throws IOException        if the stream fails
     */
    public static EdeDocument read(InputStream in, Charset charset, EdeLimits limits)
            throws IOException, EdeFormatException {
        Objects.requireNonNull(in, "in");
        Objects.requireNonNull(charset, "charset");
        Objects.requireNonNull(limits, "limits");
        return new EdeReader(in, charset, limits).read();
    }

    /**
     * Writes a file, and puts an apostrophe before each text that a spreadsheet program could run as a formula. The
     * same as {@link #write(EdeDocument, Appendable, Formulas)} with {@link Formulas#NEUTRALISE}.
     *
     * @param document the content of the file
     * @param out      the destination
     * @throws IOException if the destination fails
     */
    public static void write(EdeDocument document, Appendable out) throws IOException {
        write(document, out, Formulas.NEUTRALISE);
    }

    /**
     * Writes a file, with lines that end in CR LF. The caller chooses the character set of the destination.
     *
     * <p>A text cannot hold a separator or a line break: the method writes a semicolon as a comma, and a control
     * character as a space.
     *
     * @param document the content of the file
     * @param out      the destination
     * @param formulas what to do with a text that a spreadsheet program could run as a formula
     * @throws IOException if the destination fails
     */
    public static void write(EdeDocument document, Appendable out, Formulas formulas) throws IOException {
        Objects.requireNonNull(document, "document");
        Objects.requireNonNull(out, "out");
        Objects.requireNonNull(formulas, "formulas");
        new EdeWriter(out, formulas).write(document);
    }
}
