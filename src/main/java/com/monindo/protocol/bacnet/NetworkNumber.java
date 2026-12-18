package com.monindo.protocol.bacnet;

/**
 * The number of the local BACnet network, as a node knows it.
 *
 * @param number     the network number, 1 to 65534
 * @param configured {@code true} if the application configured the number, {@code false} if the node learned it
 *                   from a router on the network
 */
public record NetworkNumber(int number, boolean configured) {

    /**
     * Checks the number.
     *
     * @throws IllegalArgumentException if {@code number} is outside 1 to 65534
     */
    public NetworkNumber {
        if (number < 1 || number > 0xFFFE) {
            throw new IllegalArgumentException("network number out of range 1..65534: " + number);
        }
    }
}
