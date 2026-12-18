package com.monindo.protocol.bacnet;

import java.util.Objects;

/**
 * An error class and an error code: the content of an Error PDU, or the error of one property in a multiple read or
 * write. The library keeps both values as the device sent them, also values that have no constant.
 *
 * @param errorClass the error class, such as {@link ErrorClass#PROPERTY}
 * @param errorCode  the error code, such as {@link ErrorCode#UNKNOWN_PROPERTY}
 */
public record BACnetError(ErrorClass errorClass, ErrorCode errorCode) {

    /**
     * Checks the components.
     *
     * @throws NullPointerException if a component is {@code null}
     */
    public BACnetError {
        Objects.requireNonNull(errorClass, "errorClass");
        Objects.requireNonNull(errorCode, "errorCode");
    }

    @Override
    public String toString() {
        return errorClass.name() + "/" + errorCode.name();
    }
}
