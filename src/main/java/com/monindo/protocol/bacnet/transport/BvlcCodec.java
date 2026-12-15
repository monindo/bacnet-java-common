package com.monindo.protocol.bacnet.transport;

import com.monindo.protocol.bacnet.codec.ByteReader;
import com.monindo.protocol.bacnet.codec.ByteWriter;
import com.monindo.protocol.bacnet.codec.DecodeException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.UnknownHostException;

/** BVLC (Annex J) encoding and decoding. */
public final class BvlcCodec {

    private BvlcCodec() {
    }

    /** Thrown for a datagram whose BVLC length differs from its size: it must be dropped. */
    public static final class LengthMismatch extends DecodeException {
        private static final long serialVersionUID = 1L;
        private final int declared;
        private final int actual;

        LengthMismatch(int declared, int actual) {
            super("BVLC length " + declared + " for a datagram of " + actual + " octets");
            this.declared = declared;
            this.actual = actual;
        }

        public int declared() {
            return declared;
        }

        public int actual() {
            return actual;
        }
    }

    /** Decodes the BVLC header of a whole datagram {@code data[0, length)}. */
    public static Bvlc decode(byte[] data, int length) throws DecodeException {
        ByteReader r = new ByteReader(data, 0, length);
        int type = r.u8();
        if (type != Bvlc.TYPE_BIP) {
            throw new DecodeException("BVLC type " + type);
        }
        int function = r.u8();
        int declared = r.u16();
        if (declared != length) {
            throw new LengthMismatch(declared, length);
        }
        return switch (function) {
            case Bvlc.ORIGINAL_UNICAST_NPDU, Bvlc.ORIGINAL_BROADCAST_NPDU, Bvlc.DISTRIBUTE_BROADCAST_TO_NETWORK ->
                    new Bvlc(function, null, -1, r.position(), r.remaining());
            case Bvlc.FORWARDED_NPDU -> {
                InetSocketAddress origin = readBip(r);
                yield new Bvlc(function, origin, -1, r.position(), r.remaining());
            }
            case Bvlc.RESULT -> {
                int code = r.u16();
                if (r.hasRemaining()) {
                    throw new DecodeException("trailing data after BVLC-Result");
                }
                yield new Bvlc(function, null, code, -1, 0);
            }
            case Bvlc.WRITE_BDT, Bvlc.READ_BDT, Bvlc.READ_BDT_ACK, Bvlc.REGISTER_FOREIGN_DEVICE, Bvlc.READ_FDT,
                 Bvlc.READ_FDT_ACK, Bvlc.DELETE_FDT_ENTRY, Bvlc.SECURE_BVLL ->
                    new Bvlc(function, null, -1, -1, 0);
            default -> throw new DecodeException("BVLC function " + function);
        };
    }

    private static InetSocketAddress readBip(ByteReader r) throws DecodeException {
        byte[] ip = r.bytes(4);
        int port = r.u16();
        if (port == 0) {
            throw new DecodeException("B/IP address with port 0");
        }
        try {
            return new InetSocketAddress(InetAddress.getByAddress(ip), port);
        } catch (UnknownHostException e) {
            throw new DecodeException("bad B/IP address");
        }
    }

    /** A whole datagram: BVLC header with the given function around {@code npdu}. */
    public static byte[] wrap(int function, byte[] npdu) {
        int length = Math.addExact(Bvlc.HEADER_LENGTH, npdu.length);
        if (length > 0xFFFF) {
            throw new IllegalArgumentException("datagram too long");
        }
        ByteWriter w = new ByteWriter(length).u8(Bvlc.TYPE_BIP).u8(function).u16(length).bytes(npdu);
        byte[] out = w.toByteArray();
        w.wipe(); // the NPDU may carry a password (DeviceCommunicationControl, ReinitializeDevice)
        return out;
    }

    /** A BVLC-Result datagram. */
    public static byte[] result(int code) {
        return new ByteWriter(6).u8(Bvlc.TYPE_BIP).u8(Bvlc.RESULT).u16(6).u16(code).toByteArray();
    }
}
