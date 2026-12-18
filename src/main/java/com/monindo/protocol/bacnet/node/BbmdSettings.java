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
 * The settings that make a node the BBMD (BACnet Broadcast Management Device) of its subnet. A BBMD distributes
 * broadcasts between its subnet, the BBMDs of its Broadcast Distribution Table, and the registered foreign devices.
 *
 * {@snippet class=JavadocSnippetsTest region=bbmd}
 *
 * <p>A node is a BBMD only if {@link BACnetNode.Builder#bbmd(BbmdSettings)} gets these settings. Even then, the BBMD
 * registers no foreign device and lets nobody change its tables, unless the settings ask for it. BACnet/IP has no
 * authentication, and a BBMD multiplies each broadcast that it accepts: put it on a protected network.
 *
 * <p>Instances are immutable and thread-safe.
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

    /**
     * Starts the settings of a BBMD.
     *
     * @return a new builder: no table entry, no foreign device
     */
    public static Builder builder() {
        return new Builder();
    }

    /**
     * The Broadcast Distribution Table. It names each BBMD of the BACnet network, this one too.
     *
     * @return an unmodifiable list of at most 128 entries
     */
    public List<BroadcastDistributionEntry> distributionTable() {
        return table;
    }

    /**
     * The largest number of foreign devices that can be registered at the same time.
     *
     * @return 1 to 128, or 0 if the BBMD registers none
     */
    public int maxForeignDevices() {
        return maxForeignDevices;
    }

    /**
     * The test of the senders that can register as foreign devices.
     *
     * @return the filter; it accepts all senders by default
     */
    public Predicate<InetSocketAddress> foreignDeviceFilter() {
        return foreignDeviceFilter;
    }

    /**
     * Whether a peer can delete an entry of the Foreign Device Table.
     *
     * @return {@code true} if {@link Builder#allowRemoteDeletion()} was called
     */
    public boolean remoteDeletion() {
        return remoteDeletion;
    }

    /**
     * The largest number of broadcasts that the BBMD distributes a second.
     *
     * @return 1 to 10000
     */
    public int maxBroadcastsPerSecond() {
        return maxBroadcastsPerSecond;
    }

    /**
     * The public address of the NAT that the BBMD is behind.
     *
     * @return the address, or empty if the BBMD is not behind a NAT
     */
    public Optional<InetSocketAddress> natAddress() {
        return Optional.ofNullable(natAddress);
    }

    /** The builder of {@link BbmdSettings}. Each method checks its argument at once. A builder is not thread-safe. */
    public static final class Builder {
        private final List<BroadcastDistributionEntry> table = new ArrayList<>();
        private int maxForeignDevices;
        private Predicate<InetSocketAddress> filter = address -> true;
        private boolean remoteDeletion;
        private InetSocketAddress natAddress;
        private int maxBroadcastsPerSecond = DEFAULT_BROADCASTS_PER_SECOND;

        private Builder() {
        }

        /**
         * Adds an entry to the Broadcast Distribution Table. Add one entry for each BBMD of the BACnet network, this
         * one too.
         *
         * @param entry the entry
         * @return this builder
         * @throws IllegalStateException if the table already has 128 entries
         */
        public Builder entry(BroadcastDistributionEntry entry) {
            Objects.requireNonNull(entry, "entry");
            if (table.size() == BipTables.MAX_ENTRIES) {
                throw new IllegalStateException("at most " + BipTables.MAX_ENTRIES + " entries");
            }
            table.add(entry);
            return this;
        }

        /**
         * Lets foreign devices register. Default: the BBMD registers none.
         *
         * @param max the largest number of foreign devices registered at the same time, 1 to 128
         * @return this builder
         * @throws IllegalArgumentException if {@code max} is out of range
         */
        public Builder acceptForeignDevices(int max) {
            if (max < 1 || max > BipTables.MAX_ENTRIES) {
                throw new IllegalArgumentException("foreign devices out of range 1..128: " + max);
            }
            this.maxForeignDevices = max;
            return this;
        }

        /**
         * Sets which senders can register as foreign devices. Default: all senders. The node calls the filter on its
         * receive thread, so the filter must not block.
         *
         * @param permitted the test of the IP address and port of a sender
         * @return this builder
         */
        public Builder foreignDeviceFilter(Predicate<InetSocketAddress> permitted) {
            this.filter = Objects.requireNonNull(permitted, "permitted");
            return this;
        }

        /**
         * Lets each peer that can reach the node delete entries of the Foreign Device Table. Default: no peer can.
         *
         * @return this builder
         */
        public Builder allowRemoteDeletion() {
            this.remoteDeletion = true;
            return this;
        }

        /**
         * Sets the largest number of broadcasts that the BBMD distributes a second. One sender gets at most a quarter
         * of it. Default {@value BbmdSettings#DEFAULT_BROADCASTS_PER_SECOND}.
         *
         * @param max 1 to 10000
         * @return this builder
         * @throws IllegalArgumentException if {@code max} is out of range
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
         *
         * @param publicAddress the public IPv4 address and UDP port of the NAT
         * @return this builder
         * @throws IllegalArgumentException if the address is not a resolved IPv4 address with a port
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

        /**
         * Makes the settings.
         *
         * @return the settings
         */
        public BbmdSettings build() {
            return new BbmdSettings(this);
        }
    }
}
