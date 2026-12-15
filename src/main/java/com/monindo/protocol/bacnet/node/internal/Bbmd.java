package com.monindo.protocol.bacnet.node.internal;

import com.monindo.protocol.bacnet.BACnetAddress;
import com.monindo.protocol.bacnet.BroadcastDistributionEntry;
import com.monindo.protocol.bacnet.ForeignDeviceEntry;
import com.monindo.protocol.bacnet.codec.ByteReader;
import com.monindo.protocol.bacnet.codec.DecodeException;
import com.monindo.protocol.bacnet.diagnostics.DiagnosticEvent.Kind;
import com.monindo.protocol.bacnet.node.BbmdSettings;
import com.monindo.protocol.bacnet.support.RateLimiter;
import com.monindo.protocol.bacnet.transport.BipTables;
import com.monindo.protocol.bacnet.transport.Bvlc;
import com.monindo.protocol.bacnet.transport.BvlcCodec;
import java.net.InetSocketAddress;
import java.util.Arrays;
import java.util.List;
import java.util.function.LongSupplier;

/**
 * The BBMD function (Annex J.4 and J.5): distributes broadcasts between the local subnet, the peers of the Broadcast
 * Distribution Table and the registered foreign devices. Its bounds are those of {@link BbmdTables}.
 */
final class Bbmd {

    private static final int SUCCESS = 0x0000;
    /** Table answers a second: a few octets draw up to 1300, towards a source that can be forged. */
    static final int TABLE_ANSWERS_PER_SECOND = 10;

    /** How the BBMD reaches the network. No call may block or throw. */
    interface Output {
        void send(byte[] datagram, InetSocketAddress destination);

        /** To the broadcast address of the local subnet, as it is. */
        void broadcast(byte[] datagram);

        /** The node's own B/IP endpoint. */
        InetSocketAddress own();

        void report(Kind kind, InetSocketAddress peer, String detail);
    }

    private final BbmdSettings settings;
    private final Output output;
    private final BbmdTables tables;
    private final RateLimiter tableAnswers = new RateLimiter(TABLE_ANSWERS_PER_SECOND);

    Bbmd(BbmdSettings settings, Output output, LongSupplier nanos) {
        this.settings = settings;
        this.output = output;
        this.tables = new BbmdTables(settings, output::report, nanos);
    }

    /** The address the others know this BBMD by: the public one behind a NAT, else the node's own. */
    private InetSocketAddress identity() {
        return settings.natAddress().orElseGet(output::own);
    }

    private boolean isSelf(InetSocketAddress address) {
        return address.equals(output.own()) || address.equals(identity());
    }

    /** A broadcast of this node itself, already sent on the local subnet. */
    void originated(byte[] npdu) {
        InetSocketAddress own = identity();
        byte[] datagram = forwarded(own, npdu, 0, npdu.length);
        toPeers(datagram, own);
        toForeignDevices(datagram, own);
        Arrays.fill(datagram, (byte) 0);
    }

    /**
     * Handles one datagram from the UDP endpoint {@code source}.
     *
     * @return whether the node itself goes on to process the NPDU it carries
     */
    boolean receive(Bvlc bvlc, byte[] data, int length, InetSocketAddress source) throws DecodeException {
        return switch (bvlc.function()) {
            case Bvlc.ORIGINAL_BROADCAST_NPDU -> {
                // Behind a NAT, nobody outside could answer a device of the subnet: its broadcast stays inside.
                if (settings.natAddress().isEmpty() && tables.admit(source)) {
                    byte[] datagram = forwarded(source, data, bvlc.npduOffset(), bvlc.npduLength());
                    toPeers(datagram, source);
                    toForeignDevices(datagram, source);
                    Arrays.fill(datagram, (byte) 0);
                }
                yield true;
            }
            case Bvlc.FORWARDED_NPDU -> fromPeer(bvlc, data, length, source);
            case Bvlc.DISTRIBUTE_BROADCAST_TO_NETWORK -> distribute(bvlc, data, source);
            case Bvlc.REGISTER_FOREIGN_DEVICE -> {
                register(data, length, source);
                yield false;
            }
            case Bvlc.READ_BDT -> {
                if (mayAnswerTable(source)) {
                    output.send(BvlcCodec.wrap(Bvlc.READ_BDT_ACK,
                            BipTables.encodeDistribution(settings.distributionTable())), source);
                }
                yield false;
            }
            case Bvlc.READ_FDT -> {
                if (mayAnswerTable(source)) {
                    output.send(BvlcCodec.wrap(Bvlc.READ_FDT_ACK,
                            BipTables.encodeForeignDevices(foreignDevices())), source);
                }
                yield false;
            }
            case Bvlc.WRITE_BDT -> {
                // Retired: the application sets the table.
                output.send(BvlcCodec.result(bvlc.nakForNonBbmd()), source);
                yield false;
            }
            case Bvlc.DELETE_FDT_ENTRY -> {
                delete(bvlc, data, length, source);
                yield false;
            }
            default -> true;
        };
    }

    /** The registrations that have not expired. */
    List<ForeignDeviceEntry> foreignDevices() {
        return tables.foreignDevices();
    }

    private boolean fromPeer(Bvlc bvlc, byte[] data, int length, InetSocketAddress source) {
        InetSocketAddress origin = bvlc.originator();
        if (!isPeer(source)) {
            output.report(Kind.UNTRUSTED_FORWARD, source, "Forwarded-NPDU not from a BBMD of the table");
            return false;
        }
        if (isSelf(origin)) {
            return false; // our own broadcast, sent back
        }
        if (tables.admit(origin)) {
            byte[] datagram = Arrays.copyOf(data, length);
            if (peersUnicastToUs()) {
                output.broadcast(datagram);
            }
            toForeignDevices(datagram, origin);
            Arrays.fill(datagram, (byte) 0);
        }
        return true;
    }

    private boolean distribute(Bvlc bvlc, byte[] data, InetSocketAddress source) {
        if (!tables.isRegistered(source)) {
            output.send(BvlcCodec.result(bvlc.nakForNonBbmd()), source);
            return false;
        }
        if (tables.admit(source)) {
            byte[] datagram = forwarded(source, data, bvlc.npduOffset(), bvlc.npduLength());
            output.broadcast(datagram);
            toPeers(datagram, source);
            toForeignDevices(datagram, source);
            Arrays.fill(datagram, (byte) 0);
        }
        return true;
    }

    private void register(byte[] data, int length, InetSocketAddress source) throws DecodeException {
        ByteReader r = new ByteReader(data, Bvlc.HEADER_LENGTH, length - Bvlc.HEADER_LENGTH);
        int seconds = r.u16();
        if (r.hasRemaining()) {
            throw new DecodeException("trailing data after Register-Foreign-Device");
        }
        boolean accepted = tables.register(source, seconds);
        output.send(BvlcCodec.result(accepted ? SUCCESS : Bvlc.NAK_REGISTER_FOREIGN_DEVICE), source);
    }

    private void delete(Bvlc bvlc, byte[] data, int length, InetSocketAddress source) throws DecodeException {
        ByteReader r = new ByteReader(data, Bvlc.HEADER_LENGTH, length - Bvlc.HEADER_LENGTH);
        InetSocketAddress entry = BipTables.readAddress(r);
        if (r.hasRemaining()) {
            throw new DecodeException("trailing data after Delete-Foreign-Device-Table-Entry");
        }
        boolean deleted = settings.remoteDeletion() && tables.remove(entry);
        output.send(BvlcCodec.result(deleted ? SUCCESS : bvlc.nakForNonBbmd()), source);
    }

    private boolean mayAnswerTable(InetSocketAddress source) {
        boolean may = tableAnswers.tryAcquire();
        if (!may) {
            output.report(Kind.RATE_LIMITED, source, "table read not answered");
        }
        return may;
    }

    private boolean isPeer(InetSocketAddress source) {
        return !isSelf(source) && settings.distributionTable().stream().anyMatch(e -> e.address().equals(source));
    }

    private boolean peersUnicastToUs() {
        InetSocketAddress own = identity();
        return settings.distributionTable().stream().filter(e -> e.address().equals(own))
                .map(BroadcastDistributionEntry::isUnicast).findFirst().orElse(true);
    }

    private void toPeers(byte[] datagram, InetSocketAddress origin) {
        for (BroadcastDistributionEntry e : settings.distributionTable()) {
            if (!isSelf(e.address()) && !e.address().equals(origin)) {
                output.send(datagram, e.forwardTarget());
            }
        }
    }

    private void toForeignDevices(byte[] datagram, InetSocketAddress origin) {
        for (ForeignDeviceEntry e : foreignDevices()) {
            if (!e.address().equals(origin)) {
                output.send(datagram, e.address());
            }
        }
    }

    private static byte[] forwarded(InetSocketAddress origin, byte[] data, int offset, int length) {
        byte[] payload = new byte[BipTables.ADDRESS_LENGTH + length];
        System.arraycopy(BipTables.address(origin), 0, payload, 0, BipTables.ADDRESS_LENGTH);
        System.arraycopy(data, offset, payload, BipTables.ADDRESS_LENGTH, length);
        byte[] datagram = BvlcCodec.wrap(Bvlc.FORWARDED_NPDU, payload);
        Arrays.fill(payload, (byte) 0);
        return datagram;
    }

    /** For the node's diagnostics. */
    static BACnetAddress peer(InetSocketAddress address) {
        return address == null ? null : BACnetAddress.ip(address);
    }
}
