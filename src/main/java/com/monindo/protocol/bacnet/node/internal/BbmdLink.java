package com.monindo.protocol.bacnet.node.internal;

import com.monindo.protocol.bacnet.BACnetAddress;
import com.monindo.protocol.bacnet.transport.BipLink;
import com.monindo.protocol.bacnet.transport.Bvlc;
import com.monindo.protocol.bacnet.transport.Link;
import java.io.IOException;
import java.util.Arrays;

/** The B/IP link of a BBMD: its own broadcasts go to its subnet, then to its peers and foreign devices. */
final class BbmdLink implements Link {

    private final BipLink bip;
    private final Bbmd bbmd;

    BbmdLink(BipLink bip, Bbmd bbmd) {
        this.bip = bip;
        this.bbmd = bbmd;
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
        bip.broadcast(datagram);
        byte[] npdu = Arrays.copyOfRange(datagram, Bvlc.HEADER_LENGTH, datagram.length);
        try {
            bbmd.originated(npdu);
        } finally {
            Arrays.fill(npdu, (byte) 0);
        }
    }

    @Override
    public void close() {
        bip.close();
    }
}
