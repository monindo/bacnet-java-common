package com.monindo.protocol.bacnet;

import java.util.Objects;

/** A BACnetTimeStamp: a time of day, a sequence number or a date and time. */
public sealed interface TimeStamp {

    /** {@code [0] time}. */
    record OfTime(BACnetValue.Time time) implements TimeStamp {
        public OfTime {
            Objects.requireNonNull(time, "time");
        }
    }

    /** {@code [1] sequence-number} (0..65535). */
    record OfSequenceNumber(int sequenceNumber) implements TimeStamp {
        public OfSequenceNumber {
            if (sequenceNumber < 0 || sequenceNumber > 0xFFFF) {
                throw new IllegalArgumentException("sequence number out of range 0..65535: " + sequenceNumber);
            }
        }
    }

    /** {@code [2] date-time}. */
    record OfDateTime(BACnetValue.Date date, BACnetValue.Time time) implements TimeStamp {
        public OfDateTime {
            Objects.requireNonNull(date, "date");
            Objects.requireNonNull(time, "time");
        }
    }
}
