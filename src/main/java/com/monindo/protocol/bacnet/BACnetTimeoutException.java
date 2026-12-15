package com.monindo.protocol.bacnet;

/**
 * No answer after every attempt, or a segmented answer stopped arriving. The request may have been
 * executed: a timeout says nothing about the device's state.
 */
public final class BACnetTimeoutException extends BACnetException {

    private static final long serialVersionUID = 1L;

    private final int attempts;

    public BACnetTimeoutException(String message, int attempts) {
        super(message);
        this.attempts = attempts;
    }

    /** How many times the request was sent. */
    public int attempts() {
        return attempts;
    }
}
