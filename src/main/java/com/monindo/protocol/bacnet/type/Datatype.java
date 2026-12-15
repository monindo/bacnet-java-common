package com.monindo.protocol.bacnet.type;

import com.monindo.protocol.bacnet.BACnetProtocolException;
import com.monindo.protocol.bacnet.BACnetValue;

/**
 * Converts between the generic form of a value and a Java type. An application can implement it for a proprietary
 * datatype.
 *
 * @param <T> the Java type
 */
public interface Datatype<T> {

    /** The name of the datatype, for messages. */
    String name();

    /**
     * The typed value of {@code value}, as a property read returns it.
     *
     * @throws BACnetProtocolException when the value does not have the form of this datatype
     */
    T decode(BACnetValue value) throws BACnetProtocolException;

    /** The generic form of {@code value}, as a property write takes it. */
    BACnetValue encode(T value);
}
