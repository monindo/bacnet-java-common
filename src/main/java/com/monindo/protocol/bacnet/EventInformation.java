package com.monindo.protocol.bacnet;

import java.util.List;

/**
 * The answer to a GetEventInformation request: one page of event summaries. If {@code moreEvents} is {@code true},
 * ask again with the object of the last summary to get the next page.
 *
 * @param summaries  the summaries of this page; the record keeps an unmodifiable copy
 * @param moreEvents {@code true} if more summaries follow
 */
public record EventInformation(List<EventSummary> summaries, boolean moreEvents) {
    /**
     * Copies the list.
     *
     * @throws NullPointerException if {@code summaries} or one of its elements is {@code null}
     */
    public EventInformation {
        summaries = List.copyOf(summaries);
    }
}
