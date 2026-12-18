/**
 * The BACnet values, identifiers, enumerations and failures that the client and the server share.
 *
 * <h2>Identifiers and addresses</h2>
 * <table class="striped">
 *   <caption>Identifiers and addresses</caption>
 *   <thead>
 *     <tr><th scope="col">Type</th><th scope="col">Holds</th></tr>
 *   </thead>
 *   <tbody>
 *     <tr><th scope="row">{@link DeviceIdentifier}</th><td>a device, by the instance of its Device object</td></tr>
 *     <tr><th scope="row">{@link ObjectIdentifier}, {@link ObjectType}</th><td>an object of a device: its type and
 *         its instance</td></tr>
 *     <tr><th scope="row">{@link PropertyIdentifier}, {@link PropertyReference}</th><td>a property of an object,
 *         and as an option one element of an array</td></tr>
 *     <tr><th scope="row">{@link BACnetAddress}</th><td>where a device is: on BACnet/IP, BACnet/IPv6, BACnet/SC, a
 *         data link, or behind a router</td></tr>
 *     <tr><th scope="row">{@link SecureConnect}</th><td>the hub, credentials and timers of a BACnet/SC
 *         node</td></tr>
 *   </tbody>
 * </table>
 *
 * <h2>Values</h2>
 * <table class="striped">
 *   <caption>Values</caption>
 *   <thead>
 *     <tr><th scope="col">Type</th><th scope="col">Holds</th></tr>
 *   </thead>
 *   <tbody>
 *     <tr><th scope="row">{@link BACnetValue}</th><td>a value as the network carries it: one record for each
 *         application datatype, and the context-tagged data that the library keeps as received</td></tr>
 *     <tr><th scope="row">{@link PropertyValue}, {@link Priority}</th><td>a property with its value, and the priority
 *         of a write</td></tr>
 *     <tr><th scope="row">{@link TimeStamp}, {@link EventTransitions}</th><td>parts of alarms and events</td></tr>
 *   </tbody>
 * </table>
 *
 * <p>To convert a constructed value, such as a schedule, to a Java record, use the
 * {@linkplain com.monindo.protocol.bacnet.type datatypes}.
 *
 * <h2>Requests and answers</h2>
 * <table class="striped">
 *   <caption>Requests and answers</caption>
 *   <thead>
 *     <tr><th scope="col">Service</th><th scope="col">Request</th><th scope="col">Answer</th></tr>
 *   </thead>
 *   <tbody>
 *     <tr><th scope="row">ReadPropertyMultiple</th><td>{@link ReadAccessSpecification}</td>
 *         <td>{@link PropertyResult}</td></tr>
 *     <tr><th scope="row">WritePropertyMultiple</th><td>{@link WriteAccessSpecification}</td><td></td></tr>
 *     <tr><th scope="row">ReadRange</th><td>{@link RangeSpec}</td><td>{@link ReadRangeResult}</td></tr>
 *     <tr><th scope="row">AtomicReadFile</th><td></td><td>{@link FileStreamResult}, {@link FileRecordResult}</td></tr>
 *     <tr><th scope="row">GetEventInformation</th><td></td><td>{@link EventInformation}, {@link EventSummary}</td></tr>
 *     <tr><th scope="row">GetAlarmSummary</th><td></td><td>{@link AlarmSummary}</td></tr>
 *     <tr><th scope="row">GetEnrollmentSummary</th><td>{@link EnrollmentFilter}</td>
 *         <td>{@link EnrollmentSummary}</td></tr>
 *     <tr><th scope="row">DeviceCommunicationControl</th><td>{@link CommunicationState}</td><td></td></tr>
 *     <tr><th scope="row">ReinitializeDevice</th><td>{@link ReinitializedState}</td><td></td></tr>
 *     <tr><th scope="row">BBMD tables</th><td>{@link BroadcastDistributionEntry}</td>
 *         <td>{@link ForeignDeviceEntry}</td></tr>
 *   </tbody>
 * </table>
 *
 * <h2>Enumerations</h2>
 * The enumerations that a device can extend, such as {@link ObjectType}, {@link PropertyIdentifier} and
 * {@link ErrorCode}, are open: see {@link OpenEnumeration}. They keep a proprietary value, or a value of a later
 * revision of the standard, as they receive it. The closed enumerations, such as {@link Segmentation}, are Java
 * enums.
 *
 * <h2>Failures</h2>
 * Each failure of an exchange is a subclass of the checked {@link BACnetException}. Its description tells the
 * failures apart, and says for each one if the device can have done the request.
 *
 * <h2>Rules for all types</h2>
 * <ul>
 *   <li>Each value is immutable and thread-safe. It checks its content when it is made, and throws
 *       {@link IllegalArgumentException} for content out of range.</li>
 *   <li>No method accepts {@code null}, unless its description says so. A {@code null} argument causes a
 *       {@link NullPointerException}.</li>
 *   <li>A value copies each array that it gets, and returns a copy of each array that it holds.</li>
 * </ul>
 *
 * @spec https://bacnet.org/ ANSI/ASHRAE Standard 135-2020, BACnet: A Data Communication Protocol for Building
 *       Automation and Control Networks
 */
package com.monindo.protocol.bacnet;
