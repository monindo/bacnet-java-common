package com.monindo.protocol.bacnet;

import java.util.List;
import java.util.Objects;
import java.util.OptionalLong;

/**
 * A ReadRange-ACK.
 *
 * <p>{@code itemData} holds the decoded elements in the order the device sent them, not split into items: the shape
 * of one item depends on the property (a log record is several tagged elements, one of them optional), so the
 * application that knows the property interprets them. {@code itemCount} is the count the device declared.
 *
 * @param object              the object read
 * @param property            the property read and its optional array index
 * @param firstItem           result flag first-item: the first item of the list is included
 * @param lastItem            result flag last-item: the last item of the list is included
 * @param moreItems           result flag more-items: more items matched than were returned
 * @param itemCount           number of items returned
 * @param itemData            the elements of the returned items
 * @param firstSequenceNumber sequence number of the first item, when the device sends it
 */
public record ReadRangeResult(ObjectIdentifier object, PropertyReference property, boolean firstItem,
                              boolean lastItem, boolean moreItems, long itemCount, List<BACnetValue> itemData,
                              OptionalLong firstSequenceNumber) {
    public ReadRangeResult {
        Objects.requireNonNull(object, "object");
        Objects.requireNonNull(property, "property");
        itemData = List.copyOf(itemData);
        Objects.requireNonNull(firstSequenceNumber, "firstSequenceNumber");
    }
}
