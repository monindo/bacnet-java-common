package com.monindo.protocol.bacnet.node;

import com.monindo.protocol.bacnet.tsm.TsmLimits;
import java.time.Duration;
import java.util.Objects;
import java.util.Set;

/**
 * The limits of a {@link BACnetNode}: the transactions of its client and its server, its decoders, and the answers
 * that it sends itself. Each limit has a default that suits most networks; change one only for a known reason. A
 * client has its own limits for what only a client holds, such as its device cache and its subscriptions, and a
 * server has its own too.
 *
 * {@snippet class=JavadocSnippetsTest region=node-limits}
 *
 * <p>Instances are immutable and thread-safe.
 */
public final class NodeLimits {

    private static final Set<Integer> APDU_SIZES = Set.of(50, 128, 206, 480, 1024, 1476);
    private static final Set<Integer> SEGMENT_COUNTS = Set.of(2, 4, 8, 16, 32, 64);
    private final int maxApduLengthAccepted;
    private final int maxSegmentsAccepted;
    private final int windowSize;
    private final int maxInFlightPerDevice;
    private final int maxQueuedPerDevice;
    private final int maxInFlightTotal;
    private final int maxNestingDepth;
    private final int maxDecodedValues;
    private final int breakerThreshold;
    private final int maxRepliesPerSecond;
    private final int maxIAmPerSecond;
    private final int maxDiagnosticEventsPerSecond;
    private final Duration breakerOpenDuration;

    private NodeLimits(Builder b) {
        this.maxApduLengthAccepted = b.maxApduLengthAccepted;
        this.maxSegmentsAccepted = b.maxSegmentsAccepted;
        this.windowSize = b.windowSize;
        this.maxInFlightPerDevice = b.maxInFlightPerDevice;
        this.maxQueuedPerDevice = b.maxQueuedPerDevice;
        this.maxInFlightTotal = b.maxInFlightTotal;
        this.maxNestingDepth = b.maxNestingDepth;
        this.maxDecodedValues = b.maxDecodedValues;
        this.breakerThreshold = b.breakerThreshold;
        this.maxRepliesPerSecond = b.maxRepliesPerSecond;
        this.maxIAmPerSecond = b.maxIAmPerSecond;
        this.maxDiagnosticEventsPerSecond = b.maxDiagnosticEventsPerSecond;
        this.breakerOpenDuration = b.breakerOpenDuration;
    }

    /**
     * Starts limits from the defaults.
     *
     * @return a new builder with each default
     */
    public static Builder builder() {
        return new Builder();
    }

    /**
     * The default limits.
     *
     * @return the limits with each default
     */
    public static NodeLimits defaults() {
        return new Builder().build();
    }

    /**
     * The longest APDU that the node accepts in an answer, in octets. The node gives it in its requests.
     *
     * @return 50, 128, 206, 480, 1024 or 1476; default 1476
     */
    public int maxApduLengthAccepted() {
        return maxApduLengthAccepted;
    }

    /**
     * The largest number of segments of one message that the node accepts.
     *
     * @return 2, 4, 8, 16, 32 or 64; default 64
     */
    public int maxSegmentsAccepted() {
        return maxSegmentsAccepted;
    }

    /**
     * The window that the node proposes for a segmented transfer: the number of segments that the sender sends before
     * it waits for an acknowledgment.
     *
     * @return 1 to 127; default 16
     */
    public int windowSize() {
        return windowSize;
    }

    /**
     * The largest number of requests to one device that wait for an answer at the same time.
     *
     * @return 1 to 255; default 8
     */
    public int maxInFlightPerDevice() {
        return maxInFlightPerDevice;
    }

    /**
     * The largest number of requests to one device that wait for a free place. All devices together hold at most 4096
     * waiting requests, or this number if it is larger.
     *
     * @return 0 to 100000; default 64
     */
    public int maxQueuedPerDevice() {
        return maxQueuedPerDevice;
    }

    /**
     * The largest number of requests that wait for an answer at the same time, to all devices together.
     *
     * @return 1 to 100000; default 512
     */
    public int maxInFlightTotal() {
        return maxInFlightTotal;
    }

    /**
     * The deepest nesting of constructed values that the decoder accepts in a message.
     *
     * @return 1 to 255; default 32
     */
    public int maxNestingDepth() {
        return maxNestingDepth;
    }

    /**
     * The largest number of values that the decoder accepts in one message.
     *
     * @return 1 to 1000000; default 10000
     */
    public int maxDecodedValues() {
        return maxDecodedValues;
    }

    /**
     * The number of time-outs in a row after which the node skips a device for {@link #breakerOpenDuration()}. A
     * request to a skipped device fails at once with a {@link com.monindo.protocol.bacnet.BACnetOverloadException}.
     *
     * @return 0 to 1000; 0 never skips a device; default 5
     */
    public int breakerThreshold() {
        return breakerThreshold;
    }

    /**
     * The largest number of Reject and Error PDUs a second that the node sends itself, when no client or server is
     * attached to answer.
     *
     * @return 1 to 1000000; default 20
     */
    public int maxRepliesPerSecond() {
        return maxRepliesPerSecond;
    }

    /**
     * The largest number of I-Am and I-Have messages a second that the node sends itself, when no server is attached.
     *
     * @return 1 to 1000000; default 10
     */
    public int maxIAmPerSecond() {
        return maxIAmPerSecond;
    }

    /**
     * The largest number of diagnostic events of the node a second, for each kind of event. The node counts the events
     * that it drops: see {@link BACnetNode#suppressedDiagnosticEvents()}.
     *
     * @return 1 to 1000000; default 100
     */
    public int maxDiagnosticEventsPerSecond() {
        return maxDiagnosticEventsPerSecond;
    }

    /**
     * How long the node skips a device after {@link #breakerThreshold()} time-outs in a row.
     *
     * @return more than 0, up to 1 h; default 30 s
     */
    public Duration breakerOpenDuration() {
        return breakerOpenDuration;
    }

    TsmLimits toTsmLimits() {
        return new TsmLimits(maxApduLengthAccepted, maxSegmentsAccepted, windowSize, maxInFlightPerDevice,
                maxQueuedPerDevice, maxInFlightTotal, maxNestingDepth, maxDecodedValues, breakerThreshold,
                breakerOpenDuration,
                // No setting of the node: at least the default, and never less than the per-device queue.
                Math.max(TsmLimits.DEFAULT_MAX_QUEUED_TOTAL, maxQueuedPerDevice));
    }

    /** The builder of {@link NodeLimits}. Each method checks its argument at once. A builder is not thread-safe. */
    public static final class Builder {
        private int maxApduLengthAccepted = 1476;
        private int maxSegmentsAccepted = 64;
        private int windowSize = 16;
        private int maxInFlightPerDevice = 8;
        private int maxQueuedPerDevice = 64;
        private int maxInFlightTotal = 512;
        private int maxNestingDepth = 32;
        private int maxDecodedValues = 10_000;
        private int breakerThreshold = 5;
        private int maxRepliesPerSecond = 20;
        private int maxIAmPerSecond = 10;
        private int maxDiagnosticEventsPerSecond = 100;
        private Duration breakerOpenDuration = Duration.ofSeconds(30);

        private Builder() {
        }

        /**
         * Sets the longest APDU that the node accepts in an answer, in octets. The node gives it in its requests.
         * Default 1476.
         *
         * @param value 50, 128, 206, 480, 1024 or 1476
         * @return this builder
         * @throws IllegalArgumentException if {@code value} is out of range
         */
        public Builder maxApduLengthAccepted(int value) {
            if (!APDU_SIZES.contains(value)) {
                throw new IllegalArgumentException("max APDU length must be one of " + APDU_SIZES);
            }
            this.maxApduLengthAccepted = value;
            return this;
        }

        /**
         * Sets the largest number of segments of one message that the node accepts. Default 64.
         *
         * @param value 2, 4, 8, 16, 32 or 64
         * @return this builder
         * @throws IllegalArgumentException if {@code value} is out of range
         */
        public Builder maxSegmentsAccepted(int value) {
            if (!SEGMENT_COUNTS.contains(value)) {
                throw new IllegalArgumentException("max segments must be one of " + SEGMENT_COUNTS);
            }
            this.maxSegmentsAccepted = value;
            return this;
        }

        /**
         * Sets the window that the node proposes for a segmented transfer: the number of segments that the sender sends
         * before it waits for an acknowledgment. Default 16.
         *
         * @param value 1 to 127
         * @return this builder
         * @throws IllegalArgumentException if {@code value} is out of range
         */
        public Builder windowSize(int value) {
            this.windowSize = range(value, 1, 127, "windowSize");
            return this;
        }

        /**
         * Sets the largest number of requests to one device that wait for an answer at the same time. Default 8.
         *
         * @param value 1 to 255
         * @return this builder
         * @throws IllegalArgumentException if {@code value} is out of range
         */
        public Builder maxInFlightPerDevice(int value) {
            this.maxInFlightPerDevice = range(value, 1, 255, "maxInFlightPerDevice");
            return this;
        }

        /**
         * Sets the largest number of requests to one device that wait for a free place. All devices together hold at
         * most 4096 waiting requests, or this number if it is larger. Default 64.
         *
         * @param value 0 to 100000
         * @return this builder
         * @throws IllegalArgumentException if {@code value} is out of range
         */
        public Builder maxQueuedPerDevice(int value) {
            this.maxQueuedPerDevice = range(value, 0, 100_000, "maxQueuedPerDevice");
            return this;
        }

        /**
         * Sets the largest number of requests that wait for an answer at the same time, to all devices together.
         * Default 512.
         *
         * @param value 1 to 100000
         * @return this builder
         * @throws IllegalArgumentException if {@code value} is out of range
         */
        public Builder maxInFlightTotal(int value) {
            this.maxInFlightTotal = range(value, 1, 100_000, "maxInFlightTotal");
            return this;
        }

        /**
         * Sets the deepest nesting of constructed values that the decoder accepts in a message. Default 32.
         *
         * @param value 1 to 255
         * @return this builder
         * @throws IllegalArgumentException if {@code value} is out of range
         */
        public Builder maxNestingDepth(int value) {
            this.maxNestingDepth = range(value, 1, 255, "maxNestingDepth");
            return this;
        }

        /**
         * Sets the largest number of values that the decoder accepts in one message. Default 10000.
         *
         * @param value 1 to 1000000
         * @return this builder
         * @throws IllegalArgumentException if {@code value} is out of range
         */
        public Builder maxDecodedValues(int value) {
            this.maxDecodedValues = range(value, 1, 1_000_000, "maxDecodedValues");
            return this;
        }

        /**
         * Sets the number of time-outs in a row after which the node skips a device for {@link #breakerOpenDuration()}.
         * A request to a skipped device fails at once with a {@link
         * com.monindo.protocol.bacnet.BACnetOverloadException}. Default 5.
         *
         * @param value 0 to 1000; 0 never skips a device
         * @return this builder
         * @throws IllegalArgumentException if {@code value} is out of range
         */
        public Builder breakerThreshold(int value) {
            this.breakerThreshold = range(value, 0, 1000, "breakerThreshold");
            return this;
        }

        /**
         * Sets the largest number of Reject and Error PDUs a second that the node sends itself, when no client or
         * server is attached to answer. Default 20.
         *
         * @param value 1 to 1000000
         * @return this builder
         * @throws IllegalArgumentException if {@code value} is out of range
         */
        public Builder maxRepliesPerSecond(int value) {
            this.maxRepliesPerSecond = range(value, 1, 1_000_000, "maxRepliesPerSecond");
            return this;
        }

        /**
         * Sets the largest number of I-Am and I-Have messages a second that the node sends itself, when no server is
         * attached. Default 10.
         *
         * @param value 1 to 1000000
         * @return this builder
         * @throws IllegalArgumentException if {@code value} is out of range
         */
        public Builder maxIAmPerSecond(int value) {
            this.maxIAmPerSecond = range(value, 1, 1_000_000, "maxIAmPerSecond");
            return this;
        }

        /**
         * Sets the largest number of diagnostic events of the node a second, for each kind of event. The node counts
         * the events that it drops: see {@link BACnetNode#suppressedDiagnosticEvents()}. Default 100.
         *
         * @param value 1 to 1000000
         * @return this builder
         * @throws IllegalArgumentException if {@code value} is out of range
         */
        public Builder maxDiagnosticEventsPerSecond(int value) {
            this.maxDiagnosticEventsPerSecond = range(value, 1, 1_000_000, "maxDiagnosticEventsPerSecond");
            return this;
        }

        /**
         * Sets how long the node skips a device after {@link #breakerThreshold()} time-outs in a row. Default 30 s.
         *
         * @param value more than 0, up to 1 h
         * @return this builder
         * @throws IllegalArgumentException if {@code value} is out of range
         */
        public Builder breakerOpenDuration(Duration value) {
            Objects.requireNonNull(value, "value");
            if (value.isNegative() || value.isZero() || value.compareTo(Duration.ofHours(1)) > 0) {
                throw new IllegalArgumentException("breaker open duration must be in (0, 1 h]");
            }
            this.breakerOpenDuration = value;
            return this;
        }

        /**
         * Makes the limits.
         *
         * @return the limits
         */
        public NodeLimits build() {
            return new NodeLimits(this);
        }

        private static int range(int value, int min, int max, String what) {
            if (value < min || value > max) {
                throw new IllegalArgumentException(what + " out of range " + min + ".." + max + ": " + value);
            }
            return value;
        }
    }
}
