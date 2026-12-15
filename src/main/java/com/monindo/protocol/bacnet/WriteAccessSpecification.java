package com.monindo.protocol.bacnet;

import java.util.List;
import java.util.Objects;

/**
 * The writes to one object in a WritePropertyMultiple. The device stops at the first failure and keeps the writes
 * before it.
 *
 * @param object object to write
 * @param values values to write, at least one
 */
public record WriteAccessSpecification(ObjectIdentifier object, List<PropertyValue> values) {

    public WriteAccessSpecification {
        Objects.requireNonNull(object, "object");
        values = List.copyOf(values);
        if (values.isEmpty()) {
            throw new IllegalArgumentException("at least one value");
        }
    }

    public static WriteAccessSpecification of(ObjectIdentifier object, PropertyValue... values) {
        return new WriteAccessSpecification(object, List.of(values));
    }
}
