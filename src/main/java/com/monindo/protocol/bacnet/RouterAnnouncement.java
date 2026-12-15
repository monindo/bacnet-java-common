package com.monindo.protocol.bacnet;

import java.util.List;
import java.util.Objects;

/**
 * What a router said it reaches (I-Am-Router-To-Network).
 *
 * @param router   the router's address on the local network
 * @param networks the network numbers reachable through it
 */
public record RouterAnnouncement(BACnetAddress router, List<Integer> networks) {

    public RouterAnnouncement {
        Objects.requireNonNull(router, "router");
        networks = List.copyOf(networks);
    }
}
