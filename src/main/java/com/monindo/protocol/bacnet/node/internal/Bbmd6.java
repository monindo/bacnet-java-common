package com.monindo.protocol.bacnet.node.internal;

import com.monindo.protocol.bacnet.BroadcastDistributionEntry;
import com.monindo.protocol.bacnet.diagnostics.DiagnosticEvent.Kind;
import com.monindo.protocol.bacnet.node.BbmdSettings;
import com.monindo.protocol.bacnet.transport.Bvlc6;
import com.monindo.protocol.bacnet.transport.Bvlc6Codec;
import java.net.InetSocketAddress;
import java.util.Arrays;

/**
 * The BBMD function of BACnet/IPv6 (Annex U): distributes broadcasts and address resolutions between the local
 * multicast group, the peers of the Broadcast Distribution Table and the registered foreign devices. Its bounds are
 * those of {@link BbmdTables}.
 */
final class Bbmd6 {

    private final BbmdSettings settings;
    private final BbmdTables tables;
    private final Bip6Link.Wire wire;
    private final BbmdTables.Reports reports;

    Bbmd6(BbmdSettings settings, BbmdTables tables, Bip6Link.Wire wire, BbmdTables.Reports reports) {
        this.settings = settings;
        this.tables = tables;
        this.wire = wire;
        this.reports = reports;
    }

    /** A broadcast of this node itself, already sent to the local group. */
    void originated(int vmac, byte[] npdu) {
        byte[] forwarded = Bvlc6Codec.forwarded(vmac, wire.own(), npdu, 0, npdu.length);
        toPeers(forwarded);
        toForeignDevices(forwarded, null);
        Arrays.fill(forwarded, (byte) 0);
    }

    /** An Original-Broadcast-NPDU of a device of the local group. */
    void localBroadcast(Bvlc6 m, byte[] data, InetSocketAddress source) {
        if (tables.admit(source)) {
            byte[] forwarded = forwarded(m, data, source);
            toPeers(forwarded);
            toForeignDevices(forwarded, source);
            Arrays.fill(forwarded, (byte) 0);
        }
    }

    /** A Forwarded-NPDU. Returns whether the node goes on to process the NPDU it carries. */
    boolean fromPeer(Bvlc6 m, byte[] data, InetSocketAddress source) {
        if (!isPeer(source)) {
            reports.report(Kind.UNTRUSTED_FORWARD, source, "Forwarded-NPDU not from a BBMD of the table");
            return false;
        }
        InetSocketAddress origin = m.address();
        if (origin.equals(wire.own())) {
            return false; // our own broadcast, sent back
        }
        if (tables.admit(origin)) {
            byte[] forwarded = forwarded(m, data, origin);
            wire.multicast(forwarded);
            toForeignDevices(forwarded, origin);
            Arrays.fill(forwarded, (byte) 0);
        }
        return true;
    }

    /** A Distribute-Broadcast-To-Network. Returns whether the node goes on to process the NPDU it carries. */
    boolean distribute(Bvlc6 m, byte[] data, InetSocketAddress source, int vmac) {
        if (!tables.isRegistered(source)) {
            wire.send(Bvlc6Codec.value(Bvlc6.RESULT, vmac, Bvlc6.NAK_DISTRIBUTE_BROADCAST), source);
            return false;
        }
        if (tables.admit(source)) {
            byte[] forwarded = forwarded(m, data, source);
            wire.multicast(forwarded);
            toPeers(forwarded);
            toForeignDevices(forwarded, source);
            Arrays.fill(forwarded, (byte) 0);
        }
        return true;
    }

    void register(Bvlc6 m, InetSocketAddress source, int vmac) {
        boolean accepted = tables.register(source, m.value());
        wire.send(Bvlc6Codec.value(Bvlc6.RESULT, vmac, accepted ? 0 : Bvlc6.NAK_REGISTER_FOREIGN_DEVICE), source);
    }

    void delete(Bvlc6 m, InetSocketAddress source, int vmac) {
        boolean deleted = settings.remoteDeletion() && tables.remove(m.address());
        wire.send(Bvlc6Codec.value(Bvlc6.RESULT, vmac, deleted ? 0 : Bvlc6.NAK_DELETE_FDT_ENTRY), source);
    }

    /** An Address-Resolution for another device: forwarded to everyone who could own the virtual MAC. */
    void resolve(Bvlc6 m, InetSocketAddress source) {
        if (tables.admit(source)) {
            byte[] forwarded = Bvlc6Codec.forwardedResolution(m.source(), m.destination(), source);
            wire.multicast(forwarded);
            toPeers(forwarded);
            toForeignDevices(forwarded, source);
        }
    }

    /** A Forwarded-Address-Resolution for another device, from a peer: to the local group and foreign devices. */
    void resolveForPeer(Bvlc6 m, InetSocketAddress source) {
        if (!isPeer(source)) {
            reports.report(Kind.UNTRUSTED_FORWARD, source,
                    "Forwarded-Address-Resolution not from a BBMD of the table");
        } else if (tables.admit(m.address())) {
            byte[] forwarded = Bvlc6Codec.forwardedResolution(m.source(), m.destination(), m.address());
            wire.multicast(forwarded);
            toForeignDevices(forwarded, m.address());
        }
    }

    private static byte[] forwarded(Bvlc6 m, byte[] data, InetSocketAddress origin) {
        return Bvlc6Codec.forwarded(m.source(), origin, data, m.npduOffset(), m.npduLength());
    }

    private boolean isPeer(InetSocketAddress source) {
        return !source.equals(wire.own())
                && settings.distributionTable().stream().anyMatch(e -> e.address().equals(source));
    }

    private void toPeers(byte[] datagram) {
        for (BroadcastDistributionEntry e : settings.distributionTable()) {
            if (!e.address().equals(wire.own())) {
                wire.send(datagram, e.address());
            }
        }
    }

    private void toForeignDevices(byte[] datagram, InetSocketAddress origin) {
        tables.foreignDevices().forEach(e -> {
            if (!e.address().equals(origin)) {
                wire.send(datagram, e.address());
            }
        });
    }
}
