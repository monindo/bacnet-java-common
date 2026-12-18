package com.monindo.protocol.bacnet;

/**
 * The exchange broke a rule of the protocol: the answer is not valid BACnet or does not match the request, a
 * segmented transfer failed, or the library cannot send the request. An example of the last case: the request is
 * longer than the device accepts, and the device does not receive segmented requests.
 *
 * <p>A {@link com.monindo.protocol.bacnet.type.Datatype} also throws it when a value does not have the form of the
 * datatype.
 */
public final class BACnetProtocolException extends BACnetException {

    private static final long serialVersionUID = 1L;

    /**
     * Makes the failure.
     *
     * @param message the rule that was broken; it holds no peer data
     */
    public BACnetProtocolException(String message) {
        super(message);
    }
}
