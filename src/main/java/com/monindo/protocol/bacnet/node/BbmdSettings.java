package com.monindo.protocol.bacnet.node;

import com.monindo.protocol.bacnet.BroadcastDistributionEntry;
import com.monindo.protocol.bacnet.transport.BipTables;
import java.net.Inet4Address;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Predicate;

/**
 * Makes a node the BBMD (BACnet Broadcast Management Device) of its subnet: it distributes broadcasts between its
 * subnet, the BBMDs of its Broadcast Distribution Table and the registered foreign devices.
 *
 * <p>Off until given to {@code BACnetNode.builder().bbmd(..)}. Even then it registers no foreign device and lets
 * nobody change its tables, unless this asks for it. BACnet/IP has no authentication: a BBMD multiplies every
 * broadcast it accepts, so it belongs on a protected network.
 */
public final class BbmdSettings {

    /** The default for {@link Builder#maxBroadcastsPerSecond(int)}. */
    public static final int DEFAULT_BROADCASTS_PER_SECOND = 100;

    private final List<BroadcastDistributionEntry> table;
    private final int maxForeignDevices;
    private final Predicate<InetSocketAddress> foreignDeviceFilter;
    private final boolean remoteDeletion;
    private final int maxBroadcastsPerSecond;
    private final InetSocketAddress natAddress;

    private BbmdSettings(Builder b) {
        this.natAddress = b.natAddress;
        this.table = List.copyOf(b.table);
        this.maxForeignDevices = b.maxForeignDevices;
        this.foreignDeviceFilter = b.filter;
        this.remoteDeletion = b.remoteDeletion;
        this.maxBroadcastsPerSecond = b.maxBroadcastsPerSecond;
    }

    public static Builder builder() {
        return new Builder();
    }

    /** The Broadcast Distribution Table. It names every BBMD of the BACnet network, this one included. */
    public List<BroadcastDistributionEntry> distributionTable() {
        return table;
    }

    /** How many foreign devices can be registered at once; 0 when the BBMD registers none. */
    public int maxForeignDevices() {
        return maxForeignDevices;
    }

    /** Which senders may register as foreign devices. */
    public Predicate<InetSocketAddress> foreignDeviceFilter() {
        return foreignDeviceFilter;
    }

    /** Whether a peer may delete an entry of the Foreign Device Table. */
    public boolean remoteDeletion() {
        return remoteDeletion;
    }

    /** The most broadcasts distributed per second. */
    public int maxBroadcastsPerSecond() {
        return maxBroadcastsPerSecond;
    }

    /** The public address of the NAT that the BBMD is behind; empty when it is not behind one. */
    public Optional<InetSocketAddress> natAddress() {
        return Optional.ofNullable(natAddress);
    }

    /** Builder of {@link BbmdSettings}. */
    public static final class Builder {
        private final List<BroadcastDistributionEntry> table = new ArrayList<>();
        private int maxForeignDevices;
        private Predicate<InetSocketAddress> filter = address -> true;
        private boolean remoteDeletion;
        private InetSocketAddress natAddress;
        private int maxBroadcastsPerSecond = DEFAULT_BROADCASTS_PER_SECOND;

        private Builder() {
        }

        /** Adds an entry to the Broadcast Distribution Table, at most 128. */
        public Builder entry(BroadcastDistributionEntry entry) {
            Objects.requireNonNull(entry, "entry");
            if (table.size() == BipTables.MAX_ENTRIES) {
                throw new IllegalStateException("at most " + BipTables.MAX_ENTRIES + " entries");
            }
            table.add(entry);
            return this;
        }

        /** Registers foreign devices, at most {@code max} (1..128) at once. */
        public Builder acceptForeignDevices(int max) {
            if (max < 1 || max > BipTables.MAX_ENTRIES) {
                throw new IllegalArgumentException("foreign devices out of range 1..128: " + max);
            }
            this.maxForeignDevices = max;
            return this;
        }

        /** Restricts which senders may register. Called on a receive thread: it must not block. */
        public Builder foreignDeviceFilter(Predicate<InetSocketAddress> permitted) {
            this.filter = Objects.requireNonNull(permitted, "permitted");
            return this;
        }

        /** Lets any peer that can reach the node delete entries of the Foreign Device Table. */
        public Builder allowRemoteDeletion() {
            this.remoteDeletion = true;
            return this;
        }

        /**
         * The most broadcasts distributed per second, 1..10000; default 100. One sender gets at most a quarter of it.
         */
        public Builder maxBroadcastsPerSecond(int max) {
            if (max < 1 || max > 10_000) {
                throw new IllegalArgumentException("broadcasts per second out of range 1..10000: " + max);
            }
            this.maxBroadcastsPerSecond = max;
            return this;
        }

        /**
         * Says that the BBMD is behind a NAT that forwards this public address and port to it, in both directions.
         * Its peers and foreign devices are outside. The Broadcast Distribution Table, on every BBMD, names it by this
         * address. The BBMD then distributes its own broadcasts under this address, and keeps the broadcasts of the
         * other devices of its subnet inside: nobody outside can answer them.
         */
        public Builder natAddress(InetSocketAddress publicAddress) {
            Objects.requireNonNull(publicAddress, "publicAddress");
            if (publicAddress.isUnresolved() || !(publicAddress.getAddress() instanceof Inet4Address)
                    || publicAddress.getPort() == 0) {
                throw new IllegalArgumentException("a NAT address is a resolved IPv4 address and a port: "
                        + publicAddress);
            }
            this.natAddress = publicAddress;
            return this;
        }

        public BbmdSettings build() {
            return new BbmdSettings(this);
        }
    }
}
