package com.monindo.protocol.bacnet;

/** The transaction was aborted, by the device ({@link #fromServer()}) or by this client. */
public final class BACnetAbortException extends BACnetException {

    private static final long serialVersionUID = 1L;

    private final transient AbortReason reason;
    private final boolean fromServer;

    public BACnetAbortException(AbortReason reason, boolean fromServer) {
        super("transaction aborted by " + (fromServer ? "the device" : "the client") + ": " + reason);
        this.reason = reason;
        this.fromServer = fromServer;
    }

    public AbortReason reason() {
        return reason;
    }

    public boolean fromServer() {
        return fromServer;
    }
}
