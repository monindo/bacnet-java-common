package com.monindo.protocol.bacnet.node;

import com.monindo.protocol.bacnet.tsm.TsmLimits;
import java.time.Duration;
import java.util.Objects;
import java.util.Set;

/**
 * Bounds of a {@link BACnetNode}: the transactions its client and server submit, its decoders and the answers it sends
 * itself. Immutable; build with {@link #builder()}. A client keeps its own {@code ClientLimits} for what only a client
 * holds (device cache, subscriptions, buffers), and a server its {@code ServerLimits}.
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

    /** A new builder holding the defaults. */
    public static Builder builder() {
        return new Builder();
    }

    /** Every default. */
    public static NodeLimits defaults() {
        return new Builder().build();
    }

    /** Largest APDU accepted in an answer: 50, 128, 206, 480, 1024 or 1476. Default 1476. */
    public int maxApduLengthAccepted() {
        return maxApduLengthAccepted;
    }

    /** Most segments of one message: 2, 4, 8, 16, 32 or 64. Default 64. */
    public int maxSegmentsAccepted() {
        return maxSegmentsAccepted;
    }

    /** Proposed segment window. Default 16. */
    public int windowSize() {
        return windowSize;
    }

    /** Requests awaiting an answer from one device. Default 8. */
    public int maxInFlightPerDevice() {
        return maxInFlightPerDevice;
    }

    /** Requests waiting for a free slot of one device. Default 64. */
    public int maxQueuedPerDevice() {
        return maxQueuedPerDevice;
    }

    /** Requests awaiting an answer, all devices together. Default 512. */
    public int maxInFlightTotal() {
        return maxInFlightTotal;
    }

    /** Nesting depth of a constructed value. Default 32. */
    public int maxNestingDepth() {
        return maxNestingDepth;
    }

    /** Values decoded from one message. Default 10000. */
    public int maxDecodedValues() {
        return maxDecodedValues;
    }

    /** Consecutive timeouts after which a device is skipped; 0: never. Default 5. */
    public int breakerThreshold() {
        return breakerThreshold;
    }

    /** Rejects and errors the node itself sends, when no client or server is attached to answer. Default 20. */
    public int maxRepliesPerSecond() {
        return maxRepliesPerSecond;
    }

    /** I-Am and I-Have the node itself sends, when no server is attached. Default 10. */
    public int maxIAmPerSecond() {
        return maxIAmPerSecond;
    }

    /** Diagnostic events of the node per kind and second. Default 100. */
    public int maxDiagnosticEventsPerSecond() {
        return maxDiagnosticEventsPerSecond;
    }

    /** How long a skipped device is not tried. Default 30 s. */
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

    /** Builder of {@link NodeLimits}. */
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

        /** Largest APDU accepted in an answer: 50, 128, 206, 480, 1024 or 1476. */
        public Builder maxApduLengthAccepted(int value) {
            if (!APDU_SIZES.contains(value)) {
                throw new IllegalArgumentException("max APDU length must be one of " + APDU_SIZES);
            }
            this.maxApduLengthAccepted = value;
            return this;
        }

        /** Most segments of one message: 2, 4, 8, 16, 32 or 64. */
        public Builder maxSegmentsAccepted(int value) {
            if (!SEGMENT_COUNTS.contains(value)) {
                throw new IllegalArgumentException("max segments must be one of " + SEGMENT_COUNTS);
            }
            this.maxSegmentsAccepted = value;
            return this;
        }

        /** Proposed segment window. */
        public Builder windowSize(int value) {
            this.windowSize = range(value, 1, 127, "windowSize");
            return this;
        }

        /** Requests awaiting an answer from one device. */
        public Builder maxInFlightPerDevice(int value) {
            this.maxInFlightPerDevice = range(value, 1, 255, "maxInFlightPerDevice");
            return this;
        }

        /**
         * Requests waiting for a free slot of one device. All devices together hold at most 4096 waiting requests, or
         * this value when it is larger.
         */
        public Builder maxQueuedPerDevice(int value) {
            this.maxQueuedPerDevice = range(value, 0, 100_000, "maxQueuedPerDevice");
            return this;
        }

        /** Requests awaiting an answer, all devices together. */
        public Builder maxInFlightTotal(int value) {
            this.maxInFlightTotal = range(value, 1, 100_000, "maxInFlightTotal");
            return this;
        }

        /** Nesting depth of a constructed value. */
        public Builder maxNestingDepth(int value) {
            this.maxNestingDepth = range(value, 1, 255, "maxNestingDepth");
            return this;
        }

        /** Values decoded from one message. */
        public Builder maxDecodedValues(int value) {
            this.maxDecodedValues = range(value, 1, 1_000_000, "maxDecodedValues");
            return this;
        }

        /** Consecutive timeouts after which a device is skipped; 0: never. */
        public Builder breakerThreshold(int value) {
            this.breakerThreshold = range(value, 0, 1000, "breakerThreshold");
            return this;
        }

        /** Rejects and errors the node itself sends, when no client or server is attached to answer. */
        public Builder maxRepliesPerSecond(int value) {
            this.maxRepliesPerSecond = range(value, 1, 1_000_000, "maxRepliesPerSecond");
            return this;
        }

        /** I-Am and I-Have the node itself sends, when no server is attached. */
        public Builder maxIAmPerSecond(int value) {
            this.maxIAmPerSecond = range(value, 1, 1_000_000, "maxIAmPerSecond");
            return this;
        }

        /** Diagnostic events of the node per kind and second. */
        public Builder maxDiagnosticEventsPerSecond(int value) {
            this.maxDiagnosticEventsPerSecond = range(value, 1, 1_000_000, "maxDiagnosticEventsPerSecond");
            return this;
        }

        /** How long a skipped device is not tried: (0, 1 h]. */
        public Builder breakerOpenDuration(Duration value) {
            Objects.requireNonNull(value, "value");
            if (value.isNegative() || value.isZero() || value.compareTo(Duration.ofHours(1)) > 0) {
                throw new IllegalArgumentException("breaker open duration must be in (0, 1 h]");
            }
            this.breakerOpenDuration = value;
            return this;
        }

        /** The limits. */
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
