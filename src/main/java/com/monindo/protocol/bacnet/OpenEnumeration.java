package com.monindo.protocol.bacnet;

import java.util.Objects;

/**
 * The base of the BACnet enumerations that are open, such as {@link ObjectType} and {@link PropertyIdentifier}. An
 * open enumeration keeps a value that the library does not know: a proprietary value, or a value of a later revision
 * of the standard. The library never refuses such a value and never changes it to a known value.
 *
 * <p>Instances are immutable and thread-safe. Two instances are equal when they are of the same class and have the
 * same number; the name has no effect on equality. Compare them with {@code equals}, not with {@code ==}: a value
 * without a constant is a new instance each time.
 */
public abstract sealed class OpenEnumeration
        permits ObjectType, PropertyIdentifier, ErrorClass, ErrorCode, RejectReason, AbortReason, EventState, EventType {

    private final long value;
    private final String name;

    OpenEnumeration(long value, String name) {
        this.value = value;
        this.name = name;
    }

    /**
     * The number of this value on the wire.
     *
     * @return the number, 0 or more
     */
    public final long value() {
        return value;
    }

    /**
     * Whether this value has a constant in its class.
     *
     * @return {@code true} for a value of the standard that the library knows
     */
    public final boolean isKnown() {
        return name != null;
    }

    /**
     * The name of this value.
     *
     * @return the name that the standard uses, such as {@code analog-input}; for a value without a constant,
     *         {@code proprietary-}<i>n</i> or {@code unknown-}<i>n</i>, where <i>n</i> is the number
     */
    public final String name() {
        if (name != null) {
            return name;
        }
        return (isProprietary() ? "proprietary-" : "unknown-") + value;
    }

    /**
     * Whether this value is in the proprietary range of its enumeration. A vendor defines what a proprietary value
     * means.
     *
     * @return {@code true} if the number is in the proprietary range
     */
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
