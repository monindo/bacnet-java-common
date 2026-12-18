package com.monindo.protocol.bacnet;

/**
 * A BACnet device, by the instance number of its Device object. The instance is unique in a BACnet internetwork, so
 * it names the device on all networks.
 *
 * @param instance the device instance, 0 to {@value ObjectIdentifier#MAX_INSTANCE}
 */
public record DeviceIdentifier(int instance) {

    /**
     * Checks the instance.
     *
     * @throws IllegalArgumentException if {@code instance} is outside 0 to {@value ObjectIdentifier#MAX_INSTANCE}
     */
    public DeviceIdentifier {
        if (instance < 0 || instance > ObjectIdentifier.MAX_INSTANCE) {
            throw new IllegalArgumentException(
                    "device instance out of range 0.." + ObjectIdentifier.MAX_INSTANCE + ": " + instance);
        }
    }

    /**
     * The device with this instance: the same as {@code new DeviceIdentifier(instance)}.
     *
     * @param instance the device instance, 0 to {@value ObjectIdentifier#MAX_INSTANCE}
     * @return the device
     * @throws IllegalArgumentException if {@code instance} is out of range
     */
    public static DeviceIdentifier of(int instance) {
        return new DeviceIdentifier(instance);
    }

    /**
     * The identifier of the Device object of this device.
     *
     * @return the identifier, of type {@link ObjectType#DEVICE}
     */
    public ObjectIdentifier objectIdentifier() {
        return new ObjectIdentifier(ObjectType.DEVICE, instance);
    }

    @Override
    public String toString() {
        return "device," + instance;
    }
}
