/**
 * Java records for the constructed datatypes of BACnet, and the datatypes that convert them.
 *
 * <p>A property value arrives as a generic {@link com.monindo.protocol.bacnet.BACnetValue}: a tree of tagged values.
 * A {@link com.monindo.protocol.bacnet.type.Datatype} converts it to a Java record and back. The application never
 * reads or writes tags.
 *
 * {@snippet class=JavadocSnippetsTest region=datatype}
 *
 * <h2>Where to find a datatype</h2>
 * <ul>
 *   <li>Each record of this package has a {@code TYPE} constant: for example
 *       {@link com.monindo.protocol.bacnet.type.DateTime#TYPE}.</li>
 *   <li>{@link com.monindo.protocol.bacnet.type.Datatypes} has the primitive datatypes, and
 *       {@link com.monindo.protocol.bacnet.type.Datatypes#listOf(Datatype) listOf} for an array or a list.</li>
 *   <li>{@link com.monindo.protocol.bacnet.type.PropertyDatatypes} gives the datatype of a standard property, when
 *       the application knows the object type and the property only at run time.</li>
 * </ul>
 *
 * <h2>How the records map the standard</h2>
 * <table class="striped">
 *   <caption>Shapes of the datatypes</caption>
 *   <thead>
 *     <tr><th scope="col">Datatype in the standard</th><th scope="col">Java</th></tr>
 *   </thead>
 *   <tbody>
 *     <tr><th scope="row">SEQUENCE</th><td>a record, with one component for each field. An optional field is an
 *         {@code Optional}; a SEQUENCE OF is a {@code List}.</td></tr>
 *     <tr><th scope="row">CHOICE</th><td>a sealed interface, with one record for each alternative, and an
 *         {@code Unknown} record for an alternative that this version of the library does not know. Use a
 *         {@code switch} with patterns.</td></tr>
 *     <tr><th scope="row">BIT STRING with named bits</th><td>a record, with one {@code boolean} for each named bit.
 *         Some records also keep the other bits that are set.</td></tr>
 *     <tr><th scope="row">ENUMERATED</th><td>an enumeration of the package {@code com.monindo.protocol.bacnet} if the
 *         library has one, such as {@link com.monindo.protocol.bacnet.EventState}; else a {@code long}, and the
 *         description of the component names the enumeration.</td></tr>
 *   </tbody>
 * </table>
 *
 * <p>The generic value is never changed. A value that a datatype cannot decode stays available as it was received,
 * and so do unknown and proprietary data.
 */
package com.monindo.protocol.bacnet.type;
