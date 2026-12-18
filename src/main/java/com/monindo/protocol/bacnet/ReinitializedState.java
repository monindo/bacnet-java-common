package com.monindo.protocol.bacnet;

/**
 * What a ReinitializeDevice request asks the device to do: the parameter {@code reinitialized-state-of-device}. A
 * device can refuse a state that it does not support.
 */
public enum ReinitializedState {
    /** Restart, and set the device to its initial state: {@code coldstart} (0). */
    COLDSTART,
    /** Restart, and keep the state of the device: {@code warmstart} (1). */
    WARMSTART,
    /** Prepare a backup of the configuration: {@code start-backup} (2). */
    START_BACKUP,
    /** The backup is complete: {@code end-backup} (3). */
    END_BACKUP,
    /** Prepare a restore of the configuration: {@code start-restore} (4). */
    START_RESTORE,
    /** The restore is complete: {@code end-restore} (5). */
    END_RESTORE,
    /** Stop the restore: {@code abort-restore} (6). */
    ABORT_RESTORE,
    /** Apply the changes that wait for an activation, such as network settings: {@code activate-changes} (7). */
    ACTIVATE_CHANGES;

    /**
     * The number of this state on the wire.
     *
     * @return 0 to 7
     */
    public int value() {
        return ordinal();
    }

    /**
     * The state of a number.
     *
     * @param value the number, 0 to 7
     * @return the state
     * @throws IllegalArgumentException if {@code value} is outside 0 to 7
     */
    public static ReinitializedState of(int value) {
        ReinitializedState[] all = values();
        if (value < 0 || value >= all.length) {
            throw new IllegalArgumentException("reinitialized state out of range 0..7: " + value);
        }
        return all[value];
    }
}
