package com.monindo.protocol.bacnet;

/**
 * Command priority of a write to a commandable property, 1 (highest, manual life safety) to 16 (lowest).
 *
 * <p>The library never picks priority 1 on its own; its default is {@link #LOWEST}.
 *
 * @param level 1..16
 */
public record Priority(int level) {

    /** Priority 16, the library default for writes. */
    public static final Priority LOWEST = new Priority(16);

    public Priority {
        if (level < 1 || level > 16) {
            throw new IllegalArgumentException("priority out of range 1..16: " + level);
        }
    }

    /** Shorthand for {@code new Priority(level)}. */
    public static Priority of(int level) {
        return new Priority(level);
    }
}
