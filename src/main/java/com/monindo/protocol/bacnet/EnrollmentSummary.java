package com.monindo.protocol.bacnet;

import java.util.Objects;
import java.util.OptionalLong;

/**
 * One entry of the answer to a GetEnrollmentSummary request: an object that detects events.
 *
 * @param object            the object that detects the events
 * @param eventType         the event algorithm of the object
 * @param eventState        the event state of the object
 * @param priority          the priority of its notifications, 0 to 255
 * @param notificationClass the notification class of the object, if the device sends it
 */
public record EnrollmentSummary(ObjectIdentifier object, EventType eventType, EventState eventState, int priority,
                                OptionalLong notificationClass) {
    /**
     * Checks the components.
     *
     * @throws NullPointerException     if a component is {@code null}
     * @throws IllegalArgumentException if {@code priority} is outside 0 to 255
     */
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
