package com.monindo.protocol.bacnet;

import java.util.Objects;

/**
 * The answer to an AtomicReadFile request with stream access: octets from a position in the file.
 *
 * @param endOfFile     {@code true} if the data reaches the end of the file
 * @param startPosition the position in the file of the first octet, from 0
 * @param data          the octets that were read
 */
public record FileStreamResult(boolean endOfFile, long startPosition, BACnetValue.OctetString data) {
    /**
     * Checks the components.
     *
     * @throws NullPointerException if {@code data} is {@code null}
     */
    public FileStreamResult {
        Objects.requireNonNull(data, "data");
    }
}
