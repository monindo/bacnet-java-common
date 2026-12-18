package com.monindo.protocol.bacnet;

import java.util.List;

/**
 * The answer to an AtomicReadFile request with record access: records from a position in the file.
 *
 * @param endOfFile   {@code true} if the records reach the end of the file
 * @param startRecord the number of the first record, from 0
 * @param records     the records that were read, one octet string each; the record keeps an unmodifiable copy
 */
public record FileRecordResult(boolean endOfFile, long startRecord, List<BACnetValue.OctetString> records) {
    /**
     * Copies the list.
     *
     * @throws NullPointerException if {@code records} or one of its elements is {@code null}
     */
    public FileRecordResult {
        records = List.copyOf(records);
    }
}
