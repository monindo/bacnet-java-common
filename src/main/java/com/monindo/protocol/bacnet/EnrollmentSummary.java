package com.monindo.protocol.bacnet;

import java.util.Objects;
import java.util.OptionalLong;

/**
 * One entry of a GetEnrollmentSummary-ACK.
 *
 * @param object            the event-initiating object
 * @param eventType         its event algorithm
 * @param eventState        its event state
 * @param priority          priority of its notifications (0..255)
 * @param notificationClass its notification class, when the device sends it
 */
public record EnrollmentSummary(ObjectIdentifier object, EventType eventType, EventState eventState, int priority,
                                OptionalLong notificationClass) {
    public EnrollmentSummary {
        Objects.requireNonNull(object, "object");
        Objects.requireNonNull(eventType, "eventType");
        Objects.requireNonNull(eventState, "eventState");
        if (priority < 0 || priority > 0xFF) {
            throw new IllegalArgumentException("priority out of range 0..255: " + priority);
        }
        Objects.requireNonNull(notificationClass, "notificationClass");
    }
}
