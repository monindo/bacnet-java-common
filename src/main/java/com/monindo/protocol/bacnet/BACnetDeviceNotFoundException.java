package com.monindo.protocol.bacnet;

/**
 * No address is known for the device, and no I-Am answered the Who-Is that was sent to find it. Nothing was sent to
 * the device.
 */
public final class BACnetDeviceNotFoundException extends BACnetException {

    private static final long serialVersionUID = 1L;

    private final transient DeviceIdentifier device;

    /**
     * Makes the failure.
     *
     * @param device the device that did not answer
     */
    public BACnetDeviceNotFoundException(DeviceIdentifier device) {
        super("no I-Am from " + device);
        this.device = device;
    }

    /**
     * The device that did not answer.
     *
     * @return the device
     */
    public DeviceIdentifier device() {
        return device;
    }
}
