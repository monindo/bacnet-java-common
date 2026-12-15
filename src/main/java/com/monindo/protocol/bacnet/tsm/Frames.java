package com.monindo.protocol.bacnet.tsm;

import com.monindo.protocol.bacnet.BACnetAddress;
import com.monindo.protocol.bacnet.apdu.Apdu;
import com.monindo.protocol.bacnet.apdu.ApduCodec;
import com.monindo.protocol.bacnet.network.NpduCodec;
import com.monindo.protocol.bacnet.transport.Bvlc;
import com.monindo.protocol.bacnet.transport.BvlcCodec;
import com.monindo.protocol.bacnet.codec.ByteWriter;
import com.monindo.protocol.bacnet.transport.UdpTransport;

/** Builds whole BACnet/IP datagrams (BVLC + NPDU + APDU). */
public final class Frames {

    private Frames() {
    }

    /** A unicast datagram to {@code peer} (through its router when the peer is remote). */
    public static byte[] unicast(BACnetAddress peer, boolean expectingReply, Apdu apdu) {
        ByteWriter w = new ByteWriter(UdpTransport.MAX_DATAGRAM);
        if (peer.isRemote()) {
            NpduCodec.encodeApduHeader(w, expectingReply, peer.network(), peer.mac());
        } else {
            NpduCodec.encodeApduHeader(w, expectingReply, -1, null);
        }
        ApduCodec.encode(w, apdu);
        // Intermediate copies are overwritten: the APDU may carry a password.
        byte[] npdu = w.toByteArray();
        w.wipe();
        try {
            return BvlcCodec.wrap(Bvlc.ORIGINAL_UNICAST_NPDU, npdu);
        } finally {
            java.util.Arrays.fill(npdu, (byte) 0);
        }
    }

    /** A network-layer message as a local broadcast; {@code messageType} below 0x80. */
    public static byte[] networkMessage(int messageType, byte[] payload) {
        ByteWriter w = new ByteWriter(UdpTransport.MAX_DATAGRAM);
        w.u8(NpduCodec.VERSION).u8(0x80).u8(messageType).bytes(payload);
        return BvlcCodec.wrap(Bvlc.ORIGINAL_BROADCAST_NPDU, w.toByteArray());
    }

    /** A local broadcast for one remote network, which routers forward: DNET {@code network}, DLEN 0. */
    public static byte[] broadcast(int network, Apdu apdu) {
        ByteWriter w = new ByteWriter(UdpTransport.MAX_DATAGRAM);
        NpduCodec.encodeApduHeader(w, false, network, new byte[0]);
        ApduCodec.encode(w, apdu);
        return BvlcCodec.wrap(Bvlc.ORIGINAL_BROADCAST_NPDU, w.toByteArray());
    }

    /** A local broadcast datagram (Original-Broadcast-NPDU); {@code global} adds DNET 0xFFFF. */
    public static byte[] broadcast(boolean global, Apdu apdu) {
        ByteWriter w = new ByteWriter(UdpTransport.MAX_DATAGRAM);
        NpduCodec.encodeApduHeader(w, false, global ? 0xFFFF : -1, new byte[0]);
        ApduCodec.encode(w, apdu);
        return BvlcCodec.wrap(Bvlc.ORIGINAL_BROADCAST_NPDU, w.toByteArray());
    }
}
