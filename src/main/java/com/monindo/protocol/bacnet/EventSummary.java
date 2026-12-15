package com.monindo.protocol.bacnet;

import java.util.List;
import java.util.Objects;

/**
 * One entry of a GetEventInformation-ACK: an object with an active event state or an unacknowledged transition.
 *
 * @param object                   the event-initiating object
 * @param eventState               its event state
 * @param acknowledgedTransitions  the transitions already acknowledged
 * @param eventTimeStamps          time of the last to-offnormal, to-fault and to-normal transitions (three entries)
 * @param notifyType               alarm or event
 * @param eventEnable              the transitions that are reported
 * @param eventPriorities          priority of the to-offnormal, to-fault and to-normal notifications (three entries)
 */
public record EventSummary(ObjectIdentifier object, EventState eventState, EventTransitions acknowledgedTransitions,
                           List<TimeStamp> eventTimeStamps, NotifyType notifyType, EventTransitions eventEnable,
                           List<Long> eventPriorities) {
    public EventSummary {
        Objects.requireNonNull(object, "object");
        Objects.requireNonNull(eventState, "eventState");
        Objects.requireNonNull(acknowledgedTransitions, "acknowledgedTransitions");
        eventTimeStamps = List.copyOf(eventTimeStamps);
        Objects.requireNonNull(notifyType, "notifyType");
        Objects.requireNonNull(eventEnable, "eventEnable");
        eventPriorities = List.copyOf(eventPriorities);
        if (eventTimeStamps.size() != 3 || eventPriorities.size() != 3) {
            throw new IllegalArgumentException("three time stamps and three priorities expected");
        }
    }
}
