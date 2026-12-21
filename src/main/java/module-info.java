/**
 * The values, identifiers, datatypes, failures and node that the BACnet client and the BACnet server share.
 *
 * <p>An application seldom adds this module alone. The modules {@code com.monindo.protocol.bacnet.client} and
 * {@code com.monindo.protocol.bacnet.server} require it transitively, so their users get these types with them.
 *
 * {@snippet id=object-identifier :
 * DeviceIdentifier device = DeviceIdentifier.of(1001);
 * ObjectIdentifier sensor = ObjectIdentifier.of(ObjectType.ANALOG_INPUT, 3);
 * PropertyReference value = PropertyReference.of(PropertyIdentifier.PRESENT_VALUE);
 * PropertyReference slot8 = PropertyReference.of(PropertyIdentifier.PRIORITY_ARRAY, 8);  // one element
 * PropertyReference size = PropertyReference.of(PropertyIdentifier.PRIORITY_ARRAY, 0);   // the number of elements
 * }
 *
 * <h2>Packages</h2>
 * <table class="striped">
 *   <caption>Packages of the module</caption>
 *   <thead>
 *     <tr><th scope="col">Package</th><th scope="col">Holds</th></tr>
 *   </thead>
 *   <tbody>
 *     <tr><th scope="row">{@link com.monindo.protocol.bacnet}</th><td>identifiers, addresses, values, the
 *         enumerations of the standard, the parameters and answers of the services, and the failures</td></tr>
 *     <tr><th scope="row">{@link com.monindo.protocol.bacnet.type}</th><td>Java records for the constructed
 *         datatypes, such as schedules and recipient lists, and the datatypes that convert them</td></tr>
 *     <tr><th scope="row">{@link com.monindo.protocol.bacnet.node}</th><td>the node that a client and a server of
 *         one application share; foreign devices, BBMDs and virtual networks</td></tr>
 *     <tr><th scope="row">{@link com.monindo.protocol.bacnet.diagnostics}</th><td>the diagnostic events</td></tr>
 *     <tr><th scope="row">{@link com.monindo.protocol.bacnet.json}</th><td>values as JSON</td></tr>
 *     <tr><th scope="row">{@link com.monindo.protocol.bacnet.ede}</th><td>EDE point lists of layout 2.3: one
 *         file or a whole set of four files</td></tr>
 *     <tr><th scope="row">{@link com.monindo.protocol.bacnet.link}</th><td>data links of the application, and a
 *         network in memory for tests</td></tr>
 *   </tbody>
 * </table>
 *
 * <h2>Rules for all types</h2>
 * <ul>
 *   <li>Each value is immutable and thread-safe. It checks its content when it is made, and throws
 *       {@link java.lang.IllegalArgumentException} for content out of range.</li>
 *   <li>No method accepts {@code null}, unless its description says so. A {@code null} argument causes a
 *       {@link java.lang.NullPointerException}.</li>
 *   <li>Each failure of an exchange is a subclass of the checked
 *       {@link com.monindo.protocol.bacnet.BACnetException}.</li>
 *   <li>The library keeps what it does not know: a proprietary enumeration value, an unknown alternative of a choice,
 *       or context-tagged data stay as they were received.</li>
 *   <li>Each reader of network data, JSON or EDE files has limits, and does not trust its input.</li>
 * </ul>
 *
 * @spec https://bacnet.org/ ANSI/ASHRAE Standard 135-2020, BACnet: A Data Communication Protocol for Building
 *       Automation and Control Networks
 */
// The internal packages are exported only to the client and server modules. Those modules are built after this one,
// so javac cannot see them here: the "module not found" lint on the qualified exports is suppressed for that reason.
@SuppressWarnings("module")
module com.monindo.protocol.bacnet.common {
    exports com.monindo.protocol.bacnet;
    exports com.monindo.protocol.bacnet.diagnostics;
    exports com.monindo.protocol.bacnet.ede;
    exports com.monindo.protocol.bacnet.json;
    exports com.monindo.protocol.bacnet.link;
    exports com.monindo.protocol.bacnet.node;
    exports com.monindo.protocol.bacnet.type;

    exports com.monindo.protocol.bacnet.codec to com.monindo.protocol.bacnet.client, com.monindo.protocol.bacnet.server;
    exports com.monindo.protocol.bacnet.network to com.monindo.protocol.bacnet.client, com.monindo.protocol.bacnet.server;
    exports com.monindo.protocol.bacnet.transport to com.monindo.protocol.bacnet.client,
            com.monindo.protocol.bacnet.server;
    exports com.monindo.protocol.bacnet.transport.sc to com.monindo.protocol.bacnet.client,
            com.monindo.protocol.bacnet.server;
    exports com.monindo.protocol.bacnet.apdu to com.monindo.protocol.bacnet.client, com.monindo.protocol.bacnet.server;
    exports com.monindo.protocol.bacnet.tsm to com.monindo.protocol.bacnet.client, com.monindo.protocol.bacnet.server;
    exports com.monindo.protocol.bacnet.support to com.monindo.protocol.bacnet.client, com.monindo.protocol.bacnet.server;
    exports com.monindo.protocol.bacnet.node.internal to com.monindo.protocol.bacnet.client,
            com.monindo.protocol.bacnet.server;
}
