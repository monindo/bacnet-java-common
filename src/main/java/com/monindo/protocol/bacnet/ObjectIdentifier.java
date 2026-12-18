package com.monindo.protocol.bacnet;

import java.util.Objects;

/**
 * The identifier of a BACnet object: an object type and an instance number. In a device, no two objects have the
 * same identifier.
 *
 * {@snippet class=JavadocSnippetsTest region=object-identifier}
 *
 * <p>On the wire, the identifier is one 32-bit value: the type in the 10 high bits and the instance in the 22 low
 * bits. Instance {@value #WILDCARD_INSTANCE} is the wildcard instance: see {@link #WILDCARD_INSTANCE}.
 *
 * @param type     the object type
 * @param instance the instance number, 0 to {@value #MAX_INSTANCE}
 */
public record ObjectIdentifier(ObjectType type, int instance) {

    /** The largest instance number, 4194303 (2<sup>22</sup> - 1). */
    public static final int MAX_INSTANCE = 0x3F_FFFF;
    /**
     * The wildcard instance, 4194303. A Device object with this instance in a request names the device that receives
     * the request. In a property value, an identifier with this instance names no object.
     */
    public static final int WILDCARD_INSTANCE = MAX_INSTANCE;

    /**
     * Checks the components.
     *
     * @throws NullPointerException     if {@code type} is {@code null}
     * @throws IllegalArgumentException if {@code instance} is outside 0 to {@value #MAX_INSTANCE}
     */
    public ObjectIdentifier {
        Objects.requireNonNull(type, "type");
        if (instance < 0 || instance > MAX_INSTANCE) {
            throw new IllegalArgumentException("object instance out of range 0.." + MAX_INSTANCE + ": " + instance);
        }
    }

    /**
     * The identifier of an object: the same as {@code new ObjectIdentifier(type, instance)}.
     *
     * @param type     the object type
     * @param instance the instance number, 0 to {@value #MAX_INSTANCE}
     * @return the identifier
     * @throws IllegalArgumentException if {@code instance} is outside 0 to {@value #MAX_INSTANCE}
     */
    public static ObjectIdentifier of(ObjectType type, int instance) {
        return new ObjectIdentifier(type, instance);
    }

    /**
     * The identifier of a 32-bit value, as it is on the wire. Each 32-bit value is a valid identifier.
     *
     * @param encoded the value: the type in the 10 high bits, the instance in the 22 low bits
     * @return the identifier
     */
    public static ObjectIdentifier fromEncoded(int encoded) {
        return new ObjectIdentifier(ObjectType.of(encoded >>> 22), encoded & MAX_INSTANCE);
    }

    /**
     * The 32-bit value of this identifier, as it is on the wire.
     *
     * @return the type in the 10 high bits, the instance in the 22 low bits
     */
    public int encoded() {
        return (int) (type.value() << 22) | instance;
    }

    @Override
    public String toString() {
        return type.name() + "," + instance;
    }
}
