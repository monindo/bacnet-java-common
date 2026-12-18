package com.monindo.protocol.bacnet;

/**
 * A limit was reached, such as the number of pending requests, or the device is skipped for a time after repeated
 * time-outs. Nothing was sent, so it is safe to try again later.
 */
public final class BACnetOverloadException extends BACnetException {

    private static final long serialVersionUID = 1L;

    /**
     * Makes the failure.
     *
     * @param message the limit that was reached; it holds no peer data
     */
    public BACnetOverloadException(String message) {
        super(message);
    }
}
