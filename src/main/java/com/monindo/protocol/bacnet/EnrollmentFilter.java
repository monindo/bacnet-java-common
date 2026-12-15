package com.monindo.protocol.bacnet;

import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;

/**
 * The filters of a GetEnrollmentSummary request. Start from {@link #all()} and narrow it; every filter but the
 * acknowledgment filter is optional.
 *
 * @param acknowledgment    acknowledgment filter
 * @param recipient         only enrollments notifying this recipient process, or {@code null}
 * @param eventState        event-state filter, or {@code null}
 * @param eventType         event-type filter, or {@code null}
 * @param priority          priority range, or {@code null}
 * @param notificationClass notification-class filter
 */
public record EnrollmentFilter(Acknowledgment acknowledgment, RecipientProcess recipient, EventStateFilter eventState,
                               EventType eventType, PriorityRange priority, OptionalLong notificationClass) {

    /** {@code acknowledgment-filter}, in protocol order. */
    public enum Acknowledgment {
        ALL, ACKED, NOT_ACKED;

        public int value() {
            return ordinal();
        }
    }

    /** {@code event-state-filter}, in protocol order. */
    public enum EventStateFilter {
        OFFNORMAL, FAULT, NORMAL, ALL, ACTIVE;

        public int value() {
            return ordinal();
        }
    }

    /** A notification recipient: a device, or a network address (network number and MAC). */
    public sealed interface Recipient {
        /** {@code [0] device}. */
        record Device(ObjectIdentifier device) implements Recipient {
            public Device {
                Objects.requireNonNull(device, "device");
                if (!ObjectType.DEVICE.equals(device.type())) {
                    throw new IllegalArgumentException("not a device identifier: " + device);
                }
            }
        }

        /** {@code [1] address}: network number (0 = local) and MAC address. */
        record Address(int network, BACnetValue.OctetString mac) implements Recipient {
            public Address {
                if (network < 0 || network > 0xFFFF) {
                    throw new IllegalArgumentException("network out of range 0..65535: " + network);
                }
                Objects.requireNonNull(mac, "mac");
            }
        }
    }

    /** A recipient and its process identifier (BACnetRecipientProcess). */
    public record RecipientProcess(Recipient recipient, long processId) {
        public RecipientProcess {
            Objects.requireNonNull(recipient, "recipient");
            if (processId < 0 || processId > 0xFFFF_FFFFL) {
                throw new IllegalArgumentException("process identifier out of range 0..4294967295: " + processId);
            }
        }
    }

    /** Notification priorities from {@code min} to {@code max} inclusive (0..255). */
    public record PriorityRange(int min, int max) {
        public PriorityRange {
            if (min < 0 || max > 0xFF || min > max) {
                throw new IllegalArgumentException("priority range must satisfy 0 <= min <= max <= 255");
            }
        }
    }

    public EnrollmentFilter {
        Objects.requireNonNull(acknowledgment, "acknowledgment");
        Objects.requireNonNull(notificationClass, "notificationClass");
        if (notificationClass.isPresent()
                && (notificationClass.getAsLong() < 0 || notificationClass.getAsLong() > 0xFFFF_FFFFL)) {
            throw new IllegalArgumentException("notification class out of range");
        }
    }

    /** Every enrollment, acknowledged or not. */
    public static EnrollmentFilter all() {
        return new EnrollmentFilter(Acknowledgment.ALL, null, null, null, null, OptionalLong.empty());
    }

    public EnrollmentFilter withAcknowledgment(Acknowledgment a) {
        return new EnrollmentFilter(a, recipient, eventState, eventType, priority, notificationClass);
    }

    public EnrollmentFilter withRecipient(RecipientProcess r) {
        return new EnrollmentFilter(acknowledgment, r, eventState, eventType, priority, notificationClass);
    }

    public EnrollmentFilter withEventState(EventStateFilter s) {
        return new EnrollmentFilter(acknowledgment, recipient, s, eventType, priority, notificationClass);
    }

    public EnrollmentFilter withEventType(EventType t) {
        return new EnrollmentFilter(acknowledgment, recipient, eventState, t, priority, notificationClass);
    }

    public EnrollmentFilter withPriority(PriorityRange p) {
        return new EnrollmentFilter(acknowledgment, recipient, eventState, eventType, p, notificationClass);
    }

    public EnrollmentFilter withNotificationClass(long notificationClassFilter) {
        return new EnrollmentFilter(acknowledgment, recipient, eventState, eventType, priority,
                OptionalLong.of(notificationClassFilter));
    }

    public Optional<RecipientProcess> optionalRecipient() {
        return Optional.ofNullable(recipient);
    }
}
