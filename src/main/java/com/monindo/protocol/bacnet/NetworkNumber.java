package com.monindo.protocol.bacnet;

/**
 * The number of the local BACnet network.
 *
 * @param number     1..65534
 * @param configured {@code true} when it was configured at its source, {@code false} when that source learned it
 */
public record NetworkNumber(int number, boolean configured) {

    public NetworkNumber {
        if (number < 1 || number > 0xFFFE) {
            throw new IllegalArgumentException("network number out of range 1..65534: " + number);
        }
    }
}
