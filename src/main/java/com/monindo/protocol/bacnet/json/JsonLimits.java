package com.monindo.protocol.bacnet.json;

/**
 * The limits of the JSON reader. The reader refuses a document that exceeds one of them.
 *
 * @param maxChars        the largest number of characters of the document, 1 or more
 * @param maxDepth        the deepest nesting of objects and arrays, 1 to {@value #MAX_DEPTH_CEILING}
 * @param maxNodes        the largest number of values of the document, 1 or more: objects, arrays, strings, numbers,
 *                        booleans and nulls
 * @param maxStringLength the largest number of characters of one string or member name, 1 or more
 */
public record JsonLimits(int maxChars, int maxDepth, int maxNodes, int maxStringLength) {

    /** The largest nesting depth that can be configured. */
    public static final int MAX_DEPTH_CEILING = 512;

    /** The default limits: 1 Mi characters, depth 80, 100000 values, strings of 128 Ki characters. */
    public static final JsonLimits DEFAULT = new JsonLimits(1 << 20, 80, 100_000, 128 * 1024);

    /**
     * Checks the limits.
     *
     * @throws IllegalArgumentException if a limit is less than 1, or {@code maxDepth} is more than
     *                                  {@value #MAX_DEPTH_CEILING}
     */
    public JsonLimits {
        if (maxChars < 1 || maxDepth < 1 || maxNodes < 1 || maxStringLength < 1) {
            throw new IllegalArgumentException("limits must be positive");
        }
        if (maxDepth > MAX_DEPTH_CEILING) {
            throw new IllegalArgumentException("maxDepth above " + MAX_DEPTH_CEILING + ": " + maxDepth);
        }
    }
}
