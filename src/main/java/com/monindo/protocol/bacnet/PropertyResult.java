package com.monindo.protocol.bacnet;

import java.util.Objects;
import java.util.Optional;

/**
 * One result of a ReadPropertyMultiple: the value, or the error the device reported for this property alone.
 * Exactly one of {@link #value()} and {@link #error()} is present.
 */
public record PropertyResult(ObjectIdentifier object, PropertyReference reference, Optional<BACnetValue> value,
                             Optional<BACnetError> error) {

    public PropertyResult {
        Objects.requireNonNull(object, "object");
        Objects.requireNonNull(reference, "reference");
        Objects.requireNonNull(value, "value");
        Objects.requireNonNull(error, "error");
        if (value.isPresent() == error.isPresent()) {
            throw new IllegalArgumentException("exactly one of value and error");
        }
    }

    public static PropertyResult success(ObjectIdentifier object, PropertyReference reference, BACnetValue value) {
        return new PropertyResult(object, reference, Optional.of(value), Optional.empty());
    }

    public static PropertyResult failure(ObjectIdentifier object, PropertyReference reference, BACnetError error) {
        return new PropertyResult(object, reference, Optional.empty(), Optional.of(error));
    }

    public boolean isSuccess() {
        return value.isPresent();
    }
}
