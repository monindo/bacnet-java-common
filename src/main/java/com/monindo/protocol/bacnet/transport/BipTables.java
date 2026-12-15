package com.monindo.protocol.bacnet.transport;

import com.monindo.protocol.bacnet.BroadcastDistributionEntry;
import com.monindo.protocol.bacnet.ForeignDeviceEntry;
import com.monindo.protocol.bacnet.codec.ByteReader;
import com.monindo.protocol.bacnet.codec.ByteWriter;
import com.monindo.protocol.bacnet.codec.DecodeException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.UnknownHostException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * The payloads of the BBMD messages (Annex J): B/IP addresses, the Broadcast Distribution Table and the Foreign
 * Device Table. Every table entry is 10 octets, and a table has at most {@value #MAX_ENTRIES} entries, so that it fits
 * in one datagram.
 */
public final class BipTables {

    /** The most entries in a table. */
    public static final int MAX_ENTRIES = 128;
    /** Octets of a B/IP address: IPv4 address and port. */
    public static final int ADDRESS_LENGTH = 6;
    private static final int ENTRY_LENGTH = 10;

    private BipTables() {
    }

    public static byte[] address(InetSocketAddress address) {
        ByteWriter w = new ByteWriter(ADDRESS_LENGTH);
        write(w, address);
        return w.toByteArray();
    }

    public static InetSocketAddress readAddress(ByteReader r) throws DecodeException {
        InetAddress ip = ip(r.bytes(4));
        int port = r.u16();
        if (port == 0) {
            throw new DecodeException("B/IP address with port 0");
        }
        return new InetSocketAddress(ip, port);
    }

    public static byte[] encodeDistribution(List<BroadcastDistributionEntry> table) {
        ByteWriter w = new ByteWriter(Math.max(1, table.size() * ENTRY_LENGTH));
        for (BroadcastDistributionEntry e : table) {
            write(w, e.address());
            w.bytes(e.mask().getAddress());
        }
        return w.toByteArray();
    }

    public static List<BroadcastDistributionEntry> decodeDistribution(byte[] data, int offset, int length)
            throws DecodeException {
        ByteReader r = table(data, offset, length);
        List<BroadcastDistributionEntry> out = new ArrayList<>(length / ENTRY_LENGTH);
        while (r.hasRemaining()) {
            InetSocketAddress address = readAddress(r);
            out.add(new BroadcastDistributionEntry(address, ip(r.bytes(4))));
        }
        return List.copyOf(out);
    }

    public static byte[] encodeForeignDevices(List<ForeignDeviceEntry> table) {
        ByteWriter w = new ByteWriter(Math.max(1, table.size() * ENTRY_LENGTH));
        for (ForeignDeviceEntry e : table) {
            write(w, e.address());
            w.u16((int) Math.min(0xFFFF, e.timeToLive().toSeconds()));
            w.u16((int) Math.min(0xFFFF, e.remaining().toSeconds()));
        }
        return w.toByteArray();
    }

    public static List<ForeignDeviceEntry> decodeForeignDevices(byte[] data, int offset, int length)
            throws DecodeException {
        ByteReader r = table(data, offset, length);
        List<ForeignDeviceEntry> out = new ArrayList<>(length / ENTRY_LENGTH);
        while (r.hasRemaining()) {
            out.add(new ForeignDeviceEntry(readAddress(r), Duration.ofSeconds(r.u16()), Duration.ofSeconds(r.u16())));
        }
        return List.copyOf(out);
    }

    private static ByteReader table(byte[] data, int offset, int length) throws DecodeException {
        if (length % ENTRY_LENGTH != 0 || length / ENTRY_LENGTH > MAX_ENTRIES) {
            throw new DecodeException("a BBMD table of " + length + " octets");
        }
        return new ByteReader(data, offset, length);
    }

    private static void write(ByteWriter w, InetSocketAddress address) {
        w.bytes(address.getAddress().getAddress()).u16(address.getPort());
    }

    private static InetAddress ip(byte[] octets) throws DecodeException {
        try {
            return InetAddress.getByAddress(octets);
        } catch (UnknownHostException e) {
            throw new DecodeException("bad B/IP address");
        }
    }
}
