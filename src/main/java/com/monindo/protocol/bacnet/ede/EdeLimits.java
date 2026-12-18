package com.monindo.protocol.bacnet.ede;

/**
 * The limits of the EDE reader. The reader refuses a file that exceeds one of them.
 *
 * @param maxBytes       the largest number of bytes of the input, 1 or more
 * @param maxRows        the largest number of lines of the file, with the eight rows of header and the empty lines;
 *                       1 or more
 * @param maxLineLength  the largest number of characters of one line, without its end; 1 or more
 * @param maxFieldLength the largest number of characters of one field, 1 or more
 * @param maxColumns     the largest number of fields of one line, 1 or more
 */
public record EdeLimits(long maxBytes, int maxRows, int maxLineLength, int maxFieldLength, int maxColumns) {

    /** The default limits: 8 MiB, 50000 rows, lines of 8192 characters, fields of 1024 characters, 32 columns. */
    public static final EdeLimits DEFAULT = new EdeLimits(8L << 20, 50_000, 8192, 1024, 32);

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
