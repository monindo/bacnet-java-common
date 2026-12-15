/**
 * Typed Java values for the constructed datatypes of BACnet.
 *
 * <p>A property value arrives as a generic {@link com.monindo.protocol.bacnet.BACnetValue}. A
 * {@link com.monindo.protocol.bacnet.type.Datatype} turns it into a typed value and back, and
 * {@link com.monindo.protocol.bacnet.type.PropertyDatatypes} gives the datatype of a standard property. The generic
 * value is never changed, so unknown and proprietary data is kept as it was received.
 */
package com.monindo.protocol.bacnet.type;
