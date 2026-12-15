package com.monindo.protocol.bacnet;

/** The local socket failed (bind, send). Nothing reached the device, or it is unknown whether it did. */
public final class BACnetTransportException extends BACnetException {

    private static final long serialVersionUID = 1L;

    public BACnetTransportException(String message, Throwable cause) {
        super(message, cause);
    }
}
