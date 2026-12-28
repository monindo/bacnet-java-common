package com.monindo.protocol.bacnet;

import java.util.Objects;
import java.util.Optional;

/**
 * A property, its value and, as an option, a priority: the datatype {@code BACnetPropertyValue}. A
 * WritePropertyMultiple request, a CreateObject request and a COV notification hold a list of them.
 *
 * @param reference the property, with an array index if any
 * @param value     the value
 * @param priority  the priority of a write, or {@code null} for none: a device then writes a commandable property
 *                  at priority 16. A notification holds a priority only if the device sent one.
 */
public record PropertyValue(PropertyReference reference, BACnetValue value, Priority priority) {

    /**
     * Checks the components.
     *
     * @throws NullPointerException if {@code reference} or {@code value} is {@code null}
     */
    public PropertyValue {
        Objects.requireNonNull(reference, "reference");
        Objects.requireNonNull(value, "value");
    }

    /**
     * A property and its value, without a priority.
     *
     * @param reference the property, with an array index if any
     * @param value     the value
     * @return the property value
     */
    public static PropertyValue of(PropertyReference reference, BACnetValue value) {
        return new PropertyValue(reference, value, null);
    }

    /**
     * The priority, as an {@code Optional}.
     *
     * @return the priority, or empty if there is none
     */
    public Optional<Priority> optionalPriority() {
        return Optional.ofNullable(priority);
    }
}
