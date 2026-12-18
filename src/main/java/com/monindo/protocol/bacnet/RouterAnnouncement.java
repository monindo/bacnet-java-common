package com.monindo.protocol.bacnet;

import java.util.List;
import java.util.Objects;

/**
 * The networks that a router said it reaches, in an I-Am-Router-To-Network message.
 *
 * @param router   the address of the router on the local network
 * @param networks the numbers of the networks that the router reaches; the record keeps an unmodifiable copy
 */
public record RouterAnnouncement(BACnetAddress router, List<Integer> networks) {

    /**
     * Checks the router, and copies the list.
     *
     * @throws NullPointerException if a component or a network number is {@code null}
     */
    public RouterAnnouncement {
        Objects.requireNonNull(router, "router");
        networks = List.copyOf(networks);
    }
}
