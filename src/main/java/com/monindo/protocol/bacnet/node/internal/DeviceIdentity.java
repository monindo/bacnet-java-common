package com.monindo.protocol.bacnet.node.internal;

/**
 * The validated identity of the device a node is. {@code description} and {@code location} are {@code null} when the
 * Device object has no such property.
 */
public record DeviceIdentity(int instance, String name, int vendorId, String vendorName, String modelName,
                             String firmwareRevision, String applicationSoftwareVersion, String description,
                             String location) {

    /** Longest text property of the Device object. */
    public static final int MAX_TEXT = 255;
}
