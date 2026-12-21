package com.monindo.protocol.bacnet.ede;

import java.io.IOException;
import java.io.InputStream;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.Objects;

/**
 * Reads and writes EDE (engineering data exchange) files: the point lists of BACnet devices, in the layout 2.3 that
 * the BACnet Interest Group Europe publishes.
 *
 * {@snippet class=JavadocSnippetsTest region=ede}
 *
 * <p>A set has four files: the EDE file (header and data points), the state texts, the engineering units and the
 * object types. Their names are a prefix, an underscore, a suffix and {@code .csv} ({@link EdeFile}). The EDE file
 * refers to the other three by number.
 *
 * <h2 id="reading">Reading</h2>
 *
 * <p>The reader skips each line that starts with {@code #} and each line of only separators and spaces, in every file
 * and at any place. It finds the header values by their labels, without regard to case, underscores and spaces. It
 * reads layout 2.3 with 17 columns and layouts 2.0 to 2.2 with 16 ({@link EdeLayout}); it refuses every other
 * version, also {@code 4}, which version 0.1 of this library wrote. It ignores columns after the last one of the
 * layout. Unless the separator is the comma, a number can have a decimal comma: a spreadsheet with a German
 * country setting writes one.
 *
 * <p>The reader refuses a file or set that it cannot read, with an {@link EdeFormatException}. It reports what plant
 * data often has, such as a keyname used twice, as an {@link EdeWarning} in {@link EdeDocument#warnings()} and
 * {@link EdeSet#warnings()}; a strict reading ({@link EdeReadOptions#strict()}) refuses it instead. The reader does
 * not trust its input: {@link EdeLimits} bounds each file. Neither the exception nor a warning holds text of the input.
 * Reading only builds values: it writes no property and registers no device.
 *
 * <h2 id="writing">Writing</h2>
 *
 * <p>The writer writes layout 2.3: a title line, the five labelled header rows, a line of {@code mandatory} and
 * {@code optional}, a line of column titles, then one row for each point. Each line ends with CR LF; numbers have a
 * decimal point. In a text, the writer replaces the separator ({@link EdeWriteOptions#separator()}) and changes each
 * control character to a space, so that a text cannot add a field or a row.
 *
 * <p>Names and descriptions often come from devices. By default the writer puts an apostrophe before a text that a
 * spreadsheet program could run as a formula (see {@link Formulas}). It also puts an apostrophe before a keyname that
 * the reader would take for a comment line ({@code #}), a header label or the row of column titles. Such a text reads
 * back with the apostrophe.
 *
 * <p>The class has no state. Each method runs on the caller's thread and holds nothing after it returns. A method that
 * gets a stream or an {@link Appendable} does not close it; a method that opens a file closes it.
 */
public final class Ede {

    /** What the writer does with a text that a spreadsheet program could run as a formula. */
    public enum Formulas {
        /**
         * Put an apostrophe before a text whose first character that is not a space is {@code =}, {@code +},
         * {@code -}, {@code @} or {@code "}, or a full-width form of the first four. The text then reads back with the
         * apostrophe.
         */
        NEUTRALISE,
        /** Write the text as it is: only for a file that no spreadsheet program opens. */
        KEEP
    }

    private Ede() {
    }

    /**
     * Reads one EDE file. The method reads each row, or fails. It does not close the stream.
     *
     * @param in      the file
     * @param options the character set, the separator, the strictness and the limits
     * @return the content of the file, with the warnings of the reader
     * @throws EdeFormatException if the input is not an EDE file as the class describes it, exceeds a limit, or, in a
     *                            strict reading, has something that the default reading reports as a warning
     * @throws IOException        if the stream fails
     */
    public static EdeDocument read(InputStream in, EdeReadOptions options) throws IOException, EdeFormatException {
        Objects.requireNonNull(in, "in");
        Objects.requireNonNull(options, "options");
        return new EdeReader(options).document(in).document();
    }

    /**
     * Reads a whole set: the EDE file, then the state-text, unit and object-type files, then the references between
     * them. A reference to a state-text row that the set does not have fails the read; a unit code that the unit file
     * does not list, or a proprietary object type that the object-type file does not list, is a warning. Before the
     * first row of the state-text, unit and object-type files, a row whose first field is a header label of the EDE
     * file is skipped: some tools repeat the header there.
     *
     * @param source  where the files are; a set without a state-text, unit or object-type file has an empty one
     * @param options the character set, the separator, the strictness and the limits, for each file
     * @return the set, with every warning of the reader
     * @throws EdeFormatException if the set has no EDE file, if a file cannot be read, or if the files do not agree;
     *                            {@link EdeFormatException#file()} names the file
     * @throws IOException        if a file cannot be opened or read
     */
    public static EdeSet readSet(EdeSource source, EdeReadOptions options) throws IOException, EdeFormatException {
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(options, "options");
        return new EdeReader(options).set(source);
    }

    /**
     * Reads the set with this prefix in a directory: {@code <prefix>_EDE.csv}, {@code <prefix>_StateTexts.csv},
     * {@code <prefix>_Units.csv} and {@code <prefix>_ObjTypes.csv}. The same as
     * {@link #readSet(EdeSource, EdeReadOptions)}; a file that does not exist is not in the set.
     *
     * @param directory the directory
     * @param prefix    the prefix of the file names, as {@link EdeFile#fileName(String)} accepts it
     * @param options   the character set, the separator, the strictness and the limits, for each file
     * @return the set, with every warning of the reader
     * @throws IllegalArgumentException if the prefix is not valid
     * @throws EdeFormatException       if there is no EDE file, if a file cannot be read, or if the files do not
     *                                  agree
     * @throws IOException              if a file cannot be opened or read
     */
    public static EdeSet readSet(Path directory, String prefix, EdeReadOptions options)
            throws IOException, EdeFormatException {
        Objects.requireNonNull(directory, "directory");
        EdeFile.checkPrefix(prefix);
        return readSet(file -> {
            try {
                return Files.newInputStream(directory.resolve(file.fileName(prefix)));
            } catch (NoSuchFileException e) {
                return null;
            }
        }, options);
    }

    /**
     * Writes an EDE file with the default options: semicolons, and an apostrophe before each text that a spreadsheet
     * program could run as a formula. The same as {@link #write(EdeDocument, Appendable, EdeWriteOptions)} with
     * {@link EdeWriteOptions#DEFAULT}.
     *
     * @param document the content of the file
     * @param out      the destination
     * @throws IOException if the destination fails
     */
    public static void write(EdeDocument document, Appendable out) throws IOException {
        write(document, out, EdeWriteOptions.DEFAULT);
    }

    /**
     * Writes an EDE file in layout 2.3, whatever the layout of its header. The caller chooses the character set of
     * the destination; {@link EdeWriteOptions#charset()} is not used.
     *
     * @param document the content of the file
     * @param out      the destination
     * @param options  the separator and the treatment of formulas
     * @throws IOException if the destination fails
     */
    public static void write(EdeDocument document, Appendable out, EdeWriteOptions options) throws IOException {
        Objects.requireNonNull(document, "document");
        Objects.requireNonNull(out, "out");
        Objects.requireNonNull(options, "options");
        new EdeWriter(out, options).document(document);
    }

    /**
     * Writes one file of a set. The state-text file has one row for each row of {@link EdeSet#stateTexts()}, padded
     * to the widest row; the unit and object-type files have one row for each code. The caller chooses the character
     * set of the destination; {@link EdeWriteOptions#charset()} is not used.
     *
     * @param set     the set
     * @param file    the file to write
     * @param out     the destination
     * @param options the separator and the treatment of formulas
     * @throws IOException if the destination fails
     */
    public static void write(EdeSet set, EdeFile file, Appendable out, EdeWriteOptions options) throws IOException {
        Objects.requireNonNull(set, "set");
        Objects.requireNonNull(file, "file");
        Objects.requireNonNull(out, "out");
        Objects.requireNonNull(options, "options");
        EdeWriter writer = new EdeWriter(out, options);
        switch (file) {
            case EDE -> writer.document(set.document());
            case STATE_TEXTS -> writer.stateTexts(set.stateTexts());
            case UNITS -> writer.codes(EdeFile.UNITS, set.units());
            case OBJECT_TYPES -> writer.codes(EdeFile.OBJECT_TYPES, set.objectTypes());
        }
    }

    /**
     * Writes the four files of a set in a directory, in {@link EdeWriteOptions#charset()}. Each file replaces a file of
     * the same name. A failure can leave some of the files written.
     *
     * @param set       the set
     * @param directory an existing directory
     * @param prefix    the prefix of the file names, as {@link EdeFile#fileName(String)} accepts it
     * @param options   the separator, the treatment of formulas and the character set
     * @throws IllegalArgumentException if the prefix is not valid
     * @throws IOException              if a file cannot be written, or a text cannot be encoded in the character set
     */
    public static void writeSet(EdeSet set, Path directory, String prefix, EdeWriteOptions options)
            throws IOException {
        Objects.requireNonNull(set, "set");
        Objects.requireNonNull(directory, "directory");
        Objects.requireNonNull(options, "options");
        EdeFile.checkPrefix(prefix);
        for (EdeFile file : EdeFile.values()) {
            try (Writer out = Files.newBufferedWriter(directory.resolve(file.fileName(prefix)), options.charset())) {
                write(set, file, out, options);
            }
        }
    }
}
