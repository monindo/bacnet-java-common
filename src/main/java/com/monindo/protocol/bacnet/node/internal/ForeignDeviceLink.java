package com.monindo.protocol.bacnet.node.internal;

import com.monindo.protocol.bacnet.BACnetAddress;
import com.monindo.protocol.bacnet.transport.BipLink;
import com.monindo.protocol.bacnet.transport.Bvlc;
import com.monindo.protocol.bacnet.transport.Link;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.Arrays;

/**
 * The B/IP link of a foreign device: unicasts go as usual, a broadcast goes to the BBMD as
 * Distribute-Broadcast-To-Network and never onto the local subnet.
 */
final class ForeignDeviceLink implements Link {

    private final BipLink bip;
    private final BACnetAddress bbmd;

    ForeignDeviceLink(BipLink bip, InetSocketAddress bbmd) {
        this.bip = bip;
        this.bbmd = BACnetAddress.ip(bbmd);
    }

    BipLink bip() {
        return bip;
    }

    @Override
    public void send(byte[] datagram, BACnetAddress destination) throws IOException {
        bip.send(datagram, destination);
    }

    @Override
    public void broadcast(byte[] datagram) throws IOException {
        byte[] distribute = datagram.clone();
        distribute[1] = (byte) Bvlc.DISTRIBUTE_BROADCAST_TO_NETWORK;
        try {
            bip.send(distribute, bbmd);
        } finally {
            Arrays.fill(distribute, (byte) 0);
        }
    }

    @Override
    public void close() {
        bip.close();
    }
}
