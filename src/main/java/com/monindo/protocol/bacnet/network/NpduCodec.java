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
     * Writes a whole NPDU header, as a router forwards it: the control octet, DNET/DLEN/DADR when
     * {@code destinationNet} &gt;= 0 ({@code destinationMac} empty for a broadcast), SNET/SLEN/SADR when
     * {@code sourceNet} &gt;= 0, the hop count when there is a destination, and the message type (and vendor) of a
     * network message when {@code messageType} &gt;= 0.
     *
     * @throws IllegalArgumentException for a MAC longer than {@value #MAX_MAC}, an empty SADR, or a hop count outside
     *                                  0..255
     */
    public static void encodeHeader(ByteWriter w, boolean expectingReply, int priority, int destinationNet,
                                    byte[] destinationMac, int sourceNet, byte[] sourceMac, int hopCount,
                                    int messageType, int vendorId) {
        int control = (priority & 0x03) | (expectingReply ? 0x04 : 0);
        if (messageType >= 0) {
            control |= 0x80;
        }
        if (destinationNet >= 0) {
            control |= 0x20;
            if (destinationMac.length > MAX_MAC || hopCount < 0 || hopCount > 255) {
                throw new IllegalArgumentException("bad destination");
            }
        }
        if (sourceNet >= 0) {
            control |= 0x08;
            if (sourceMac.length == 0 || sourceMac.length > MAX_MAC) {
                throw new IllegalArgumentException("bad source");
            }
        }
        w.u8(VERSION).u8(control);
        if (destinationNet >= 0) {
            w.u16(destinationNet).u8(destinationMac.length).bytes(destinationMac);
        }
        if (sourceNet >= 0) {
            w.u16(sourceNet).u8(sourceMac.length).bytes(sourceMac);
        }
        if (destinationNet >= 0) {
            w.u8(hopCount);
        }
        if (messageType >= 0) {
            w.u8(messageType);
            if (messageType >= 0x80) {
                w.u16(vendorId);
            }
        }
    }

    /**
     * Writes an NPDU header for an APDU. {@code destinationNet} &lt; 0 means a local destination; otherwise
     * {@code destinationMac} (empty for a broadcast on that network) and hop count 255 are written.
     */
    public static void encodeApduHeader(ByteWriter w, boolean expectingReply, int destinationNet,
                                        byte[] destinationMac) {
        encodeApduHeader(w, expectingReply, 0, destinationNet, destinationMac);
    }

    /**
     * Same as {@link #encodeApduHeader(ByteWriter, boolean, int, byte[])} with a network priority, 0 (normal) to 3
     * (life safety).
     *
     * @throws IllegalArgumentException for a priority outside 0..3 or a MAC longer than {@value #MAX_MAC}
     */
    public static void encodeApduHeader(ByteWriter w, boolean expectingReply, int priority, int destinationNet,
                                        byte[] destinationMac) {
        if (priority < 0 || priority > 3) {
            throw new IllegalArgumentException("network priority out of range 0..3: " + priority);
        }
        int control = priority | (expectingReply ? 0x04 : 0);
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
