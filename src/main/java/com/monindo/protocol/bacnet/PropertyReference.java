package com.monindo.protocol.bacnet;

import java.util.Objects;
import java.util.OptionalLong;

/**
 * A property, optionally narrowed to one array element. Array index 0 designates the array length;
 * no index means the whole property.
 */
public final class PropertyReference {

    /** Largest array index (Unsigned32). */
    public static final long MAX_ARRAY_INDEX = 0xFFFF_FFFFL;
    private static final long NONE = -1;

    private final PropertyIdentifier property;
    private final long arrayIndex;

    private PropertyReference(PropertyIdentifier property, long arrayIndex) {
        this.property = Objects.requireNonNull(property, "property");
        this.arrayIndex = arrayIndex;
    }

    /** The whole property. */
    public static PropertyReference of(PropertyIdentifier property) {
        return new PropertyReference(property, NONE);
    }

    /** One array element ({@code index} 0 = array length). */
    public static PropertyReference of(PropertyIdentifier property, long index) {
        if (index < 0 || index > MAX_ARRAY_INDEX) {
            throw new IllegalArgumentException("array index out of range 0.." + MAX_ARRAY_INDEX + ": " + index);
        }
        return new PropertyReference(property, index);
    }

    public PropertyIdentifier property() {
        return property;
    }

    public OptionalLong arrayIndex() {
        return arrayIndex == NONE ? OptionalLong.empty() : OptionalLong.of(arrayIndex);
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof PropertyReference r && r.property.equals(property) && r.arrayIndex == arrayIndex;
    }

    @Override
    public int hashCode() {
        return Objects.hash(property, arrayIndex);
    }

    @Override
    public String toString() {
        return arrayIndex == NONE ? property.name() : property.name() + "[" + arrayIndex + "]";
    }
}
