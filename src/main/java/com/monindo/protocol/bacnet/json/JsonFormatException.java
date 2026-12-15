package com.monindo.protocol.bacnet.json;

/**
 * A document that is not valid JSON, exceeds a limit or does not have the expected form. The message never contains
 * text of the document.
 */
public final class JsonFormatException extends Exception {

    private static final long serialVersionUID = 1L;

    private final int offset;

    JsonFormatException(String reason, int offset) {
        super(reason + " at offset " + offset);
        this.offset = offset;
    }

    /** The index, in characters, of the place in the document where reading failed. */
    public int offset() {
        return offset;
    }
}
