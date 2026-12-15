package com.monindo.protocol.bacnet;

import java.util.Objects;

/**
 * BACnet object identifier: an object type and an instance number (0..4194303).
 *
 * <p>On the wire it is one 32-bit value, type in the 10 high bits and instance in the 22 low bits.
 * Instance {@value #WILDCARD_INSTANCE} is the "uninitialised / wildcard" instance.
 *
 * @param type     object type, never {@code null}
 * @param instance instance number, 0..{@value #MAX_INSTANCE}
 */
public record ObjectIdentifier(ObjectType type, int instance) {

    /** Largest instance number. */
    public static final int MAX_INSTANCE = 0x3F_FFFF;
    /** Wildcard instance: designates the local device in ReadProperty or "no object". */
    public static final int WILDCARD_INSTANCE = MAX_INSTANCE;

    public ObjectIdentifier {
        Objects.requireNonNull(type, "type");
        if (instance < 0 || instance > MAX_INSTANCE) {
            throw new IllegalArgumentException("object instance out of range 0.." + MAX_INSTANCE + ": " + instance);
        }
    }

    /** Shorthand for {@code new ObjectIdentifier(ObjectType.of(type), instance)}. */
    public static ObjectIdentifier of(ObjectType type, int instance) {
        return new ObjectIdentifier(type, instance);
    }

    /** Decodes the 32-bit wire value. Every 32-bit value is a valid identifier. */
    public static ObjectIdentifier fromEncoded(int encoded) {
        return new ObjectIdentifier(ObjectType.of(encoded >>> 22), encoded & MAX_INSTANCE);
    }

    /** The 32-bit wire value. */
    public int encoded() {
        return (int) (type.value() << 22) | instance;
    }

    @Override
    public String toString() {
        return type.name() + "," + instance;
    }
}
