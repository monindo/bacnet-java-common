package com.monindo.protocol.bacnet.codec;

/**
 * Bounds applied while decoding constructed data.
 *
 * @param maxDepth  deepest nesting of opening tags
 * @param maxValues most values produced by one decode call
 */
public record DecodeLimits(int maxDepth, int maxValues) {

    /** 32 levels (found by fuzzing), 10 000 values. */
    public static final DecodeLimits DEFAULT = new DecodeLimits(32, 10_000);

    public DecodeLimits {
        if (maxDepth < 1 || maxValues < 1) {
            throw new IllegalArgumentException("limits must be positive");
        }
    }
}
