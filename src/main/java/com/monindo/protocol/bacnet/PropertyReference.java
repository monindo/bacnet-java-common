package com.monindo.protocol.bacnet;

import java.util.Objects;
import java.util.OptionalLong;

/**
 * A property, and as an option one element of it if the property is an array.
 *
 * <ul>
 *   <li>Without an array index, the reference names the whole property.</li>
 *   <li>With array index 0, it names the number of elements of the array.</li>
 *   <li>With array index 1 or more, it names that element. The first element is 1.</li>
 * </ul>
 *
 * <p>Instances are immutable. Two references are equal when the property and the array index are equal.
 */
public final class PropertyReference {

    /** The largest array index, 4294967295 (an Unsigned32). */
    public static final long MAX_ARRAY_INDEX = 0xFFFF_FFFFL;
    private static final long NONE = -1;

    private final PropertyIdentifier property;
    private final long arrayIndex;

    private PropertyReference(PropertyIdentifier property, long arrayIndex) {
        this.property = Objects.requireNonNull(property, "property");
        this.arrayIndex = arrayIndex;
    }

    /**
     * The whole property.
     *
     * @param property the property
     * @return the reference, without an array index
     */
    public static PropertyReference of(PropertyIdentifier property) {
        return new PropertyReference(property, NONE);
    }

    /**
     * One element of an array property.
     *
     * @param property the property
     * @param index    the array index: 0 for the number of elements, 1 or more for an element
     * @return the reference
     * @throws IllegalArgumentException if {@code index} is outside 0 to {@value #MAX_ARRAY_INDEX}
     */
    public static PropertyReference of(PropertyIdentifier property, long index) {
        if (index < 0 || index > MAX_ARRAY_INDEX) {
            throw new IllegalArgumentException("array index out of range 0.." + MAX_ARRAY_INDEX + ": " + index);
        }
        return new PropertyReference(property, index);
    }

    /**
     * The property.
     *
     * @return the property
     */
    public PropertyIdentifier property() {
        return property;
    }

    /**
     * The array index.
     *
     * @return the index, 0 to {@value #MAX_ARRAY_INDEX}, or empty for the whole property
     */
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
