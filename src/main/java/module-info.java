/**
 * BACnet common layer: values, identifiers, exceptions and generated enumerations (exported), plus the
 * codecs, the BACnet/IP and BACnet/SC transports, the transaction state machine and the node that the client and the
 * server of one application share. The
 * internal packages are exported only to the client and server modules. Those modules are built after this one, so
 * javac cannot see them here: the "module not found" lint on the qualified exports is suppressed, and only for them.
 */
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
