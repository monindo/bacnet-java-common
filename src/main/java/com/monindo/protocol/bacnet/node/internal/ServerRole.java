package com.monindo.protocol.bacnet.node.internal;

import com.monindo.protocol.bacnet.BACnetAddress;
import com.monindo.protocol.bacnet.apdu.Apdu;
import java.net.InetSocketAddress;

/** The server attached to a node: it also sends segmented answers and filters its peers. */
public interface ServerRole extends NodeRole {

    /** Whether the server serves this UDP peer. */
    boolean peerAllowed(InetSocketAddress source);

    /** Whether the server has a peer filter: then a routed peer needs a requester address that it allows. */
    default boolean filtersPeers() {
        return false;
    }

    /** An unconfirmed request, with how far it was sent. */
    default void unconfirmedRequest(BACnetAddress source, Apdu.UnconfirmedRequest request, Reach reach) {
        unconfirmedRequest(source, request);
    }

    /**
     * Whether the server takes the event notifications of other devices. It then answers the confirmed ones, and a
     * client on the same node also receives each notification.
     */
    default boolean takesEventNotifications() {
        return false;
    }

    /** A Segment-ACK of a requester, for a segmented answer being sent. */
    void segmentAck(BACnetAddress source, Apdu.SegmentAck ack);

    /** A requester's Abort. */
    void requesterAbort(BACnetAddress source, int invokeId);
}
