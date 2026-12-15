package com.monindo.protocol.bacnet;

import java.util.List;
import java.util.Objects;

/**
 * The properties of one object to read with ReadPropertyMultiple.
 *
 * @param object     object to read
 * @param properties properties, in the order the results are expected; at least one
 */
public record ReadAccessSpecification(ObjectIdentifier object, List<PropertyReference> properties) {

    public ReadAccessSpecification {
        Objects.requireNonNull(object, "object");
        properties = List.copyOf(properties);
        if (properties.isEmpty()) {
            throw new IllegalArgumentException("at least one property");
        }
    }

    public static ReadAccessSpecification of(ObjectIdentifier object, PropertyReference... properties) {
        return new ReadAccessSpecification(object, List.of(properties));
    }

    public static ReadAccessSpecification of(ObjectIdentifier object, PropertyIdentifier... properties) {
        return new ReadAccessSpecification(object,
                java.util.Arrays.stream(properties).map(PropertyReference::of).toList());
    }
}
