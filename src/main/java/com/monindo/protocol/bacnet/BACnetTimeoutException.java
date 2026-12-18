package com.monindo.protocol.bacnet;

/**
 * No answer arrived after the last attempt, or the segments of an answer stopped. The device can have done the
 * request or not: a time-out tells nothing about the state of the device.
 */
public final class BACnetTimeoutException extends BACnetException {

    private static final long serialVersionUID = 1L;

    /** The number of times the request was sent. */
    private final int attempts;

    /**
     * Makes the failure.
     *
     * @param message  what timed out; it holds no peer data
     * @param attempts how many times the request was sent
     */
    public BACnetTimeoutException(String message, int attempts) {
        super(message);
        this.attempts = attempts;
    }

    /**
     * How many times the request was sent.
     *
     * @return the number of attempts, 1 or more
     */
    public int attempts() {
        return attempts;
    }
}
