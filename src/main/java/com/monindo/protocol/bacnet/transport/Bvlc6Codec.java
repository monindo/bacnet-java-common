package com.monindo.protocol.bacnet.transport;

import com.monindo.protocol.bacnet.codec.ByteReader;
import com.monindo.protocol.bacnet.codec.ByteWriter;
import com.monindo.protocol.bacnet.codec.DecodeException;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.UnknownHostException;

/** BVLL for BACnet/IPv6 (Annex U) encoding and decoding. */
public final class Bvlc6Codec {

    private static final int HEADER = 4;

    private Bvlc6Codec() {
    }

    /** Decodes a whole datagram {@code data[0, length)}. */
    public static Bvlc6 decode(byte[] data, int length) throws DecodeException {
        ByteReader r = new ByteReader(data, 0, length);
        int type = r.u8();
        if (type != Bvlc6.TYPE) {
            throw new DecodeException("BVLC type " + type);
        }
        int function = r.u8();
        int declared = r.u16();
        if (declared != length) {
            throw new DecodeException("BVLC length " + declared + " for a datagram of " + length + " octets");
        }
        int source = vmac(r);
        return switch (function) {
            case Bvlc6.RESULT, Bvlc6.REGISTER_FOREIGN_DEVICE -> {
                int value = r.u16();
                yield closed(r, new Bvlc6(function, source, -1, null, value, -1, 0));
            }
            case Bvlc6.ORIGINAL_UNICAST_NPDU -> {
                int destination = vmac(r);
                yield new Bvlc6(function, source, destination, null, -1, r.position(), r.remaining());
            }
            case Bvlc6.ORIGINAL_BROADCAST_NPDU, Bvlc6.DISTRIBUTE_BROADCAST_TO_NETWORK ->
                    new Bvlc6(function, source, -1, null, -1, r.position(), r.remaining());
            case Bvlc6.ADDRESS_RESOLUTION, Bvlc6.ADDRESS_RESOLUTION_ACK, Bvlc6.VIRTUAL_ADDRESS_RESOLUTION_ACK -> {
                int destination = vmac(r);
                yield closed(r, new Bvlc6(function, source, destination, null, -1, -1, 0));
            }
            case Bvlc6.FORWARDED_ADDRESS_RESOLUTION -> {
                int destination = vmac(r);
                InetSocketAddress original = address(r);
                yield closed(r, new Bvlc6(function, source, destination, original, -1, -1, 0));
            }
            case Bvlc6.VIRTUAL_ADDRESS_RESOLUTION ->
                    closed(r, new Bvlc6(function, source, -1, null, -1, -1, 0));
            case Bvlc6.FORWARDED_NPDU -> {
                InetSocketAddress original = address(r);
                yield new Bvlc6(function, source, -1, original, -1, r.position(), r.remaining());
            }
            case Bvlc6.DELETE_FDT_ENTRY -> {
                InetSocketAddress entry = address(r);
                yield closed(r, new Bvlc6(function, source, -1, entry, -1, -1, 0));
            }
            case Bvlc6.SECURE_BVLL -> new Bvlc6(function, source, -1, null, -1, -1, 0);
            default -> throw new DecodeException("BVLC function " + function);
        };
    }

    private static Bvlc6 closed(ByteReader r, Bvlc6 message) throws DecodeException {
        if (r.hasRemaining()) {
            throw new DecodeException("trailing data after BVLC function " + message.function());
        }
        return message;
    }

    private static int vmac(ByteReader r) throws DecodeException {
        return r.u8() << 16 | r.u16();
    }

    private static InetSocketAddress address(ByteReader r) throws DecodeException {
        byte[] ip = r.bytes(16);
        int port = r.u16();
        if (port == 0) {
            throw new DecodeException("B/IPv6 address with port 0");
        }
        try {
            if (!(InetAddress.getByAddress(ip) instanceof Inet6Address a)) {
                throw new DecodeException("B/IPv6 address holding an IPv4 address");
            }
            return new InetSocketAddress(a, port);
        } catch (UnknownHostException e) {
            throw new DecodeException("bad B/IPv6 address");
        }
    }

    /** BVLC-Result, or Register-Foreign-Device: a source and a 2-octet value. */
    public static byte[] value(int function, int source, int value) {
        return header(function, source, 2).u16(value).toByteArray();
    }

    /** A message naming only its source. */
    public static byte[] source(int function, int source) {
        return header(function, source, 0).toByteArray();
    }

    /** A message naming its source and a destination or target virtual MAC. */
    public static byte[] pair(int function, int source, int destination) {
        ByteWriter w = header(function, source, 3);
        vmac(w, destination);
        return w.toByteArray();
    }

    /** Forwarded-Address-Resolution. */
    public static byte[] forwardedResolution(int source, int target, InetSocketAddress original) {
        ByteWriter w = header(Bvlc6.FORWARDED_ADDRESS_RESOLUTION, source, 3 + 18);
        vmac(w, target);
        return address(w, original).toByteArray();
    }

    /** Delete-Foreign-Device-Table-Entry. */
    public static byte[] delete(int source, InetSocketAddress entry) {
        return address(header(Bvlc6.DELETE_FDT_ENTRY, source, 18), entry).toByteArray();
    }

    /** Original-Unicast-NPDU around {@code data[offset, offset + length)}. */
    public static byte[] unicast(int source, int destination, byte[] data, int offset, int length) {
        ByteWriter w = header(Bvlc6.ORIGINAL_UNICAST_NPDU, source, 3 + length);
        vmac(w, destination);
        return finish(w, data, offset, length);
    }

    /** Original-Broadcast-NPDU or Distribute-Broadcast-To-Network. */
    public static byte[] broadcast(int function, int source, byte[] data, int offset, int length) {
        return finish(header(function, source, length), data, offset, length);
    }

    /** Forwarded-NPDU of the device {@code source} at {@code original}. */
    public static byte[] forwarded(int source, InetSocketAddress original, byte[] data, int offset, int length) {
        ByteWriter w = header(Bvlc6.FORWARDED_NPDU, source, 18 + length);
        return finish(address(w, original), data, offset, length);
    }

    private static byte[] finish(ByteWriter w, byte[] data, int offset, int length) {
        byte[] npdu = java.util.Arrays.copyOfRange(data, offset, offset + length);
        byte[] out = w.bytes(npdu).toByteArray();
        java.util.Arrays.fill(npdu, (byte) 0);
        w.wipe(); // the NPDU may carry a password
        return out;
    }

    /** A writer holding the header and the source, for a message with {@code rest} more octets. */
    private static ByteWriter header(int function, int source, int rest) {
        int length = HEADER + 3 + rest;
        if (length > Bvlc6.MAX_DATAGRAM) {
            throw new IllegalArgumentException("datagram too long");
        }
        ByteWriter w = new ByteWriter(length).u8(Bvlc6.TYPE).u8(function).u16(length);
        vmac(w, source);
        return w;
    }

    private static void vmac(ByteWriter w, int vmac) {
        w.u8(vmac >>> 16 & 0xFF).u16(vmac & 0xFFFF);
    }

    private static ByteWriter address(ByteWriter w, InetSocketAddress address) {
        byte[] ip = address.getAddress().getAddress();
        if (ip.length != 16) {
            throw new IllegalArgumentException("not an IPv6 address: " + address);
        }
        return w.bytes(ip).u16(address.getPort());
    }
}
