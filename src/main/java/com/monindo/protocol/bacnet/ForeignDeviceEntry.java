package com.monindo.protocol.bacnet;

import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.Objects;

/**
 * One entry of a Foreign Device Table.
 *
 * @param address    where the foreign device is, as the BBMD sees it
 * @param timeToLive what the device asked for when it registered
 * @param remaining  what is left, including the 30 s grace period of the BBMD
 */
public record ForeignDeviceEntry(InetSocketAddress address, Duration timeToLive, Duration remaining) {

    public ForeignDeviceEntry {
        Objects.requireNonNull(address, "address");
        Objects.requireNonNull(timeToLive, "timeToLive");
        Objects.requireNonNull(remaining, "remaining");
    }
}
