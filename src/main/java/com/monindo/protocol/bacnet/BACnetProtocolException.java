package com.monindo.protocol.bacnet;

/**
 * The exchange broke a protocol rule: a malformed or inconsistent answer, a failed segmented transfer, or a request
 * the library cannot send (for example one longer than the device accepts when it does not receive segmented requests).
 */
public final class BACnetProtocolException extends BACnetException {

    private static final long serialVersionUID = 1L;

    public BACnetProtocolException(String message) {
        super(message);
    }
}
