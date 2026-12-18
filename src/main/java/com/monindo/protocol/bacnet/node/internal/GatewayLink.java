package com.monindo.protocol.bacnet.node.internal;

import com.monindo.protocol.bacnet.BACnetAddress;
import com.monindo.protocol.bacnet.network.Npdu;
import com.monindo.protocol.bacnet.transport.Link;
import java.io.IOException;

/**
 * What the application of a gateway node sends through: its own link, and the router for what is addressed to the
 * virtual network (a remote address on it, a remote broadcast to it, or a global broadcast, which goes to both).
 */
final class GatewayLink implements Link {

    /** The BVLC header, the NPDU version and the control octet come before DNET. */
    private static final int DNET_OFFSET = 6;

    private final Link real;
    private final Router router;

    GatewayLink(Link real, Router router) {
        this.real = real;
        this.router = router;
    }

    Link real() {
        return real;
    }

    @Override
    public void send(byte[] datagram, BACnetAddress destination) throws IOException {
        if (destination.isRemote() && destination.network() == router.virtualNetwork()) {
            router.fromGateway(datagram, false);
        } else {
            real.send(datagram, destination);
        }
    }

    @Override
    public void broadcast(byte[] datagram) throws IOException {
        int dnet = destination(datagram);
        if (dnet == router.virtualNetwork()) {
            router.fromGateway(datagram, true);
            return;
        }
        real.broadcast(datagram);
        if (dnet == Npdu.GLOBAL_BROADCAST) {
            router.fromGateway(datagram, true);
        }
    }

    /** DNET of a BACnet/IP-framed NPDU, or -1. */
    private static int destination(byte[] datagram) {
        if (datagram.length < DNET_OFFSET + 2 || (datagram[DNET_OFFSET - 1] & 0x20) == 0) {
            return -1;
        }
        return ((datagram[DNET_OFFSET] & 0xFF) << 8) | (datagram[DNET_OFFSET + 1] & 0xFF);
    }

    @Override
    public void close() {
        real.close();
    }
}
