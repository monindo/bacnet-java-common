package com.monindo.protocol.bacnet.ede;

/**
 * An input that is not an EDE file as this library reads it, or exceeds a limit. The message never contains text of
 * the input.
 */
public final class EdeFormatException extends Exception {

    private static final long serialVersionUID = 1L;

    private final int row;
    private final int column;

    EdeFormatException(String reason, int row, int column) {
        super(reason + (row > 0 ? " at row " + row : "") + (column > 0 ? ", column " + column : ""));
        this.row = row;
        this.column = column;
    }

    /** The line of the file where reading failed, counted from 1; 0 when the failure has no known line. */
    public int row() {
        return row;
    }

    /** The field where reading failed, counted from 1; 0 when the failure is not of one field. */
    public int column() {
        return column;
    }
}
