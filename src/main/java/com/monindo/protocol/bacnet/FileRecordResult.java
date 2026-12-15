package com.monindo.protocol.bacnet;

import java.util.List;

/**
 * An AtomicReadFile-ACK for record access.
 *
 * @param endOfFile   the records reach the end of the file
 * @param startRecord number of the first record returned
 * @param records     the records read, one octet string each
 */
public record FileRecordResult(boolean endOfFile, long startRecord, List<BACnetValue.OctetString> records) {
    public FileRecordResult {
        records = List.copyOf(records);
    }
}
