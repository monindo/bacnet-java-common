package com.monindo.protocol.bacnet.ede;

/**
 * An input that is not an EDE file or set as this library reads it, or that exceeds a limit. The message never holds
 * text of the input, so that it can be logged.
 */
public final class EdeFormatException extends Exception {

    private static final long serialVersionUID = 2L;

    /** The file of the set where the reader failed. */
    private final EdeFile file;
    /** The line where the reader failed, from 1; 0 if not known. */
    private final int row;
    /** The field where the reader failed, from 1; 0 if the failure is not of one field. */
    private final int column;

    EdeFormatException(String reason, int row, int column) {
        this(EdeFile.EDE, reason, row, column);
    }

    EdeFormatException(EdeFile file, String reason, int row, int column) {
        super(message(file, reason, row, column));
        this.file = file;
        this.row = row;
        this.column = column;
    }

    static String message(EdeFile file, String reason, int row, int column) {
        return reason + (row > 0 ? " at row " + row : "") + (column > 0 ? ", column " + column : "")
                + (file == EdeFile.EDE ? "" : " of the " + file.label() + " file");
    }

    /**
     * The file of the set where the reader failed.
     *
     * @return the file; {@link EdeFile#EDE} when only that file was read
     */
    public EdeFile file() {
        return file;
    }

    /**
     * The line of the file where the reader failed.
     *
     * @return the line, from 1; 0 if the failure has no known line
     */
    public int row() {
        return row;
    }

    /**
     * The field where the reader failed.
     *
     * @return the field, from 1; 0 if the failure is not of one field
     */
    public int column() {
        return column;
    }
}
