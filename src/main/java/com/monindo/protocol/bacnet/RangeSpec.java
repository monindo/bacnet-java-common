package com.monindo.protocol.bacnet;

import java.util.Objects;

/**
 * The range of a ReadRange request. {@code count} is a signed INTEGER16 other than zero: positive reads forwards from
 * the reference, negative reads backwards.
 */
public sealed interface RangeSpec {

    /** No range: the whole list. */
    record All() implements RangeSpec {
    }

    /** {@code [3] by-position}: {@code referenceIndex} (1-based) and a count. */
    record ByPosition(long referenceIndex, int count) implements RangeSpec {
        public ByPosition {
            RangeChecks.unsigned32(referenceIndex, "reference index");
            RangeChecks.count(count);
        }
    }

    /** {@code [6] by-sequence-number}: a reference sequence number and a count. */
    record BySequenceNumber(long referenceSequenceNumber, int count) implements RangeSpec {
        public BySequenceNumber {
            RangeChecks.unsigned32(referenceSequenceNumber, "reference sequence number");
            RangeChecks.count(count);
        }
    }

    /** {@code [7] by-time}: a reference date and time and a count. */
    record ByTime(BACnetValue.Date date, BACnetValue.Time time, int count) implements RangeSpec {
        public ByTime {
            Objects.requireNonNull(date, "date");
            Objects.requireNonNull(time, "time");
            RangeChecks.count(count);
        }
    }

    /** The whole list. */
    static RangeSpec all() {
        return new All();
    }
}
