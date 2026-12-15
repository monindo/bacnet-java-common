package com.monindo.protocol.bacnet;

/** Segmentation capability a device announces in its I-Am (BACnetSegmentation). */
public enum Segmentation {
    /** Transmits and receives segmented messages (0). */
    BOTH,
    /** Transmits segmented messages only (1). */
    TRANSMIT,
    /** Receives segmented messages only (2). */
    RECEIVE,
    /** Neither (3). */
    NONE,
    /** A value outside 0..3. */
    UNKNOWN;

    /** Maps the wire value; values outside 0..3 give {@link #UNKNOWN}. */
    public static Segmentation fromValue(long value) {
        return switch ((int) Math.min(value, 4)) {
            case 0 -> BOTH;
            case 1 -> TRANSMIT;
            case 2 -> RECEIVE;
            case 3 -> NONE;
            default -> UNKNOWN;
        };
    }

    /** {@code true} when the device can send a segmented response. */
    public boolean canTransmit() {
        return this == BOTH || this == TRANSMIT;
    }

    /** {@code true} when the device can receive a segmented request. */
    public boolean canReceive() {
        return this == BOTH || this == RECEIVE;
    }
}
