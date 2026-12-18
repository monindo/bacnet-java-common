package com.monindo.protocol.bacnet;

import java.util.Objects;

/**
 * One entry of the answer to a GetAlarmSummary request. The standard deprecates this service: use
 * GetEventInformation if the device has it.
 *
 * @param object                  the object in alarm
 * @param alarmState              the event state of the object
 * @param acknowledgedTransitions the transitions that were acknowledged
 */
public record AlarmSummary(ObjectIdentifier object, EventState alarmState, EventTransitions acknowledgedTransitions) {
    /**
     * Checks the components.
     *
     * @throws NullPointerException if a component is {@code null}
     */
    public AlarmSummary {
        Objects.requireNonNull(object, "object");
        Objects.requireNonNull(alarmState, "alarmState");
        Objects.requireNonNull(acknowledgedTransitions, "acknowledgedTransitions");
    }
}
