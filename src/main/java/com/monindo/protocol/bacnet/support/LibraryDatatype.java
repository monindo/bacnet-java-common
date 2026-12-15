package com.monindo.protocol.bacnet.support;

import com.monindo.protocol.bacnet.type.Datatype;

/**
 * Marks the datatypes of the library. The JSON form knows their Java types by their names; a datatype of an
 * application has no mark, so its name never selects a Java type.
 */
public interface LibraryDatatype {

    /** The element datatype of a list datatype, or {@code null} for another datatype. */
    default Datatype<?> element() {
        return null;
    }
}
