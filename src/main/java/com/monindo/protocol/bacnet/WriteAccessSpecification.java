package com.monindo.protocol.bacnet;

import java.util.List;
import java.util.Objects;

/**
 * The writes to one object in a WritePropertyMultiple. A request holds one or more of them. The device does the
 * writes in order, stops at the first failure, and keeps the writes before it.
 *
 * @param object the object to write
 * @param values the values to write, at least one, in order; the record keeps an unmodifiable copy
 */
public record WriteAccessSpecification(ObjectIdentifier object, List<PropertyValue> values) {

    /**
     * Checks the components and copies the list.
     *
     * @throws NullPointerException     if a component or a value is {@code null}
     * @throws IllegalArgumentException if {@code values} is empty
     */
    public WriteAccessSpecification {
        Objects.requireNonNull(object, "object");
        values = List.copyOf(values);
        if (values.isEmpty()) {
            throw new IllegalArgumentException("at least one value");
        }
    }

    /**
     * The writes to one object.
     *
     * @param object the object to write
     * @param values the values to write, at least one
     * @return the specification
     * @throws IllegalArgumentException if {@code values} is empty
     */
    public static WriteAccessSpecification of(ObjectIdentifier object, PropertyValue... values) {
        return new WriteAccessSpecification(object, List.of(values));
    }
}
