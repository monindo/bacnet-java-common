package com.monindo.protocol.bacnet;

import java.util.Objects;

/**
 * The datatype {@code BACnetTimeStamp}: a time of day, a sequence number, or a date and a time. An event
 * notification and an alarm acknowledgment hold one. Use a {@code switch} with a pattern for each record.
 */
public sealed interface TimeStamp {

    /**
     * A time of day.
     *
     * @param time the time
     */
    record OfTime(BACnetValue.Time time) implements TimeStamp {
        /**
         * Checks the time.
         *
         * @throws NullPointerException if {@code time} is {@code null}
         */
        public OfTime {
            Objects.requireNonNull(time, "time");
        }
    }

    /**
     * A sequence number.
     *
     * @param sequenceNumber the sequence number, 0 to 65535
     */
    record OfSequenceNumber(int sequenceNumber) implements TimeStamp {
        /**
         * Checks the sequence number.
         *
         * @throws IllegalArgumentException if {@code sequenceNumber} is outside 0 to 65535
         */
        public OfSequenceNumber {
            if (sequenceNumber < 0 || sequenceNumber > 0xFFFF) {
                throw new IllegalArgumentException("sequence number out of range 0..65535: " + sequenceNumber);
            }
        }
    }

    /**
     * A date and a time.
     *
     * @param date the date
     * @param time the time
     */
    record OfDateTime(BACnetValue.Date date, BACnetValue.Time time) implements TimeStamp {
        /**
         * Checks the components.
         *
         * @throws NullPointerException if {@code date} or {@code time} is {@code null}
         */
        public OfDateTime {
            Objects.requireNonNull(date, "date");
            Objects.requireNonNull(time, "time");
        }
    }
}
