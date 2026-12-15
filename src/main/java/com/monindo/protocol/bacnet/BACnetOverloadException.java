package com.monindo.protocol.bacnet;

/**
 * A configured bound was reached ({@code ClientLimits}), or the device is temporarily skipped after repeated
 * timeouts. Nothing was sent. Retrying later is safe.
 */
public final class BACnetOverloadException extends BACnetException {

    private static final long serialVersionUID = 1L;

    public BACnetOverloadException(String message) {
        super(message);
    }
}
