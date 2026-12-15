package com.monindo.protocol.bacnet.codec;

/**
 * A value cannot be encoded within the limits (for example a request longer than the device accepts). Unchecked: it
 * signals a local programming or sizing error, never malformed input from the network.
 */
public final class EncodeException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public EncodeException(String message) {
        super(message);
    }
}
