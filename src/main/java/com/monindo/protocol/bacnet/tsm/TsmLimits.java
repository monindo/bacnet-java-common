package com.monindo.protocol.bacnet.tsm;

import java.time.Duration;
import java.util.Objects;

/**
 * The bounds the {@link TransactionManager} enforces: in-flight and queued requests, the circuit breaker, what this
 * side accepts in answers (APDU length, segments, window) and the decoder limits. The client derives them from its
 * {@code ClientLimits}; the server uses {@link #defaults()} for its confirmed COV notifications. Internal (exported
 * only to the client and server modules); the arguments are validated by the public limits classes.
 *
 * @param maxApduLengthAccepted  largest APDU accepted in an answer
 * @param maxSegmentsAccepted    most segments accepted in one segmented answer, and sent in one segmented request
 * @param windowSize             proposed segment window, 1 to 127
 * @param maxInFlightPerDevice   requests awaiting an answer per peer
 * @param maxQueuedPerDevice     requests waiting for a free in-flight slot per peer
 * @param maxInFlightTotal       requests awaiting an answer, all peers together
 * @param maxNestingDepth        constructed-value nesting depth accepted by the decoder
 * @param maxDecodedValues       values decoded from one answer
 * @param breakerThreshold       consecutive timeouts that open a peer's breaker (0: no breaker)
 * @param breakerOpenDuration    how long an open breaker fails requests fast
 * @param maxQueuedTotal         requests waiting for a free in-flight slot, all peers together
 */
public record TsmLimits(int maxApduLengthAccepted, int maxSegmentsAccepted, int windowSize, int maxInFlightPerDevice,
                        int maxQueuedPerDevice, int maxInFlightTotal, int maxNestingDepth, int maxDecodedValues,
                        int breakerThreshold, Duration breakerOpenDuration, int maxQueuedTotal) {

    /** The default of {@link #maxQueuedTotal()}. */
    public static final int DEFAULT_MAX_QUEUED_TOTAL = 4096;

    public TsmLimits {
        Objects.requireNonNull(breakerOpenDuration, "breakerOpenDuration");
    }

    /** The same values as {@code ClientLimits.defaults()}. */
    public static TsmLimits defaults() {
        return new TsmLimits(1476, 64, 16, 8, 64, 512, 32, 10_000, 5, Duration.ofSeconds(30),
                DEFAULT_MAX_QUEUED_TOTAL);
    }

    /** The same limits with another bound on the requests waiting over all peers. */
    public TsmLimits withMaxQueuedTotal(int total) {
        return new TsmLimits(maxApduLengthAccepted, maxSegmentsAccepted, windowSize, maxInFlightPerDevice,
                maxQueuedPerDevice, maxInFlightTotal, maxNestingDepth, maxDecodedValues, breakerThreshold,
                breakerOpenDuration, total);
    }

    /** Largest reassembled answer: segments × APDU length. */
    public int maxReassemblyLength() {
        return Math.multiplyExact(maxSegmentsAccepted, maxApduLengthAccepted);
    }
}
