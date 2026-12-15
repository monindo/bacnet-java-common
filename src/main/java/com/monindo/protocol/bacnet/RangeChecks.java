package com.monindo.protocol.bacnet;

/** Argument checks of {@link RangeSpec} (a class, so that the nested records can share them). */
final class RangeChecks {

    private RangeChecks() {
    }

    static void unsigned32(long value, String what) {
        if (value < 0 || value > 0xFFFF_FFFFL) {
            throw new IllegalArgumentException(what + " out of range 0..4294967295: " + value);
        }
    }

    static void count(int count) {
        if (count == 0 || count < Short.MIN_VALUE || count > Short.MAX_VALUE) {
            throw new IllegalArgumentException("count must be -32768..32767 and not 0: " + count);
        }
    }
}
