package com.monindo.protocol.bacnet;

/** How an event is reported (BACnetNotifyType), in protocol order. */
public enum NotifyType {
    /** alarm (0). */
    ALARM,
    /** event (1). */
    EVENT,
    /** ack-notification (2). */
    ACK_NOTIFICATION;

    /** The protocol value (0..2). */
    public int value() {
        return ordinal();
    }

    /**
     * The notify type of a protocol value.
     *
     * @throws IllegalArgumentException outside 0..2
     */
    public static NotifyType of(long value) {
        NotifyType[] all = values();
        if (value < 0 || value >= all.length) {
            throw new IllegalArgumentException("notify type out of range 0..2: " + value);
        }
        return all[(int) value];
    }
}
