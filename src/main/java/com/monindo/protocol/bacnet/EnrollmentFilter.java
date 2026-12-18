package com.monindo.protocol.bacnet;

import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;

/**
 * The filters of a GetEnrollmentSummary request. Start from {@link #all()}, then add filters with the
 * {@code with} methods. The device returns the objects that match all the filters. Only the acknowledgment filter
 * is always present.
 *
 * {@snippet class=JavadocSnippetsTest region=enrollment-filter}
 *
 * @param acknowledgment    the acknowledgment filter
 * @param recipient         only the objects that notify this recipient process, or {@code null} for all
 * @param eventState        the event-state filter, or {@code null} for all
 * @param eventType         only the objects with this event algorithm, or {@code null} for all
 * @param priority          only the objects with a notification priority in this range, or {@code null} for all
 * @param notificationClass only the objects of this notification class, 0 to 4294967295, or empty for all
 */
public record EnrollmentFilter(Acknowledgment acknowledgment, RecipientProcess recipient, EventStateFilter eventState,
                               EventType eventType, PriorityRange priority, OptionalLong notificationClass) {

    /** The acknowledgment filter: which objects to return by the state of their acknowledgments. */
    public enum Acknowledgment {
        /** All objects. */
        ALL,
        /** The objects whose transitions were all acknowledged. */
        ACKED,
        /** The objects with a transition that was not acknowledged. */
        NOT_ACKED;

        /**
         * The number of this filter on the wire.
         *
         * @return 0 to 2
         */
        public int value() {
            return ordinal();
        }
    }

    /** The event-state filter: which objects to return by their event state. */
    public enum EventStateFilter {
        /** The objects in an off-normal state. */
        OFFNORMAL,
        /** The objects in a fault state. */
        FAULT,
        /** The objects in the normal state. */
        NORMAL,
        /** All objects. */
        ALL,
        /** The objects in an off-normal or a fault state. */
        ACTIVE;

        /**
         * The number of this filter on the wire.
         *
         * @return 0 to 4
         */
        public int value() {
            return ordinal();
        }
    }

    /** The recipient of notifications: a device, or a network address. */
    public sealed interface Recipient {
        /**
         * A device, by its Device object.
         *
         * @param device the identifier of the Device object
         */
        record Device(ObjectIdentifier device) implements Recipient {
            /**
             * Checks the identifier.
             *
             * @throws NullPointerException     if {@code device} is {@code null}
             * @throws IllegalArgumentException if {@code device} is not of type {@link ObjectType#DEVICE}
             */
            public Device {
                Objects.requireNonNull(device, "device");
                if (!ObjectType.DEVICE.equals(device.type())) {
                    throw new IllegalArgumentException("not a device identifier: " + device);
                }
            }
        }

        /**
         * A network address.
         *
         * @param network the network number, 1 to 65535, or 0 for the local network
         * @param mac     the MAC address on that network
         */
        record Address(int network, BACnetValue.OctetString mac) implements Recipient {
            /**
             * Checks the components.
             *
             * @throws IllegalArgumentException if {@code network} is outside 0 to 65535
             * @throws NullPointerException     if {@code mac} is {@code null}
             */
            public Address {
                if (network < 0 || network > 0xFFFF) {
                    throw new IllegalArgumentException("network out of range 0..65535: " + network);
                }
                Objects.requireNonNull(mac, "mac");
            }
        }
    }

    /**
     * A recipient and the identifier of its process: the datatype {@code BACnetRecipientProcess}.
     *
     * @param recipient the recipient
     * @param processId the process identifier, 0 to 4294967295
     */
    public record RecipientProcess(Recipient recipient, long processId) {
        /**
         * Checks the components.
         *
         * @throws NullPointerException     if {@code recipient} is {@code null}
         * @throws IllegalArgumentException if {@code processId} is outside 0 to 4294967295
         */
        public RecipientProcess {
            Objects.requireNonNull(recipient, "recipient");
            if (processId < 0 || processId > 0xFFFF_FFFFL) {
                throw new IllegalArgumentException("process identifier out of range 0..4294967295: " + processId);
            }
        }
    }

    /**
     * A range of notification priorities, with its two limits.
     *
     * @param min the lowest number, 0 to 255
     * @param max the highest number, {@code min} to 255
     */
    public record PriorityRange(int min, int max) {
        /**
         * Checks the limits.
         *
         * @throws IllegalArgumentException if a limit is outside 0 to 255, or if {@code min} is more than {@code max}
         */
        public PriorityRange {
            if (min < 0 || max > 0xFF || min > max) {
                throw new IllegalArgumentException("priority range must satisfy 0 <= min <= max <= 255");
            }
        }
    }

    /**
     * Checks the components.
     *
     * @throws NullPointerException     if {@code acknowledgment} or {@code notificationClass} is {@code null}
     * @throws IllegalArgumentException if the notification class is outside 0 to 4294967295
     */
    public EnrollmentFilter {
        Objects.requireNonNull(acknowledgment, "acknowledgment");
        Objects.requireNonNull(notificationClass, "notificationClass");
        if (notificationClass.isPresent()
                && (notificationClass.getAsLong() < 0 || notificationClass.getAsLong() > 0xFFFF_FFFFL)) {
            throw new IllegalArgumentException("notification class out of range");
        }
    }

    /**
     * The filter that matches all objects: acknowledged or not, and no other filter.
     *
     * @return the filter
     */
    public static EnrollmentFilter all() {
        return new EnrollmentFilter(Acknowledgment.ALL, null, null, null, null, OptionalLong.empty());
    }

    /**
     * This filter with another acknowledgment filter.
     *
     * @param a the acknowledgment filter
     * @return a new filter
     */
    public EnrollmentFilter withAcknowledgment(Acknowledgment a) {
        return new EnrollmentFilter(a, recipient, eventState, eventType, priority, notificationClass);
    }

    /**
     * This filter, for the objects that notify one recipient process.
     *
     * @param r the recipient process, or {@code null} to remove the filter
     * @return a new filter
     */
    public EnrollmentFilter withRecipient(RecipientProcess r) {
        return new EnrollmentFilter(acknowledgment, r, eventState, eventType, priority, notificationClass);
    }

    /**
     * This filter, for the objects in some event states.
     *
     * @param s the event-state filter, or {@code null} to remove the filter
     * @return a new filter
     */
    public EnrollmentFilter withEventState(EventStateFilter s) {
        return new EnrollmentFilter(acknowledgment, recipient, s, eventType, priority, notificationClass);
    }

    /**
     * This filter, for the objects with one event algorithm.
     *
     * @param t the event type, or {@code null} to remove the filter
     * @return a new filter
     */
    public EnrollmentFilter withEventType(EventType t) {
        return new EnrollmentFilter(acknowledgment, recipient, eventState, t, priority, notificationClass);
    }

    /**
     * This filter, for the objects with a notification priority in a range.
     *
     * @param p the range, or {@code null} to remove the filter
     * @return a new filter
     */
    public EnrollmentFilter withPriority(PriorityRange p) {
        return new EnrollmentFilter(acknowledgment, recipient, eventState, eventType, p, notificationClass);
    }

    /**
     * This filter, for the objects of one notification class.
     *
     * @param notificationClassFilter the notification class, 0 to 4294967295
     * @return a new filter
     * @throws IllegalArgumentException if the notification class is out of range
     */
    public EnrollmentFilter withNotificationClass(long notificationClassFilter) {
        return new EnrollmentFilter(acknowledgment, recipient, eventState, eventType, priority,
                OptionalLong.of(notificationClassFilter));
    }

    /**
     * The recipient filter, as an {@code Optional}.
     *
     * @return the recipient process, or empty if there is no recipient filter
     */
    public Optional<RecipientProcess> optionalRecipient() {
        return Optional.ofNullable(recipient);
    }
}
