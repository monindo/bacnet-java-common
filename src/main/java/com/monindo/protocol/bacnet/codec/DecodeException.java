package com.monindo.protocol.bacnet.codec;

import com.monindo.protocol.bacnet.RejectReason;

/**
 * Malformed input. The only exception a decoder throws for bad data: bounds, lengths, tags
 * and nesting are all checked before use, so no unchecked exception or error escapes a decoder.
 *
 * <p>Carries the reject reason a server would answer with. No stack trace is recorded: a flood of malformed datagrams
 * must stay cheap to handle.
 */
public class DecodeException extends Exception {

    private static final long serialVersionUID = 1L;

    private final transient RejectReason rejectReason;

    public DecodeException(RejectReason rejectReason, String message) {
        super(message, null, false, false);
        this.rejectReason = rejectReason;
    }

    public DecodeException(String message) {
        this(RejectReason.INVALID_TAG, message);
    }

    public RejectReason rejectReason() {
        return rejectReason;
    }
}
