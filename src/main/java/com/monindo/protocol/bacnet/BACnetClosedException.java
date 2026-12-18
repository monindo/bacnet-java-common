package com.monindo.protocol.bacnet;

/**
 * The local side is not connected, or it was disconnected or closed while the operation was pending. A request that
 * was pending can have been done or not.
 */
public final class BACnetClosedException extends BACnetException {

    private static final long serialVersionUID = 1L;

    /**
     * Makes the failure.
     *
     * @param message what was closed; it holds no peer data
     */
    public BACnetClosedException(String message) {
        super(message);
    }
}
