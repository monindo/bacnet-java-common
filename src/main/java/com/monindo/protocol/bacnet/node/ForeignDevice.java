package com.monindo.protocol.bacnet.node;

import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.Objects;

/**
 * Registration as a foreign device: the node has no BBMD on its own subnet and uses a remote one. The node registers
 * when it starts and renews at half the time-to-live. While it is configured, broadcasts go to that BBMD, which
 * distributes them on the BACnet network.
 *
 * @param bbmd       address and UDP port of the BBMD: resolved, and of the family of the node (IPv4 or IPv6)
 * @param timeToLive how long the BBMD keeps the registration without a renewal, whole seconds, 30 to 65535
 */
public record ForeignDevice(InetSocketAddress bbmd, Duration timeToLive) {

    /** The shortest time-to-live: it leaves room for a renewal to be sent again. */
    public static final Duration MIN_TIME_TO_LIVE = Duration.ofSeconds(30);
    /** The longest time-to-live the registration message carries. */
    public static final Duration MAX_TIME_TO_LIVE = Duration.ofSeconds(0xFFFF);

    public ForeignDevice {
        Objects.requireNonNull(bbmd, "bbmd");
        Objects.requireNonNull(timeToLive, "timeToLive");
        if (bbmd.isUnresolved() || bbmd.getPort() == 0) {
            throw new IllegalArgumentException("the BBMD needs a resolved address and a port: " + bbmd);
        }
        if (timeToLive.compareTo(MIN_TIME_TO_LIVE) < 0 || timeToLive.compareTo(MAX_TIME_TO_LIVE) > 0
                || timeToLive.getNano() != 0) {
            throw new IllegalArgumentException("time-to-live must be 30 to 65535 whole seconds: " + timeToLive);
        }
    }
}
