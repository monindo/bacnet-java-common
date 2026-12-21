package com.monindo.protocol.bacnet.ede;

import java.util.Objects;

/**
 * One row of the unit file or of the object-type file of an EDE set: a code and its text. The record is immutable.
 *
 * @param code the BACnetEngineeringUnits number (0 to 65535) or the BACnetObjectType number (0 to 1023); the set
 *             checks the range of its file
 * @param text the text of the code, such as {@code degrees-celsius} or {@code analog-input}; can be empty
 */
public record EdeCodeText(int code, String text) {

    /**
     * Checks the components.
     *
     * @throws NullPointerException     if {@code text} is {@code null}
     * @throws IllegalArgumentException if {@code code} is negative
     */
    public EdeCodeText {
        Objects.requireNonNull(text, "text");
        if (code < 0) {
            throw new IllegalArgumentException("code must be 0 or more: " + code);
        }
    }
}
