package com.monindo.protocol.bacnet;

/** The client is not connected, or was disconnected or closed while the operation was pending. */
public final class BACnetClosedException extends BACnetException {

    private static final long serialVersionUID = 1L;

    public BACnetClosedException(String message) {
        super(message);
    }
}
