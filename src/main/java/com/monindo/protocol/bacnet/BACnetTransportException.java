package com.monindo.protocol.bacnet;

/**
 * The local network interface failed: the socket cannot bind or send, or a BACnet/SC hub cannot be reached or does
 * not accept the credentials. It is not known if a request reached the device.
 */
public final class BACnetTransportException extends BACnetException {

    private static final long serialVersionUID = 1L;

    /**
     * Makes the failure.
     *
     * @param message what failed; it holds no peer data
     * @param cause   the failure of the JDK, or {@code null}
     */
    public BACnetTransportException(String message, Throwable cause) {
        super(message, cause);
    }
}
