package com.monindo.protocol.bacnet;

/**
 * A failure of a BACnet exchange. The class is sealed and checked: each failure is one of the subclasses below. An
 * asynchronous operation completes its stage with one of them; {@code join()} and a dependent stage wrap it in a
 * {@link java.util.concurrent.CompletionException}.
 *
 * <p>The subclasses keep the answers of BACnet apart, because each one tells a different thing about the request:
 *
 * <table class="striped">
 *   <caption>Failures</caption>
 *   <thead>
 *     <tr><th scope="col">Exception</th><th scope="col">Cause</th><th scope="col">Was the request done?</th></tr>
 *   </thead>
 *   <tbody>
 *     <tr><th scope="row">{@link BACnetErrorException}</th><td>The device answered with an Error PDU: it understood
 *         the request and refused it.</td><td>No, except the writes of a WritePropertyMultiple before the one that
 *         failed.</td></tr>
 *     <tr><th scope="row">{@link BACnetRejectException}</th><td>The device answered with a Reject PDU: it could not
 *         parse the request.</td><td>No.</td></tr>
 *     <tr><th scope="row">{@link BACnetAbortException}</th><td>The device or this side ended the transaction with an
 *         Abort PDU.</td><td>Not known.</td></tr>
 *     <tr><th scope="row">{@link BACnetTimeoutException}</th><td>No answer arrived after the last attempt.</td>
 *         <td>Not known.</td></tr>
 *     <tr><th scope="row">{@link BACnetDeviceNotFoundException}</th><td>No device answered for this device
 *         instance.</td><td>No: nothing was sent.</td></tr>
 *     <tr><th scope="row">{@link BACnetOverloadException}</th><td>A limit was reached.</td><td>No: nothing was
 *         sent.</td></tr>
 *     <tr><th scope="row">{@link BACnetProtocolException}</th><td>The answer is not valid BACnet, or does not match
 *         the request; or the request cannot be sent.</td><td>Not known.</td></tr>
 *     <tr><th scope="row">{@link BACnetTransportException}</th><td>The local network interface failed.</td>
 *         <td>Not known.</td></tr>
 *     <tr><th scope="row">{@link BACnetClosedException}</th><td>The local side is not connected, or was closed.</td>
 *         <td>Not known.</td></tr>
 *   </tbody>
 * </table>
 *
 * {@snippet class=JavadocSnippetsTest region=explain-failure}
 *
 * <p>The message of a failure never holds a secret, such as a password, nor octets that a device sent.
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
