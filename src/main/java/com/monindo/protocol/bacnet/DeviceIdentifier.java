package com.monindo.protocol.bacnet;

/**
 * A BACnet device, named by the instance number of its Device object (0..4194303).
 *
 * @param instance device instance number
 */
public record DeviceIdentifier(int instance) {

    public DeviceIdentifier {
        if (instance < 0 || instance > ObjectIdentifier.MAX_INSTANCE) {
            throw new IllegalArgumentException(
                    "device instance out of range 0.." + ObjectIdentifier.MAX_INSTANCE + ": " + instance);
        }
    }

    /** Shorthand for {@code new DeviceIdentifier(instance)}. */
    public static DeviceIdentifier of(int instance) {
        return new DeviceIdentifier(instance);
    }

    /** The identifier of this device's Device object. */
    public ObjectIdentifier objectIdentifier() {
        return new ObjectIdentifier(ObjectType.DEVICE, instance);
    }

    @Override
    public String toString() {
        return "device," + instance;
    }
}
