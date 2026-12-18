/**
 * The data links that an application gives to a {@link com.monindo.protocol.bacnet.node.BACnetNode}, and a network
 * in memory for tests.
 *
 * <p>Implement {@link com.monindo.protocol.bacnet.link.DataLink} to run BACnet over a medium that the library does
 * not have. Use {@link com.monindo.protocol.bacnet.link.InMemoryNetwork} to test a client and a server in one
 * process, without sockets.
 */
package com.monindo.protocol.bacnet.link;
