package com.monindo.protocol.bacnet.type;

import com.monindo.protocol.bacnet.BACnetProtocolException;
import com.monindo.protocol.bacnet.BACnetValue;

/**
 * Converts between the generic form of a value, a {@link BACnetValue}, and a Java type. The library has a datatype
 * for each primitive and constructed datatype of the standard: see {@link Datatypes} and the {@code TYPE} constant of
 * each record of this package. An application can implement it for a proprietary datatype.
 *
 * {@snippet class=JavadocSnippetsTest region=datatype}
 *
 * @param <T> the Java type
 */
public interface Datatype<T> {

    /**
     * The name of the datatype, for messages.
     *
     * @return the name, such as {@code DateTime}
     */
    String name();

    /**
     * Converts a generic value, as a property read gives it, to the Java type.
     *
     * @param value the generic value
     * @return the typed value
     * @throws BACnetProtocolException if the value does not have the form of this datatype
     */
    T decode(BACnetValue value) throws BACnetProtocolException;

    /**
     * Converts a typed value to its generic form, as a property write takes it.
     *
     * @param value the typed value
     * @return the generic value
     */
    BACnetValue encode(T value);
}
