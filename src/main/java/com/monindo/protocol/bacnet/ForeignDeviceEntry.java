package com.monindo.protocol.bacnet;

import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.Objects;

/**
 * One entry of the Foreign Device Table of a BBMD: a device on another subnet that registered to get the broadcasts.
 *
 * @param address    the address of the foreign device, as the BBMD sees it
 * @param timeToLive the time to live that the device asked for when it registered
 * @param remaining  the time left before the BBMD removes the entry, with its grace period of 30 s
 */
public record ForeignDeviceEntry(InetSocketAddress address, Duration timeToLive, Duration remaining) {

    /**
     * Checks the components.
     *
     * @throws NullPointerException if a component is {@code null}
     */
    public ForeignDeviceEntry {
        Objects.requireNonNull(address, "address");
        Objects.requireNonNull(timeToLive, "timeToLive");
        Objects.requireNonNull(remaining, "remaining");
    }
}
