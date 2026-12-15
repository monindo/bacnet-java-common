package com.monindo.protocol.bacnet;

/** No address is known for the device and no I-Am answered the Who-Is sent for it. */
public final class BACnetDeviceNotFoundException extends BACnetException {

    private static final long serialVersionUID = 1L;

    private final transient DeviceIdentifier device;

    public BACnetDeviceNotFoundException(DeviceIdentifier device) {
        super("no I-Am from " + device);
        this.device = device;
    }

    public DeviceIdentifier device() {
        return device;
    }
}
