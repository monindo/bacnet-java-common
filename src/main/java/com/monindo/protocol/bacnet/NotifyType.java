package com.monindo.protocol.bacnet;

/**
 * How an object reports a transition: the enumeration {@code BACnetNotifyType}. An alarm needs an acknowledgment if
 * the object asks for it; an event does not.
 */
public enum NotifyType {
    /** An alarm (0). */
    ALARM,
    /** An event (1). */
    EVENT,
    /** The notification that an alarm or an event was acknowledged (2). */
    ACK_NOTIFICATION;

    /**
     * The number of this notify type on the wire.
     *
     * @return 0 to 2
     */
    public int value() {
        return ordinal();
    }

    /**
     * The notify type of a number.
     *
     * @param value the number, 0 to 2
     * @return the notify type
     * @throws IllegalArgumentException if {@code value} is outside 0 to 2
     */
    public static NotifyType of(long value) {
        NotifyType[] all = values();
        if (value < 0 || value >= all.length) {
            throw new IllegalArgumentException("notify type out of range 0..2: " + value);
        }
        return all[(int) value];
    }
}
