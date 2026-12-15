package com.monindo.protocol.bacnet.node.internal;

import com.monindo.protocol.bacnet.BACnetTransportException;
import com.monindo.protocol.bacnet.transport.Link;
import com.monindo.protocol.bacnet.transport.sc.ScLink;

/**
 * Opens the data link of a node in place of the node's own BACnet/IP or BACnet/SC link: a BACnet/SC server does so for what
 * the node does not have (hub function, direct-connection listener, Network Port).
 */
@FunctionalInterface
public interface LinkOpener {

    /** A started link that hands what it receives to {@link DefaultBACnetNode#onFrame}. */
    Link open(DefaultBACnetNode node) throws BACnetTransportException;

    /** What a BACnet/SC opener does with the link before it connects to the hub. */
    @FunctionalInterface
    interface Preparation {
        void accept(ScLink link) throws BACnetTransportException;
    }
}
