package com.monindo.protocol.bacnet.ede;

/**
 * An input that is not an EDE file as this library reads it, or that exceeds a limit. The message never holds text
 * of the input.
 */
public final class EdeFormatException extends Exception {

    private static final long serialVersionUID = 1L;

    /** The line where the reader failed, from 1; 0 if not known. */
    private final int row;
    /** The field where the reader failed, from 1; 0 if the failure is not of one field. */
    private final int column;

    EdeFormatException(String reason, int row, int column) {
        super(reason + (row > 0 ? " at row " + row : "") + (column > 0 ? ", column " + column : ""));
        this.row = row;
        this.column = column;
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
