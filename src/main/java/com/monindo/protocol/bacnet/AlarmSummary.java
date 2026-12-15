package com.monindo.protocol.bacnet;

import java.util.Objects;

/**
 * One entry of a GetAlarmSummary-ACK (a service the standard deprecates in favour of GetEventInformation).
 *
 * @param object                  the object in alarm
 * @param alarmState              its event state
 * @param acknowledgedTransitions the transitions already acknowledged
 */
public record AlarmSummary(ObjectIdentifier object, EventState alarmState, EventTransitions acknowledgedTransitions) {
    public AlarmSummary {
        Objects.requireNonNull(object, "object");
        Objects.requireNonNull(alarmState, "alarmState");
        Objects.requireNonNull(acknowledgedTransitions, "acknowledgedTransitions");
    }
}
