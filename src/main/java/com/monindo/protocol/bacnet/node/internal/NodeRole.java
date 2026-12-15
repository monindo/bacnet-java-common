package com.monindo.protocol.bacnet.node.internal;

import com.monindo.protocol.bacnet.BACnetAddress;
import com.monindo.protocol.bacnet.NetworkNumber;
import com.monindo.protocol.bacnet.apdu.Apdu;
import com.monindo.protocol.bacnet.diagnostics.DiagnosticEvent.Kind;
import com.monindo.protocol.bacnet.tsm.TsmEvents;
import java.util.List;

/**
 * What a node needs from the client or the server attached to it. The receive methods are called on a receive thread
 * (one at a time) and must not block. Transport events that concern the whole node go to one role only: the server when
 * there is one.
 */
public interface NodeRole {

    /** One datagram reached the node (told to every role). */
    void datagramReceived();

    /** A datagram was dropped without an event. */
    void datagramDropped();

    /** A datagram was dropped: count it and report it. */
    void drop(Kind kind, BACnetAddress peer, String detail);

    /** A socket or link error: count it and report it. */
    void networkError(BACnetAddress peer, String detail);

    /** The socket or link could not be opened: count it (the caller gets the exception). */
    void openFailed();

    /** The link changed state. */
    void stateChanged(String detail);

    /** Answers a BBMD function with the NAK {@code code}: this node is not a BBMD. */
    void bvlcNak(int code, BACnetAddress to);

    /** A confirmed request for this role. */
    void confirmedRequest(BACnetAddress source, Apdu.ConfirmedRequest request);

    /** An unconfirmed request for this role. */
    void unconfirmedRequest(BACnetAddress source, Apdu.UnconfirmedRequest request);

    /** Where the events of this role's transactions go. */
    TsmEvents tsmEvents();

    /** A router announced the networks it reaches. */
    default void routerAnnounced(BACnetAddress router, List<Integer> networks) {
    }

    /** A device reported the local network number. */
    default void networkNumberReported(NetworkNumber reported) {
    }

    /** The node is closing: close this role. */
    void nodeClosing();
}
