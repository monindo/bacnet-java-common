package com.monindo.protocol.bacnet;

/**
 * The priority of a write to a commandable property, such as the Present_Value of an Analog Output. The device keeps
 * one value for each priority, and uses the value of the highest priority that is not NULL. To give a priority
 * back, write {@link BACnetValue.Null} at that priority.
 *
 * <p>Priority 1 is the highest: manual life safety. Priority 16 is the lowest. The library never chooses a priority
 * higher than {@link #LOWEST} on its own.
 *
 * @param level the priority, 1 to 16
 */
public record Priority(int level) {

    /** Priority 16, the lowest: the default of the library for a write. */
    public static final Priority LOWEST = new Priority(16);

    /**
     * Checks the level.
     *
     * @throws IllegalArgumentException if {@code level} is outside 1 to 16
     */
    public Priority {
        if (level < 1 || level > 16) {
            throw new IllegalArgumentException("priority out of range 1..16: " + level);
        }
    }

    /**
     * The priority of this level: the same as {@code new Priority(level)}.
     *
     * @param level the priority, 1 to 16
     * @return the priority
     * @throws IllegalArgumentException if {@code level} is outside 1 to 16
     */
    public static Priority of(int level) {
        return new Priority(level);
    }
}
