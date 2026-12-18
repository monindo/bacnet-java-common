package com.monindo.protocol.bacnet;

import java.util.Objects;
import java.util.Optional;

/**
 * The result of one property in a ReadPropertyMultiple: its value, or the error that the device gave for this
 * property alone. Exactly one of {@link #value()} and {@link #error()} is present. The other properties of the same
 * request can succeed.
 *
 * @param object    the object of the property
 * @param reference the property, with an array index if any
 * @param value     the value, or empty if the read of this property failed
 * @param error     the error, or empty if the read succeeded
 */
public record PropertyResult(ObjectIdentifier object, PropertyReference reference, Optional<BACnetValue> value,
                             Optional<BACnetError> error) {

    /**
     * Checks the components.
     *
     * @throws NullPointerException     if a component is {@code null}
     * @throws IllegalArgumentException if {@code value} and {@code error} are both present or both empty
     */
    public PropertyResult {
        Objects.requireNonNull(object, "object");
        Objects.requireNonNull(reference, "reference");
        Objects.requireNonNull(value, "value");
        Objects.requireNonNull(error, "error");
        if (value.isPresent() == error.isPresent()) {
            throw new IllegalArgumentException("exactly one of value and error");
        }
    }

    /**
     * A result with a value.
     *
     * @param object    the object of the property
     * @param reference the property, with an array index if any
     * @param value     the value
     * @return the result
     */
    public static PropertyResult success(ObjectIdentifier object, PropertyReference reference, BACnetValue value) {
        return new PropertyResult(object, reference, Optional.of(value), Optional.empty());
    }

    /**
     * A result with an error.
     *
     * @param object    the object of the property
     * @param reference the property, with an array index if any
     * @param error     the error
     * @return the result
     */
    public static PropertyResult failure(ObjectIdentifier object, PropertyReference reference, BACnetError error) {
        return new PropertyResult(object, reference, Optional.empty(), Optional.of(error));
    }

    /**
     * Whether the read of this property succeeded.
     *
     * @return {@code true} if {@link #value()} is present
     */
    public boolean isSuccess() {
        return value.isPresent();
    }
}
