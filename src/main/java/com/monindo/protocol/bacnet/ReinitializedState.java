package com.monindo.protocol.bacnet;

/** The reinitialized-state-of-device values of ReinitializeDevice, in protocol order. */
public enum ReinitializedState {
    COLDSTART, WARMSTART, START_BACKUP, END_BACKUP, START_RESTORE, END_RESTORE, ABORT_RESTORE, ACTIVATE_CHANGES;

    /** The protocol value (0..7). */
    public int value() {
        return ordinal();
    }

    /**
     * The state of a protocol value.
     *
     * @throws IllegalArgumentException outside 0..7
     */
    public static ReinitializedState of(int value) {
        ReinitializedState[] all = values();
        if (value < 0 || value >= all.length) {
            throw new IllegalArgumentException("reinitialized state out of range 0..7: " + value);
        }
        return all[value];
    }
}
