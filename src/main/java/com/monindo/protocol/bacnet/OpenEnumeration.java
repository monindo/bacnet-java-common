package com.monindo.protocol.bacnet;

import java.util.Objects;

/**
 * Base of the BACnet enumerations whose value space is open: values the library does not know (proprietary or from a
 * newer protocol revision) are represented, never rejected or mapped to a nearby known value.
 *
 * <p>Instances are immutable. Two instances are equal when they have the same concrete type and the same numeric
 * value; the name plays no part in equality.
 */
public abstract sealed class OpenEnumeration
        permits ObjectType, PropertyIdentifier, ErrorClass, ErrorCode, RejectReason, AbortReason, EventState, EventType {

    private final long value;
    private final String name;

    OpenEnumeration(long value, String name) {
        this.value = value;
        this.name = name;
    }

    /** The numeric value carried on the wire. */
    public final long value() {
        return value;
    }

    /** {@code true} when the value is listed in the registry of the standard this type was generated from. */
    public final boolean isKnown() {
        return name != null;
    }

    /**
     * The registry name (for example {@code analog-input}), or {@code proprietary-<n>} / {@code unknown-<n>} for a
     * value the registry does not list.
     */
    public final String name() {
        if (name != null) {
            return name;
        }
        return (isProprietary() ? "proprietary-" : "unknown-") + value;
    }

    /** {@code true} when the value is in the proprietary range of this enumeration. */
    public abstract boolean isProprietary();

    static long checkRange(long value, long max, String what) {
        if (value < 0 || value > max) {
            throw new IllegalArgumentException(what + " out of range 0.." + max + ": " + value);
        }
        return value;
    }

    @Override
    public final boolean equals(Object other) {
        return other != null && other.getClass() == getClass() && ((OpenEnumeration) other).value == value;
    }

    @Override
    public final int hashCode() {
        return Objects.hash(getClass().getName(), value);
    }

    @Override
    public final String toString() {
        return name() + "(" + value + ")";
    }
}
