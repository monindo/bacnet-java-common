package com.monindo.protocol.bacnet;

/**
 * The communication state that a DeviceCommunicationControl request sets: the parameter {@code enable-disable}. A
 * device that is not enabled still answers DeviceCommunicationControl and ReinitializeDevice.
 */
public enum CommunicationState {
    /** Normal communication: {@code enable} (0). */
    ENABLED,
    /**
     * The device ignores each request except DeviceCommunicationControl and ReinitializeDevice, and sends nothing on
     * its own: {@code disable} (1). The standard deprecates this state from protocol revision 20: a newer device
     * refuses it with the error {@code services}, {@code service-request-denied}.
     */
    DISABLED,
    /**
     * The device answers requests, also Who-Is with I-Am, but sends nothing else on its own:
     * {@code disable-initiation} (2).
     */
    INITIATION_DISABLED;

    /**
     * The number of this state on the wire.
     *
     * @return 0 to 2
     */
    public int value() {
        return ordinal();
    }

    /**
     * The state of a number.
     *
     * @param value the number, 0 to 2
     * @return the state
     * @throws IllegalArgumentException if {@code value} is outside 0 to 2
     */
    public static CommunicationState of(int value) {
        CommunicationState[] all = values();
        if (value < 0 || value >= all.length) {
            throw new IllegalArgumentException("enable-disable out of range 0..2: " + value);
        }
        return all[value];
    }
}
