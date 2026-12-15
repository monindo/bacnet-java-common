package com.monindo.protocol.bacnet;

import java.util.Objects;

/**
 * Error class and error code, as carried by an Error PDU or an inline property-access error. Both are kept end to end,
 * including values the library does not know.
 *
 * @param errorClass error class
 * @param errorCode  error code
 */
public record BACnetError(ErrorClass errorClass, ErrorCode errorCode) {

    public BACnetError {
        Objects.requireNonNull(errorClass, "errorClass");
        Objects.requireNonNull(errorCode, "errorCode");
    }

    @Override
    public String toString() {
        return errorClass.name() + "/" + errorCode.name();
    }
}
