package com.monindo.protocol.bacnet;

import java.util.Objects;

/**
 * The range of items that a ReadRange request reads from a list, such as the log buffer of a Trend Log.
 *
 * <p>Each range other than {@link All} has a reference and a count. The count is -32768 to 32767, and not 0. A
 * positive count reads the reference item and the items after it; a negative count reads the reference item and the
 * items before it.
 */
public sealed interface RangeSpec {

    /** No range: the whole list. Use {@link RangeSpec#all()}. */
    record All() implements RangeSpec {
    }

    /**
     * A range by position in the list.
     *
     * @param referenceIndex the position of the reference item, from 1, up to 4294967295
     * @param count          the number of items, -32768 to 32767, not 0; negative to read backwards
     */
    record ByPosition(long referenceIndex, int count) implements RangeSpec {
        /**
         * Checks the components.
         *
         * @throws IllegalArgumentException if a component is out of range
         */
        public ByPosition {
            RangeChecks.unsigned32(referenceIndex, "reference index");
            RangeChecks.count(count);
        }
    }

    /**
     * A range by sequence number: the number that a log gives to each record that it adds.
     *
     * @param referenceSequenceNumber the sequence number of the reference item, 0 to 4294967295
     * @param count                   the number of items, -32768 to 32767, not 0; negative to read backwards
     */
    record BySequenceNumber(long referenceSequenceNumber, int count) implements RangeSpec {
        /**
         * Checks the components.
         *
         * @throws IllegalArgumentException if a component is out of range
         */
        public BySequenceNumber {
            RangeChecks.unsigned32(referenceSequenceNumber, "reference sequence number");
            RangeChecks.count(count);
        }
    }

    /**
     * A range by time: the items after the reference time, or the items before it for a negative count. The time
     * stamps of the items decide.
     *
     * @param date  the date of the reference time
     * @param time  the time of day of the reference time
     * @param count the number of items, -32768 to 32767, not 0; negative to read backwards
     */
    record ByTime(BACnetValue.Date date, BACnetValue.Time time, int count) implements RangeSpec {
        /**
         * Checks the components.
         *
         * @throws NullPointerException     if {@code date} or {@code time} is {@code null}
         * @throws IllegalArgumentException if {@code count} is out of range
         */
        public ByTime {
            Objects.requireNonNull(date, "date");
            Objects.requireNonNull(time, "time");
            RangeChecks.count(count);
        }
    }

    /**
     * The whole list.
     *
     * @return a range without a reference
     */
    static RangeSpec all() {
        return new All();
    }
}
