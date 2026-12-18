/**
 * The node: the one link, state of the transactions and Device identity that the client and the server of one
 * application share.
 *
 * <table class="striped">
 *   <caption>Types of the package</caption>
 *   <thead>
 *     <tr><th scope="col">Type</th><th scope="col">Use</th></tr>
 *   </thead>
 *   <tbody>
 *     <tr><th scope="row">{@link BACnetNode}</th><td>Build a node, and give it to a client and a server.</td></tr>
 *     <tr><th scope="row">{@link NodeLimits}</th><td>Change the limits of the transactions and the decoders.</td></tr>
 *     <tr><th scope="row">{@link ForeignDevice}, {@link ForeignDeviceStatus}</th><td>Reach a BACnet/IP network
 *         through a BBMD on another subnet.</td></tr>
 *     <tr><th scope="row">{@link BbmdSettings}</th><td>Make the node the BBMD of its subnet.</td></tr>
 *     <tr><th scope="row">{@link VirtualNetwork}</th><td>Show devices of another protocol as BACnet devices behind
 *         a router.</td></tr>
 *   </tbody>
 * </table>
 *
 * <p>An application that has only a client, or only a server, does not need a node: the client and the server make
 * their own.
 */
package com.monindo.protocol.bacnet.node;
