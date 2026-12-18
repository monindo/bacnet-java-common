package com.monindo.protocol.bacnet;

import java.util.List;
import java.util.Objects;

/**
 * One entry of the answer to a GetEventInformation request: an object that is not in the normal state, or that has
 * a transition that nobody acknowledged.
 *
 * @param object                  the object that detects the events
 * @param eventState              the event state of the object
 * @param acknowledgedTransitions the transitions that were acknowledged
 * @param eventTimeStamps         the times of the last to-offnormal, to-fault and to-normal transitions, in this order:
 *                                three entries
 * @param notifyType              whether the object sends alarms or events
 * @param eventEnable             the transitions that the object reports
 * @param eventPriorities         the priorities of the to-offnormal, to-fault and to-normal notifications, in this
 *                                order: three entries
 */
public record EventSummary(ObjectIdentifier object, EventState eventState, EventTransitions acknowledgedTransitions,
                           List<TimeStamp> eventTimeStamps, NotifyType notifyType, EventTransitions eventEnable,
                           List<Long> eventPriorities) {
    /**
     * Checks the components and copies the lists.
     *
     * @throws NullPointerException     if a component or an element is {@code null}
     * @throws IllegalArgumentException if a list does not have three entries
     */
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
