package com.monindo.protocol.bacnet.ede;

/**
 * The limits of the EDE reader. Each limit applies to each file of a set: a set of four files reads at most four
 * times {@code maxBytes}. The reader refuses a file that exceeds one of them. The record is immutable.
 *
 * @param maxBytes       the largest number of bytes of one file, 1 or more
 * @param maxRows        the largest number of lines of one file, with the header, the comment lines and the empty
 *                       lines; 1 or more
 * @param maxLineLength  the largest number of characters of one line, without its end; 1 or more
 * @param maxFieldLength the largest number of characters of one field, 1 or more
 * @param maxColumns     the largest number of fields of one line, 1 or more. A row of the state-text file has one
 *                       field for each state, and one for its reference.
 */
public record EdeLimits(long maxBytes, int maxRows, int maxLineLength, int maxFieldLength, int maxColumns) {

    /** The default limits: 8 MiB, 50000 rows, lines of 8192 characters, fields of 1024 characters, 256 columns. */
    public static final EdeLimits DEFAULT = new EdeLimits(8L << 20, 50_000, 8192, 1024, 256);

    /**
     * Checks the limits.
     *
     * @throws IllegalArgumentException if a limit is less than 1
     */
    public EdeLimits {
        if (maxBytes < 1 || maxRows < 1 || maxLineLength < 1 || maxFieldLength < 1 || maxColumns < 1) {
            throw new IllegalArgumentException("limits must be positive");
        }
    }
}
