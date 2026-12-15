package com.monindo.protocol.bacnet;

import java.util.List;

/**
 * A GetEventInformation-ACK: one page of event summaries. When {@code moreEvents} is set, the application asks again
 * with the object identifier of the last summary to get the next page.
 */
public record EventInformation(List<EventSummary> summaries, boolean moreEvents) {
    public EventInformation {
        summaries = List.copyOf(summaries);
    }
}
