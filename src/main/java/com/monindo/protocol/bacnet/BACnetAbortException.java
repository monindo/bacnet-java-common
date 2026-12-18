package com.monindo.protocol.bacnet;

/**
 * A device, or this side, ended the transaction with an Abort PDU. {@link #fromServer()} tells which side sent it.
 * A request that was aborted can have been done or not: read the value again to know.
 */
public final class BACnetAbortException extends BACnetException {

    private static final long serialVersionUID = 1L;

    private final transient AbortReason reason;
    /** {@code true} if the device sent the Abort PDU, {@code false} if this side sent it. */
    private final boolean fromServer;

    /**
     * Makes the failure.
     *
     * @param reason     the reason of the Abort PDU
     * @param fromServer {@code true} if the device sent the Abort PDU, {@code false} if this side sent it
     */
    public BACnetAbortException(AbortReason reason, boolean fromServer) {
        super("transaction aborted by " + (fromServer ? "the device" : "the client") + ": " + reason);
        this.reason = reason;
        this.fromServer = fromServer;
    }

    /**
     * The reason of the Abort PDU.
     *
     * @return the reason, such as {@link AbortReason#SEGMENTATION_NOT_SUPPORTED}
     */
    public AbortReason reason() {
        return reason;
    }

    /**
     * Which side sent the Abort PDU.
     *
     * @return {@code true} if the device sent it, {@code false} if this side sent it
     */
    public boolean fromServer() {
        return fromServer;
    }
}
