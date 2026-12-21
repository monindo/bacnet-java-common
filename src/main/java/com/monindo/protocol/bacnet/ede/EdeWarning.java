package com.monindo.protocol.bacnet.ede;

import java.util.Objects;

/**
 * Something in an EDE set that the reader accepts but reports, such as a keyname used twice. A strict reading refuses
 * the set instead (see {@link EdeReadOptions#strict()}). The record is immutable, and its reason never holds text of
 * the input, so that it can be logged.
 *
 * @param file   the file of the set where the reader found it
 * @param row    the line of the file, from 1; 0 when it is not of one line
 * @param column the field of the line, from 1; 0 when it is not of one field
 * @param reason what the reader found, in English
 */
public record EdeWarning(EdeFile file, int row, int column, String reason) {

    /**
     * Checks the components.
     *
     * @throws NullPointerException     if {@code file} or {@code reason} is {@code null}
     * @throws IllegalArgumentException if {@code row} or {@code column} is negative
     */
    public EdeWarning {
        Objects.requireNonNull(file, "file");
        Objects.requireNonNull(reason, "reason");
        if (row < 0 || column < 0) {
            throw new IllegalArgumentException("row and column must be 0 or more");
        }
    }

    /**
     * The warning as one line of text, in the form of the message of an {@link EdeFormatException}.
     *
     * @return the reason, the place and the file
     */
    @Override
    public String toString() {
        return EdeFormatException.message(file, reason, row, column);
    }
}
