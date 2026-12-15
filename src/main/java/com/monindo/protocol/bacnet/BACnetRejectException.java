package com.monindo.protocol.bacnet;

/**
 * The device answered with a Reject PDU: it could not parse the request and executed nothing. Devices differ on which
 * reason they pick for the same request; do not branch on it.
 */
public final class BACnetRejectException extends BACnetException {

    private static final long serialVersionUID = 1L;

    private final transient RejectReason reason;

    public BACnetRejectException(RejectReason reason) {
        super("request rejected: " + reason);
        this.reason = reason;
    }

    public RejectReason reason() {
        return reason;
    }
}
