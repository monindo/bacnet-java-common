package com.monindo.protocol.bacnet.node;

import com.monindo.protocol.bacnet.NetworkNumber;
import com.monindo.protocol.bacnet.BACnetAddress;
import com.monindo.protocol.bacnet.BACnetTransportException;
import com.monindo.protocol.bacnet.BroadcastDistributionEntry;
import com.monindo.protocol.bacnet.ForeignDeviceEntry;
import com.monindo.protocol.bacnet.CommunicationState;
import com.monindo.protocol.bacnet.DeviceIdentifier;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.SecureConnect;
import com.monindo.protocol.bacnet.diagnostics.DiagnosticListener;
import com.monindo.protocol.bacnet.link.DataLink;
import com.monindo.protocol.bacnet.node.internal.DefaultBACnetNode;
import com.monindo.protocol.bacnet.node.internal.DeviceIdentity;
import com.monindo.protocol.bacnet.node.internal.NodeSettings;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.Executor;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadFactory;

/**
 * One BACnet device on the network: one UDP socket (or one BACnet/SC connection, or one data link of the
 * application), one transaction state and one Device
 * identity. Give the same node to a client and to a server ({@code BACnetClient.builder().node(node)},
 * {@code BACnetServer.builder().node(node)}) so that one application polls and serves on one port.
 *
 * <p>A node has at most one client and one server. Closing a client or a server detaches it; the node stays open until
 * {@link #close()}, which also closes what is still attached.
 *
 * <p>A node with a Device identity and no server still answers Who-Is, Who-Has and ReadProperty of its Device object.
 * A node without identity and without server announces nothing.
 *
 * <p>Executors given to the builder are owned by the application and are never shut down by the node.
 */
public sealed interface BACnetNode extends AutoCloseable permits DefaultBACnetNode {

    /** A new builder. */
    static Builder builder() {
        return new Builder();
    }

    /**
     * Binds the socket (or connects to the BACnet/SC hub) and starts receiving. Idempotent. A client that connects and
     * a server that starts call it themselves.
     *
     * @throws BACnetTransportException if the socket cannot be bound or the hub cannot be reached
     * @throws IllegalStateException    if the node is closed
     */
    void start() throws BACnetTransportException;

    /** Whether the node is receiving. */
    boolean isRunning();

    /** The bound local endpoint on BACnet/IP, empty while not running and on BACnet/SC. */
    Optional<InetSocketAddress> localAddress();

    /** The device instance, when the node has an identity. */
    Optional<DeviceIdentifier> device();

    /** What DeviceCommunicationControl, received by the server, currently allows. */
    CommunicationState communicationState();

    /**
     * The number of the local network: the configured one, else the one learned from another device. Empty when the
     * node knows neither.
     */
    Optional<NetworkNumber> networkNumber();

    /** The registration with a BBMD, empty when the node is not a foreign device. */
    Optional<ForeignDeviceStatus> foreignDeviceStatus();

    /** The Broadcast Distribution Table of a BBMD; empty when the node is not one. */
    List<BroadcastDistributionEntry> broadcastDistributionTable();

    /** The foreign devices registered with a BBMD now; empty when the node is not one. */
    List<ForeignDeviceEntry> foreignDeviceTable();

    /**
     * Diagnostic events of the node that were not delivered: dropped by the rate limit
     * ({@link NodeLimits#maxDiagnosticEventsPerSecond()}) or because the callback executor or its queue did not accept
     * them. The events of an attached client or server are counted in its own statistics.
     */
    long suppressedDiagnosticEvents();

    /** Closes the attached client and server, then the socket; terminal. Idempotent. */
    @Override
    void close();

    /**
     * Builder of a {@link BACnetNode}. The bind address has no default: choose {@link #bindAddress(InetAddress)}
     * (recommended: the address of the interface on the BACnet network), {@link #bindAllInterfaces()} or
     * {@link #secureConnect(SecureConnect)} explicitly.
     */
    final class Builder {
        private InetAddress bindAddress;
        private boolean bindAll;
        private int port = BACnetAddress.DEFAULT_PORT;
        private InetAddress broadcastAddress;
        private InetAddress multicastGroup;
        private int broadcastPort = -1;
        private SecureConnect secureConnect;
        private DataLink dataLink;
        private ForeignDevice foreignDevice;
        private BbmdSettings bbmd;
        private int networkNumber;
        private int instance = -1;
        private String name;
        private int vendorId = -1;
        private String vendorName = "";
        private String modelName = "bacnet-node";
        private String firmwareRevision = "0.1.0";
        private String applicationSoftwareVersion = "0.1.0";
        private String description;
        private String location;
        private Duration apduTimeout = Duration.ofSeconds(3);
        private int retries = 3;
        private Duration segmentTimeout;
        private NodeLimits limits = NodeLimits.defaults();
        private Executor callbackExecutor;
        private ScheduledExecutorService scheduler;
        private ThreadFactory threadFactory;
        private DiagnosticListener diagnosticListener;

        private Builder() {
        }

        /**
         * Binds the socket to one local address. An IPv4 address makes a BACnet/IP node, whose broadcast address is
         * used unless set explicitly. An IPv6 address of one interface makes a BACnet/IPv6 node, which joins its
         * {@link #multicastGroup(InetAddress)} on that interface.
         */
        public Builder bindAddress(InetAddress address) {
            this.bindAddress = Objects.requireNonNull(address, "address");
            this.bindAll = false;
            return this;
        }

        /** Binds the socket to every interface (0.0.0.0). An explicit choice: it widens the attack surface. */
        public Builder bindAllInterfaces() {
            this.bindAddress = null;
            this.bindAll = true;
            return this;
        }

        /** UDP port, default 47808. 0 binds an ephemeral port: broadcasts sent to 47808 are missed. */
        public Builder port(int port) {
            if (port < 0 || port > 0xFFFF) {
                throw new IllegalArgumentException("port out of range 0..65535: " + port);
            }
            this.port = port;
            return this;
        }

        /** Destination of local broadcasts. Default: the bound interface's directed broadcast. */
        public Builder broadcastAddress(InetAddress address) {
            this.broadcastAddress = ipv4(address);
            return this;
        }

        /**
         * The multicast group of a BACnet/IPv6 network. Every node of the network uses the same one. Default:
         * {@code ff02::bac0}, the local link.
         */
        public Builder multicastGroup(InetAddress group) {
            this.multicastGroup = group6(group);
            return this;
        }

        private static InetAddress group6(InetAddress group) {
            Objects.requireNonNull(group, "group");
            if (group.getAddress().length != 16 || !group.isMulticastAddress()) {
                throw new IllegalArgumentException("the group is an IPv6 multicast address: " + group);
            }
            return group;
        }

        /** UDP port broadcasts are sent to. Default: the local port, or 47808 when the local port is ephemeral. */
        public Builder broadcastPort(int port) {
            if (port < 1 || port > 0xFFFF) {
                throw new IllegalArgumentException("port out of range 1..65535: " + port);
            }
            this.broadcastPort = port;
            return this;
        }

        /**
         * Registers the node as a foreign device of a BBMD on another subnet. BACnet/IP only. The node reaches the
         * BACnet network through that BBMD: see {@link ForeignDevice}.
         */
        public Builder foreignDevice(ForeignDevice registration) {
            this.foreignDevice = Objects.requireNonNull(registration, "registration");
            return this;
        }

        /**
         * Makes the node the BBMD of its subnet: see {@link BbmdSettings}. BACnet/IP only, with one
         * {@link #bindAddress(InetAddress)}, and not together with {@link #foreignDevice}.
         */
        public Builder bbmd(BbmdSettings settings) {
            this.bbmd = Objects.requireNonNull(settings, "settings");
            return this;
        }

        /**
         * The number of the BACnet network the node is on, 1..65534. The node then tells it to who asks, and never
         * replaces it with a received one. Without it the node learns the number, if a device announces it.
         */
        public Builder networkNumber(int number) {
            if (number < 1 || number > 0xFFFE) {
                throw new IllegalArgumentException("network number out of range 1..65534: " + number);
            }
            this.networkNumber = number;
            return this;
        }

        /**
         * Puts the node on an application's data link instead of BACnet/IP or BACnet/SC. It replaces
         * {@link #bindAddress}, {@link #bindAllInterfaces} and {@link #secureConnect}. The node owns the link: it
         * starts it and closes it.
         */
        public Builder dataLink(DataLink link) {
            this.dataLink = Objects.requireNonNull(link, "link");
            return this;
        }

        /** Makes the node a BACnet/SC node: replaces the BACnet/IP options. */
        public Builder secureConnect(SecureConnect settings) {
            this.secureConnect = Objects.requireNonNull(settings, "settings");
            return this;
        }

        /**
         * The Device identity: instance (0..4194302) and Object_Name, unique on the BACnet internetwork. Needs
         * {@link #vendor}. A node without identity cannot carry a server.
         */
        public Builder device(int instance, String name) {
            if (instance < 0 || instance >= ObjectIdentifier.WILDCARD_INSTANCE) {
                throw new IllegalArgumentException("device instance out of range 0..4194302: " + instance);
            }
            this.name = text(name, "device name");
            if (name.isEmpty()) {
                throw new IllegalArgumentException("device name must not be empty");
            }
            this.instance = instance;
            return this;
        }

        /** Vendor_Identifier (0..65535, assigned by ASHRAE) and Vendor_Name. */
        public Builder vendor(int id, String name) {
            if (id < 0 || id > 0xFFFF) {
                throw new IllegalArgumentException("vendor identifier out of range 0..65535: " + id);
            }
            this.vendorName = text(name, "vendor name");
            this.vendorId = id;
            return this;
        }

        /** Model_Name. */
        public Builder modelName(String name) {
            this.modelName = text(name, "model name");
            return this;
        }

        /** Firmware_Revision. */
        public Builder firmwareRevision(String revision) {
            this.firmwareRevision = text(revision, "firmware revision");
            return this;
        }

        /** Application_Software_Version. */
        public Builder applicationSoftwareVersion(String version) {
            this.applicationSoftwareVersion = text(version, "application software version");
            return this;
        }

        /** Description of the Device object; the property is absent when not set. */
        public Builder description(String description) {
            this.description = text(description, "description");
            return this;
        }

        /** Location of the Device object; the property is absent when not set. */
        public Builder location(String location) {
            this.location = text(location, "location");
            return this;
        }

        /** Time to wait for an answer before retrying, 100 ms..60 s; default 3 s. */
        public Builder apduTimeout(Duration timeout) {
            this.apduTimeout = duration(timeout, "APDU timeout");
            return this;
        }

        /** Retransmissions after a timeout, 0..10; default 3. */
        public Builder retries(int retries) {
            if (retries < 0 || retries > 10) {
                throw new IllegalArgumentException("retries out of range 0..10: " + retries);
            }
            this.retries = retries;
            return this;
        }

        /** Time to wait for the next segment; default the APDU timeout. */
        public Builder segmentTimeout(Duration timeout) {
            this.segmentTimeout = duration(timeout, "segment timeout");
            return this;
        }

        /** Bounds of the transactions, the decoders and the node's own answers. */
        public Builder limits(NodeLimits limits) {
            this.limits = Objects.requireNonNull(limits, "limits");
            return this;
        }

        /** Executor for completions, notifications and diagnostic events. Default: one library-owned thread. */
        public Builder callbackExecutor(Executor executor) {
            this.callbackExecutor = Objects.requireNonNull(executor, "executor");
            return this;
        }

        /** Scheduler for timeouts and renewals. Its tasks are short and never block. Default: one library thread. */
        public Builder scheduler(ScheduledExecutorService scheduler) {
            this.scheduler = Objects.requireNonNull(scheduler, "scheduler");
            return this;
        }

        /** Factory of the receive threads and of the library-owned threads. Default: daemon threads. */
        public Builder threadFactory(ThreadFactory factory) {
            this.threadFactory = Objects.requireNonNull(factory, "factory");
            return this;
        }

        /** Receiver of the node's diagnostic events. Default: {@link System.Logger}. */
        public Builder diagnosticListener(DiagnosticListener listener) {
            this.diagnosticListener = Objects.requireNonNull(listener, "listener");
            return this;
        }

        /**
         * Builds the node (not started).
         *
         * @throws IllegalStateException if no bind address was chosen, or a device has no vendor
         */
        public BACnetNode build() {
            if (dataLink != null) {
                if (bindAddress != null || bindAll || secureConnect != null) {
                    throw new IllegalStateException(
                            "dataLink(..) replaces bindAddress(..)/bindAllInterfaces()/secureConnect(..)");
                }
            } else if (secureConnect != null) {
                if (bindAddress != null || bindAll) {
                    throw new IllegalStateException("secureConnect(..) replaces bindAddress(..)/bindAllInterfaces()");
                }
            } else if (bindAddress == null && !bindAll) {
                throw new IllegalStateException("choose bindAddress(..), bindAllInterfaces() or secureConnect(..)");
            }
            if (foreignDevice != null && (dataLink != null || secureConnect != null)) {
                throw new IllegalStateException("foreignDevice(..) needs BACnet/IP");
            }
            if (bbmd != null && (bindAddress == null || bindAddress.isAnyLocalAddress())) {
                throw new IllegalStateException("bbmd(..) needs one bindAddress(..)");
            }
            if (bbmd != null && foreignDevice != null) {
                throw new IllegalStateException("a BBMD is not a foreign device");
            }
            boolean ipv6 = bindAddress != null && bindAddress.getAddress().length == 16;
            if (ipv6 && (bindAddress.isAnyLocalAddress() || broadcastAddress != null || broadcastPort > 0)) {
                throw new IllegalStateException(
                        "BACnet/IPv6 needs one bindAddress(..), and has a multicastGroup(..), not a broadcast one");
            }
            if (!ipv6 && multicastGroup != null) {
                throw new IllegalStateException("multicastGroup(..) needs an IPv6 bindAddress(..)");
            }
            DeviceIdentity identity = null;
            if (instance >= 0) {
                if (vendorId < 0) {
                    throw new IllegalStateException("device(..) needs vendor(..)");
                }
                identity = new DeviceIdentity(instance, name, vendorId, vendorName, modelName, firmwareRevision,
                        applicationSoftwareVersion, description, location);
            }
            return new DefaultBACnetNode(new NodeSettings(NodeSettings.literal(bindAddress), port,
                    NodeSettings.literal(ipv6 ? multicastGroup : broadcastAddress),
                    NodeSettings.broadcastPort(broadcastPort, port), secureConnect, identity, apduTimeout, retries,
                    segmentTimeout != null ? segmentTimeout : apduTimeout, limits.toTsmLimits(),
                    limits.maxRepliesPerSecond(), limits.maxIAmPerSecond(), limits.maxDiagnosticEventsPerSecond(),
                    callbackExecutor, scheduler, threadFactory, diagnosticListener, "bacnet-node-"), dataLink,
                    foreignDevice, bbmd, networkNumber);
        }

        private static InetAddress ipv4(InetAddress address) {
            Objects.requireNonNull(address, "address");
            if (address.getAddress().length != 4) {
                throw new IllegalArgumentException("BACnet/IP (Annex J) needs an IPv4 address");
            }
            return address;
        }

        private static String text(String s, String what) {
            Objects.requireNonNull(s, what);
            if (s.length() > DeviceIdentity.MAX_TEXT) {
                throw new IllegalArgumentException(what + " longer than " + DeviceIdentity.MAX_TEXT + " characters");
            }
            return s;
        }

        private static Duration duration(Duration d, String what) {
            Objects.requireNonNull(d, what);
            if (d.compareTo(Duration.ofMillis(100)) < 0 || d.compareTo(Duration.ofSeconds(60)) > 0) {
                throw new IllegalArgumentException(what + " must be between 100 ms and 60 s");
            }
            return d;
        }
    }
}
