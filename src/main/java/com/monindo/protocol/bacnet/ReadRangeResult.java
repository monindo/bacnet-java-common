package com.monindo.protocol.bacnet;

import java.util.List;
import java.util.Objects;
import java.util.OptionalLong;

/**
 * The answer to a ReadRange request: a ReadRange-ACK.
 *
 * <p>{@code itemData} holds the elements of the items in the order of the device. The library does not split them
 * into items, because the form of an item depends on the property: for example, a log record has several tagged
 * elements, and one of them is optional. Decode the items with the datatype of the property, such as
 * {@link com.monindo.protocol.bacnet.type.LogRecord#TYPE}.
 *
 * <p>To read a long list, read again from the item after the last one while {@code moreItems} is {@code true}.
 *
 * @param object              the object that was read
 * @param property            the property that was read, with an array index if any
 * @param firstItem           {@code true} if the items hold the first item of the list
 * @param lastItem            {@code true} if the items hold the last item of the list
 * @param moreItems           {@code true} if more items match the range than the answer holds
 * @param itemCount           the number of items, as the device gives it
 * @param itemData            the elements of the items, in order; the record keeps an unmodifiable copy
 * @param firstSequenceNumber the sequence number of the first item, if the device sends it: a read by sequence
 *                            number or by time gives it
 */
public record ReadRangeResult(ObjectIdentifier object, PropertyReference property, boolean firstItem,
                              boolean lastItem, boolean moreItems, long itemCount, List<BACnetValue> itemData,
                              OptionalLong firstSequenceNumber) {
    /**
     * Checks the components and copies the list.
     *
     * @throws NullPointerException if a component or an element is {@code null}
     */
    public ReadRangeResult {
        Objects.requireNonNull(object, "object");
        Objects.requireNonNull(property, "property");
        itemData = List.copyOf(itemData);
        Objects.requireNonNull(firstSequenceNumber, "firstSequenceNumber");
    }
}
