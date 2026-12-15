package com.monindo.protocol.bacnet.transport.sc;

/**
 * A BVLC-SC message that does not decode (Annex AB.3.1.5): the ErrorCode a receiver
 * answers a unicast with, the function and message ID to put in the answer, and whether the message was a broadcast
 * (a broadcast is dropped without an answer).
 */
public final class ScCodecException extends Exception {

    private static final long serialVersionUID = 1L;

    private final int errorCode;
    private final int function;
    private final int messageId;
    private final boolean broadcast;
    private final int errorHeaderMarker;
    private byte[] originating;

    ScCodecException(int errorCode, int function, int messageId, boolean broadcast, int errorHeaderMarker,
                     String detail) {
        super(detail);
        this.errorCode = errorCode;
        this.function = function;
        this.messageId = messageId;
        this.broadcast = broadcast;
        this.errorHeaderMarker = errorHeaderMarker;
    }

    /** The ErrorCode value (error class is always COMMUNICATION). */
    public int errorCode() {
        return errorCode;
    }

    /** The function octet of the rejected message, or -1 when the frame had none. */
    public int function() {
        return function;
    }

    /** The message ID of the rejected message, or -1 when the frame was too short to hold one. */
    public int messageId() {
        return messageId;
    }

    /** {@code true} when the destination was the broadcast VMAC: such a message is dropped silently. */
    public boolean broadcast() {
        return broadcast;
    }

    /** The originating VMAC of the rejected message when it had one and it was read (a copy), else {@code null}. */
    public byte[] originating() {
        return originating == null ? null : originating.clone();
    }

    void originating(byte[] vmac) {
        this.originating = vmac;
    }

    /** The error header marker for the NAK: the offending option's marker, or 0. */
    public int errorHeaderMarker() {
        return errorHeaderMarker;
    }
}
