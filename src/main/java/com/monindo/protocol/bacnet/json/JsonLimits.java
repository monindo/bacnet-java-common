package com.monindo.protocol.bacnet.json;

/**
 * Bounds of the JSON reader. A document that exceeds one of them is refused.
 *
 * @param maxChars        characters of the document
 * @param maxDepth        nested objects and arrays, 1..512
 * @param maxNodes        values of the document: objects, arrays, strings, numbers, booleans and nulls
 * @param maxStringLength characters of one string or member name
 */
public record JsonLimits(int maxChars, int maxDepth, int maxNodes, int maxStringLength) {

    /** The largest nesting depth that can be configured. */
    public static final int MAX_DEPTH_CEILING = 512;

    /** 1 Mi characters, depth 80, 100 000 values, strings of 128 Ki characters. */
    public static final JsonLimits DEFAULT = new JsonLimits(1 << 20, 80, 100_000, 128 * 1024);

    public JsonLimits {
        if (maxChars < 1 || maxDepth < 1 || maxNodes < 1 || maxStringLength < 1) {
            throw new IllegalArgumentException("limits must be positive");
        }
        if (maxDepth > MAX_DEPTH_CEILING) {
            throw new IllegalArgumentException("maxDepth above " + MAX_DEPTH_CEILING + ": " + maxDepth);
        }
    }
}
