package com.monindo.protocol.bacnet;

/**
 * Whether a device can send and receive segmented messages: the enumeration {@code BACnetSegmentation}. A device
 * gives it in its I-Am. A message that is longer than the maximum APDU length of the peer needs segmentation.
 */
public enum Segmentation {
    /** The device sends and receives segmented messages (0). */
    BOTH,
    /** The device sends segmented messages, but does not receive them (1). */
    TRANSMIT,
    /** The device receives segmented messages, but does not send them (2). */
    RECEIVE,
    /** The device does not send or receive segmented messages (3). */
    NONE,
    /** A value outside 0 to 3: the library does not know it, and does not use segmentation with the device. */
    UNKNOWN;

    /**
     * The segmentation of a number.
     *
     * @param value the number on the wire
     * @return the segmentation; {@link #UNKNOWN} for a number outside 0 to 3
     */
    public static Segmentation fromValue(long value) {
        return switch ((int) Math.min(value, 4)) {
            case 0 -> BOTH;
            case 1 -> TRANSMIT;
            case 2 -> RECEIVE;
            case 3 -> NONE;
            default -> UNKNOWN;
        };
    }

    /**
     * Whether the device can send a segmented answer.
     *
     * @return {@code true} for {@link #BOTH} and {@link #TRANSMIT}
     */
    public boolean canTransmit() {
        return this == BOTH || this == TRANSMIT;
    }

    /**
     * Whether the device can receive a segmented request.
     *
     * @return {@code true} for {@link #BOTH} and {@link #RECEIVE}
     */
    public boolean canReceive() {
        return this == BOTH || this == RECEIVE;
    }
}
