package com.monindo.protocol.bacnet;

/**
 * The device answered with a Reject PDU: it could not parse the request, and it did nothing. Devices give different
 * reasons for the same request, so use the reason for a log, not to make a decision.
 */
public final class BACnetRejectException extends BACnetException {

    private static final long serialVersionUID = 1L;

    private final transient RejectReason reason;

    /**
     * Makes the failure.
     *
     * @param reason the reason of the Reject PDU
     */
    public BACnetRejectException(RejectReason reason) {
        super("request rejected: " + reason);
        this.reason = reason;
    }

    /**
     * The reason of the Reject PDU.
     *
     * @return the reason, such as {@link RejectReason#UNRECOGNIZED_SERVICE}
     */
    public RejectReason reason() {
        return reason;
    }
}
