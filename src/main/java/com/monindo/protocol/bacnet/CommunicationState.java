package com.monindo.protocol.bacnet;

/**
 * The enable-disable values of DeviceCommunicationControl, in protocol order.
 * The client sends them; the server reports the state they set.
 */
public enum CommunicationState {
    /** Normal operation (enable, 0). */
    ENABLED,
    /**
     * The device drops every request except DeviceCommunicationControl and ReinitializeDevice and initiates nothing
     * (disable, 1). Deprecated from protocol revision 20: a newer device refuses it with services/service-request-denied.
     */
    DISABLED,
    /**
     * The device answers requests, Who-Is with I-Am included, but initiates nothing else (disable-initiation, 2).
     */
    INITIATION_DISABLED;

    /** The protocol value of enable-disable (0..2). */
    public int value() {
        return ordinal();
    }

    /**
     * The state of a protocol value.
     *
     * @throws IllegalArgumentException outside 0..2
     */
    public static CommunicationState of(int value) {
        CommunicationState[] all = values();
        if (value < 0 || value >= all.length) {
            throw new IllegalArgumentException("enable-disable out of range 0..2: " + value);
        }
        return all[value];
    }
}
