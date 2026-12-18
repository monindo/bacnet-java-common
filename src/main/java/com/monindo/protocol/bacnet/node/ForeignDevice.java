package com.monindo.protocol.bacnet.node;

import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.Objects;

/**
 * The registration of a node as a foreign device: the node has no BBMD on its own subnet, and uses a BBMD on another
 * subnet. The node registers when it starts, and renews the registration at half the time to live. The node sends its
 * broadcasts to that BBMD, which distributes them on the BACnet network.
 *
 * {@snippet class=JavadocSnippetsTest region=foreign-device}
 *
 * @param bbmd       address and UDP port of the BBMD: resolved, and of the family of the node (IPv4 or IPv6)
 * @param timeToLive how long the BBMD keeps the registration without a renewal, whole seconds, 30 to 65535
 */
public record ForeignDevice(InetSocketAddress bbmd, Duration timeToLive) {

    /** The shortest time to live, 30 s: it leaves time to send a renewal again. */
    public static final Duration MIN_TIME_TO_LIVE = Duration.ofSeconds(30);
    /** The longest time to live that the registration message can hold, 65535 s. */
    public static final Duration MAX_TIME_TO_LIVE = Duration.ofSeconds(0xFFFF);

    /**
     * Checks the components.
     *
     * @throws NullPointerException     if a component is {@code null}
     * @throws IllegalArgumentException if the address is not resolved or has no port, or if the time to live is not
     *                                  a whole number of seconds from 30 to 65535
     */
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
