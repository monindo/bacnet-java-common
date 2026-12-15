package com.monindo.protocol.bacnet;

/**
 * Base of every failure a {@code BACnetClient} operation reports. Asynchronous operations complete their stage
 * exceptionally with one of the subclasses (possibly wrapped in a {@link java.util.concurrent.CompletionException}).
 *
 * <p>The channels are kept apart, as the BACnet error model requires: {@link BACnetErrorException} (the device understood
 * the request and refused it), {@link BACnetRejectException} (the device could not parse it; nothing was executed),
 * {@link BACnetAbortException} (the transaction was terminated), {@link BACnetTimeoutException} (no answer: the request
 * may or may not have been executed), and local failures ({@link BACnetTransportException},
 * {@link BACnetOverloadException}, {@link BACnetClosedException}, {@link BACnetProtocolException},
 * {@link BACnetDeviceNotFoundException}).
 *
 * <p>Messages never contain secrets or raw peer data.
 */
public abstract sealed class BACnetException extends Exception
        permits BACnetErrorException, BACnetRejectException, BACnetAbortException, BACnetTimeoutException,
        BACnetTransportException, BACnetOverloadException, BACnetClosedException, BACnetProtocolException,
        BACnetDeviceNotFoundException {

    private static final long serialVersionUID = 1L;

    BACnetException(String message) {
        super(message);
    }

    BACnetException(String message, Throwable cause) {
        super(message, cause);
    }
}
