package com.monindo.protocol.bacnet.ede;

/**
 * Bounds of the EDE reader. A file that exceeds one of them is refused.
 *
 * @param maxBytes       bytes of the input
 * @param maxRows        lines of the file, the first eight rows and empty lines included
 * @param maxLineLength  characters of one line, without its end
 * @param maxFieldLength characters of one field
 * @param maxColumns     fields of one line
 */
public record EdeLimits(long maxBytes, int maxRows, int maxLineLength, int maxFieldLength, int maxColumns) {

    /** 8 MiB, 50 000 rows, lines of 8192 characters, fields of 1024 characters, 32 columns. */
    public static final EdeLimits DEFAULT = new EdeLimits(8L << 20, 50_000, 8192, 1024, 32);

    public EdeLimits {
        if (maxBytes < 1 || maxRows < 1 || maxLineLength < 1 || maxFieldLength < 1 || maxColumns < 1) {
            throw new IllegalArgumentException("limits must be positive");
        }
    }
}
