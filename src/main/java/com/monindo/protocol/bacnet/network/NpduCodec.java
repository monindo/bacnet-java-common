package com.monindo.protocol.bacnet.network;

import com.monindo.protocol.bacnet.codec.ByteReader;
import com.monindo.protocol.bacnet.codec.ByteWriter;
import com.monindo.protocol.bacnet.codec.DecodeException;

/** NPDU encoding and decoding with strict receive rules (clause 6). */
public final class NpduCodec {

    /** The only protocol version. */
    public static final int VERSION = 0x01;
    /** Largest MAC length accepted in DADR or SADR. */
    public static final int MAX_MAC = 8;

    private NpduCodec() {
    }

    /**
     * Decodes the NPDU header from {@code r}, which spans the NPDU and its payload. Rejects: a version other than 1,
     * reserved control bits, SLEN 0 or SNET 0xFFFF, SNET 0, MACs longer than {@value #MAX_MAC}, truncation.
     */
    public static Npdu decode(ByteReader r) throws DecodeException {
        int version = r.u8();
        if (version != VERSION) {
            throw new DecodeException("NPDU version " + version);
        }
        int control = r.u8();
        if ((control & 0x50) != 0) {
            throw new DecodeException("reserved NPDU control bits set");
        }
        boolean networkMessage = (control & 0x80) != 0;
        boolean hasDestination = (control & 0x20) != 0;
        boolean hasSource = (control & 0x08) != 0;
        boolean expectingReply = (control & 0x04) != 0;
        int priority = control & 0x03;

        int dnet = -1;
        byte[] dadr = null;
        if (hasDestination) {
            dnet = r.u16();
            if (dnet == 0) {
                throw new DecodeException("DNET 0");
            }
            int dlen = r.u8();
            if (dlen > MAX_MAC) {
                throw new DecodeException("DLEN " + dlen);
            }
            dadr = r.bytes(dlen);
        }
        int snet = -1;
        byte[] sadr = null;
        if (hasSource) {
            snet = r.u16();
            if (snet == 0 || snet == Npdu.GLOBAL_BROADCAST) {
                throw new DecodeException("SNET " + snet);
            }
            int slen = r.u8();
            if (slen == 0 || slen > MAX_MAC) {
                throw new DecodeException("SLEN " + slen);
            }
            sadr = r.bytes(slen);
        }
        int hopCount = -1;
        if (hasDestination) {
            hopCount = r.u8();
        }
        int messageType = -1;
        int vendorId = -1;
        if (networkMessage) {
            messageType = r.u8();
            if (messageType >= 0x80) {
                vendorId = r.u16();
            }
        }
        return new Npdu(expectingReply, priority, dnet, dadr, snet, sadr, hopCount, messageType, vendorId,
                r.position(), r.remaining());
    }

    /**
     * Writes an NPDU header for an APDU. {@code destinationNet} &lt; 0 means a local destination; otherwise
     * {@code destinationMac} (empty for a broadcast on that network) and hop count 255 are written.
     */
    public static void encodeApduHeader(ByteWriter w, boolean expectingReply, int destinationNet,
                                        byte[] destinationMac) {
        int control = expectingReply ? 0x04 : 0;
        if (destinationNet >= 0) {
            control |= 0x20;
        }
        w.u8(VERSION).u8(control);
        if (destinationNet >= 0) {
            if (destinationMac.length > MAX_MAC) {
                throw new IllegalArgumentException("MAC longer than " + MAX_MAC);
            }
            w.u16(destinationNet).u8(destinationMac.length).bytes(destinationMac).u8(255);
        }
    }
}
