package com.monindo.protocol.bacnet;

import java.util.List;
import java.util.Objects;

/**
 * The properties of one object that a ReadPropertyMultiple reads. A request holds one or more of them.
 *
 * <p>The special properties {@link PropertyIdentifier#ALL}, {@link PropertyIdentifier#REQUIRED} and
 * {@link PropertyIdentifier#OPTIONAL} read a group of properties.
 *
 * @param object     the object to read
 * @param properties the properties, at least one, in the order of the results; the record keeps an unmodifiable
 *                   copy
 */
public record ReadAccessSpecification(ObjectIdentifier object, List<PropertyReference> properties) {

    /**
     * Checks the components and copies the list.
     *
     * @throws NullPointerException     if a component or a property is {@code null}
     * @throws IllegalArgumentException if {@code properties} is empty
     */
    public ReadAccessSpecification {
        Objects.requireNonNull(object, "object");
        properties = List.copyOf(properties);
        if (properties.isEmpty()) {
            throw new IllegalArgumentException("at least one property");
        }
    }

    /**
     * The properties of one object, with array indexes.
     *
     * @param object     the object to read
     * @param properties the properties, at least one
     * @return the specification
     * @throws IllegalArgumentException if {@code properties} is empty
     */
    public static ReadAccessSpecification of(ObjectIdentifier object, PropertyReference... properties) {
        return new ReadAccessSpecification(object, List.of(properties));
    }

    /**
     * The whole values of some properties of one object.
     *
     * @param object     the object to read
     * @param properties the properties, at least one
     * @return the specification
     * @throws IllegalArgumentException if {@code properties} is empty
     */
    public static ReadAccessSpecification of(ObjectIdentifier object, PropertyIdentifier... properties) {
        return new ReadAccessSpecification(object,
                java.util.Arrays.stream(properties).map(PropertyReference::of).toList());
    }
}
