package com.monindo.protocol.bacnet;

import java.util.Objects;
import java.util.Optional;

/**
 * A property reference with a value, and for writes an optional priority (BACnetPropertyValue).
 *
 * @param reference property and optional array index
 * @param value     the value
 * @param priority  write priority, or {@code null} (writes then use the client's default priority; notifications
 *                  carry it only when the device sends it)
 */
public record PropertyValue(PropertyReference reference, BACnetValue value, Priority priority) {

    public PropertyValue {
        Objects.requireNonNull(reference, "reference");
        Objects.requireNonNull(value, "value");
    }

    /** A value with no priority. */
    public static PropertyValue of(PropertyReference reference, BACnetValue value) {
        return new PropertyValue(reference, value, null);
    }

    public Optional<Priority> optionalPriority() {
        return Optional.ofNullable(priority);
    }
}
