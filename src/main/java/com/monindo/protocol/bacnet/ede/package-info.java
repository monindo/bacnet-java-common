/**
 * EDE (engineering data exchange) files: the CSV point lists of BACnet devices, in the layout 2.3 that the BACnet
 * Interest Group Europe publishes. {@link com.monindo.protocol.bacnet.ede.Ede} reads and writes one file or a whole set.
 *
 * <table class="striped">
 *   <caption>Main types</caption>
 *   <thead>
 *     <tr><th scope="col">Type</th><th scope="col">What it is</th></tr>
 *   </thead>
 *   <tbody>
 *     <tr><th scope="row">{@link com.monindo.protocol.bacnet.ede.EdeSet}</th>
 *         <td>The four files of a set: the EDE file, the state texts, the units and the object types</td></tr>
 *     <tr><th scope="row">{@link com.monindo.protocol.bacnet.ede.EdeDocument}</th>
 *         <td>The EDE file: a header and the data points</td></tr>
 *     <tr><th scope="row">{@link com.monindo.protocol.bacnet.ede.EdePoint}</th>
 *         <td>One data point: one object of one device</td></tr>
 *     <tr><th scope="row">{@link com.monindo.protocol.bacnet.ede.EdeReadOptions}</th>
 *         <td>Character set, separator, strict reading and limits</td></tr>
 *     <tr><th scope="row">{@link com.monindo.protocol.bacnet.ede.EdeWriteOptions}</th>
 *         <td>Separator, treatment of formulas and character set</td></tr>
 *     <tr><th scope="row">{@link com.monindo.protocol.bacnet.ede.EdeWarning}</th>
 *         <td>What the reader accepted but reports</td></tr>
 *   </tbody>
 * </table>
 *
 * <p>The reader does not trust its input: {@link com.monindo.protocol.bacnet.ede.EdeLimits} bounds each file, and
 * neither an {@link com.monindo.protocol.bacnet.ede.EdeFormatException} nor a warning holds text of the input. The
 * writer protects the reader of the file: a text cannot add a field or a row, and by default a text that a spreadsheet
 * program could run as a formula gets an apostrophe.
 *
 * <p>Every value type of the package is an immutable record or enum; {@link com.monindo.protocol.bacnet.ede.Ede} has
 * no state. A {@code null} argument throws {@link java.lang.NullPointerException}. The methods that get a stream or
 * an {@link java.lang.Appendable} do not close it.
 */
package com.monindo.protocol.bacnet.ede;
