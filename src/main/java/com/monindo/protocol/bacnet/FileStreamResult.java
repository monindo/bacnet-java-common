package com.monindo.protocol.bacnet;

import java.util.Objects;

/**
 * An AtomicReadFile-ACK for stream access.
 *
 * @param endOfFile     the data reaches the end of the file
 * @param startPosition position of the first octet returned
 * @param data          the octets read
 */
public record FileStreamResult(boolean endOfFile, long startPosition, BACnetValue.OctetString data) {
    public FileStreamResult {
        Objects.requireNonNull(data, "data");
    }
}
