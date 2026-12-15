package com.monindo.protocol.bacnet.transport.sc;

import java.io.IOException;

/** A BACnet/SC connection failure with the specific ErrorCode of Annex AB.7.5 (152..199) where one applies. */
public final class ScTransportException extends IOException {

    private static final long serialVersionUID = 1L;

    private final int errorCode;

    public ScTransportException(int errorCode, String message, Throwable cause) {
        super(message, cause);
        this.errorCode = errorCode;
    }

    public ScTransportException(int errorCode, String message) {
        this(errorCode, message, null);
    }

    /** The ErrorCode value, or -1 when none applies. */
    public int errorCode() {
        return errorCode;
    }
}
