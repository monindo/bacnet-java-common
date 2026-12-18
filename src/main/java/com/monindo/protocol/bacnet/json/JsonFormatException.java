package com.monindo.protocol.bacnet.json;

/**
 * A JSON document that is not valid JSON, exceeds a limit, or does not have the expected form. The message never
 * holds text of the document.
 */
public final class JsonFormatException extends Exception {

    private static final long serialVersionUID = 1L;

    /** The index of the character where the reader failed. */
    private final int offset;

    JsonFormatException(String reason, int offset) {
        super(reason + " at offset " + offset);
        this.offset = offset;
    }

    /**
     * Where the reader failed.
     *
     * @return the index, in characters, of the place in the document, from 0
     */
    public int offset() {
        return offset;
    }
}
