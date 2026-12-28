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
import com.monindo.protocol.bacnet.node.internal.DefaultVirtualNetwork;
import com.monindo.protocol.bacnet.node.internal.DeviceIdentity;
import com.monindo.protocol.bacnet.node.internal.NodeSettings;
import com.monindo.protocol.bacnet.support.AnomalyReports;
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
 * One BACnet device on the network: one link, one state of the transactions, and one Device identity. The link is a
 * UDP socket for BACnet/IP or BACnet/IPv6, a connection to a hub for BACnet/SC, or a data link of the application.
 *
 * <p>Give the same node to a client and to a server, so that one application reads other devices and serves its own
 * objects on one port. Each one takes the node from its builder: {@code BACnetClient.builder().node(node)} and
 * {@code BACnetServer.builder().node(node)}.
 *
 * {@snippet class=JavadocSnippetsTest region=node}
 *
 * <h2 id="lifecycle">Lifecycle</h2>
 * <ol>
 *   <li>Choose the link on the {@link Builder}: {@link Builder#bindAddress(InetAddress)},
 *       {@link Builder#bindAllInterfaces()}, {@link Builder#secureConnect(SecureConnect)},
 *       {@link Builder#dataLink(DataLink)} or {@link Builder#virtualNetwork(VirtualNetwork)}. There is no default.
 *       Then call {@link Builder#build()}. The node opens nothing yet.</li>
 *   <li>Attach a client, a server, or both. A node has at most one of each.</li>
 *   <li>Call {@link #start()}, or let the client connect or the server start: they start the node.</li>
 *   <li>Close the client or the server to detach it. The node stays open until {@link #close()}, which also closes
 *       what is still attached.</li>
 * </ol>
 *
 * <h2 id="device">The Device object</h2>
 * A node with a Device identity ({@link Builder#device(int, String)}) and no server still answers Who-Is, Who-Has and
 * ReadProperty of its Device object. A node without an identity and without a server announces nothing: it is
 * invisible on the network.
 *
 * <h2 id="threads">Threads</h2>
 * The node is thread-safe. It has one receive thread for its link, and never one thread for each request. The
 * application owns each executor that it gives to the builder: the node never shuts it down.
 */
public sealed interface BACnetNode extends AutoCloseable permits DefaultBACnetNode {

    /**
     * Starts the settings of a node.
     *
     * @return a new builder
     */
    static Builder builder() {
        return new Builder();
    }

    /**
     * Opens the link and starts to receive: binds the socket, or connects to the BACnet/SC hub. A second call does
     * nothing. A client that connects and a server that starts call it themselves.
     *
     * @throws BACnetTransportException if the socket cannot be bound or the hub cannot be reached
     * @throws IllegalStateException    if the node is closed
     */
    void start() throws BACnetTransportException;

    /**
     * Whether the node receives.
     *
     * @return {@code true} after {@link #start()}, until {@link #close()}
     */
    boolean isRunning();

    /**
     * The local IP address and UDP port of the socket.
     *
     * @return the address on BACnet/IP and BACnet/IPv6 while the node runs; empty before, and on another link
     */
    Optional<InetSocketAddress> localAddress();

    /**
     * The device of the node.
     *
     * @return the device instance, or empty if the node has no Device identity
     */
    Optional<DeviceIdentifier> device();

    /**
     * The communication state that the last DeviceCommunicationControl request set. Only a server receives this
     * request, and only if its policy accepts it.
     *
     * @return the state; {@link CommunicationState#ENABLED} if no request changed it
     */
    CommunicationState communicationState();

    /**
     * The number of the local network.
     *
     * @return the number that the application configured; else the number that the node learned from a router; empty
     *         if the node knows neither
     */
    Optional<NetworkNumber> networkNumber();

    /**
     * The state of the registration with a BBMD.
     *
     * @return the state, or empty if the node is not a {@linkplain Builder#foreignDevice foreign device}
     */
    Optional<ForeignDeviceStatus> foreignDeviceStatus();

    /**
     * The Broadcast Distribution Table of the node, if it is a BBMD.
     *
     * @return the entries; empty if the node is not a {@linkplain Builder#bbmd BBMD}
     */
    List<BroadcastDistributionEntry> broadcastDistributionTable();

    /**
     * The foreign devices that are registered now, if the node is a BBMD.
     *
     * @return the entries; empty if the node is not a {@linkplain Builder#bbmd BBMD}
     */
    List<ForeignDeviceEntry> foreignDeviceTable();

    /**
     * The number of diagnostic events of the node that were not delivered. The rate limit
     * ({@link NodeLimits#maxDiagnosticEventsPerSecond()}) drops events, and so does a callback executor that refuses
     * them. The statistics of an attached client or server count its own events.
     *
     * @return the number of events, since the node was built
     */
    long suppressedDiagnosticEvents();

    /**
     * Closes the attached client and server, then the link. A closed node cannot start again. A second call does
     * nothing.
     */
    @Override
    void close();

    /**
     * The builder of a {@link BACnetNode}. The link has no default: choose one of {@link #bindAddress(InetAddress)}
     * (best: the address of the interface on the BACnet network), {@link #bindAllInterfaces()},
     * {@link #secureConnect(SecureConnect)}, {@link #dataLink(DataLink)} and
     * {@link #virtualNetwork(VirtualNetwork)}.
     *
     * <p>A method checks its argument at once. {@link #build()} checks that the settings agree. A builder is not
     * thread-safe.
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
        private VirtualNetwork routeTo;
        private VirtualNetwork virtualNetwork;
        private byte[] virtualMac;
        private int instance = -1;
        private String name;
        private int vendorId = -1;
        private String vendorName = "";
        private String modelName = "bacnet-node";
        private String firmwareRevision = AnomalyReports.version(BACnetNode.class);
        private String applicationSoftwareVersion = AnomalyReports.version(BACnetNode.class);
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
        private boolean anomalyReports;

        private Builder() {
        }

        /**
         * Binds the socket to one local address. With an IPv4 address, the node is a BACnet/IP node and sends its
         * broadcasts to the directed broadcast address of the interface, unless {@link #broadcastAddress} sets
         * another one. With the IPv6 address of one interface, the node is a BACnet/IPv6 node and joins its
         * {@link #multicastGroup(InetAddress) multicast group} on that interface.
         *
         * @param address a local address
         * @return this builder
         */
        public Builder bindAddress(InetAddress address) {
            this.bindAddress = Objects.requireNonNull(address, "address");
            this.bindAll = false;
            return this;
        }

        /**
         * Binds the socket to all interfaces (0.0.0.0). Choose it with care: devices on each network of the computer
         * can then reach the node.
         *
         * @return this builder
         */
        public Builder bindAllInterfaces() {
            this.bindAddress = null;
            this.bindAll = true;
            return this;
        }

        /**
         * Sets the local UDP port. Default {@value BACnetAddress#DEFAULT_PORT}. With 0, the system chooses a free
         * port, and the node does not receive the broadcasts that other devices send to port 47808.
         *
         * @param port 0 to 65535
         * @return this builder
         * @throws IllegalArgumentException if {@code port} is out of range
         */
        public Builder port(int port) {
            if (port < 0 || port > 0xFFFF) {
                throw new IllegalArgumentException("port out of range 0..65535: " + port);
            }
            this.port = port;
            return this;
        }

        /**
         * Sets the address of the local broadcasts of a BACnet/IP node. Default: the directed broadcast address of
         * the interface.
         *
         * @param address an IPv4 address
         * @return this builder
         * @throws IllegalArgumentException if {@code address} is not an IPv4 address
         */
        public Builder broadcastAddress(InetAddress address) {
            this.broadcastAddress = ipv4(address);
            return this;
        }

        /**
         * Sets the multicast group of a BACnet/IPv6 network. All nodes of the network use the same group. Default:
         * {@code ff02::bac0}, the group of the local link.
         *
         * @param group an IPv6 multicast address
         * @return this builder
         * @throws IllegalArgumentException if {@code group} is not an IPv6 multicast address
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

        /**
         * Sets the UDP port of the broadcasts. Default: the local port, or 47808 if the system chose the local port.
         *
         * @param port 1 to 65535
         * @return this builder
         * @throws IllegalArgumentException if {@code port} is out of range
         */
        public Builder broadcastPort(int port) {
            if (port < 1 || port > 0xFFFF) {
                throw new IllegalArgumentException("port out of range 1..65535: " + port);
            }
            this.broadcastPort = port;
            return this;
        }

        /**
         * Registers the node as a foreign device of a BBMD on another subnet. The node then reaches the BACnet
         * network through that BBMD: see {@link ForeignDevice}. For BACnet/IP only.
         *
         * @param registration the BBMD and the time to live
         * @return this builder
         */
        public Builder foreignDevice(ForeignDevice registration) {
            this.foreignDevice = Objects.requireNonNull(registration, "registration");
            return this;
        }

        /**
         * Makes the node the BBMD of its subnet: see {@link BbmdSettings}. For BACnet/IP only, with one
         * {@link #bindAddress(InetAddress)}. A BBMD is not a foreign device.
         *
         * @param settings the settings of the BBMD
         * @return this builder
         */
        public Builder bbmd(BbmdSettings settings) {
            this.bbmd = Objects.requireNonNull(settings, "settings");
            return this;
        }

        /**
         * Sets the number of the BACnet network of the node. The node then gives it to each device that asks, and
         * never changes it for a number that it receives. Default: none; the node learns the number from a router,
         * if a router gives it.
         *
         * @param number 1 to 65534
         * @return this builder
         * @throws IllegalArgumentException if {@code number} is out of range
         */
        public Builder networkNumber(int number) {
            if (number < 1 || number > 0xFFFE) {
                throw new IllegalArgumentException("network number out of range 1..65534: " + number);
            }
            this.networkNumber = number;
            return this;
        }

        /**
         * Makes the node a BACnet router from its own network to a virtual network: the gateway of the virtual
         * devices on it. The node keeps its own Device object on its own network. It needs
         * {@link #networkNumber(int)}, and BACnet/IP, BACnet/SC or a data link: not BACnet/IPv6. See
         * {@link VirtualNetwork}.
         *
         * @param network the virtual network
         * @return this builder
         */
        public Builder routeTo(VirtualNetwork network) {
            this.routeTo = Objects.requireNonNull(network, "network");
            return this;
        }

        /**
         * Puts the node on a virtual network as a virtual device. Its MAC address is its device instance in 3 octets,
         * the most significant octet first. This link replaces the other links, and needs
         * {@link #device(int, String)}. The node uses the scheduler and the callback executor of the network, unless
         * the builder gives others.
         *
         * @param network the virtual network
         * @return this builder
         */
        public Builder virtualNetwork(VirtualNetwork network) {
            this.virtualNetwork = Objects.requireNonNull(network, "network");
            this.virtualMac = null;
            return this;
        }

        /**
         * Puts the node on a virtual network as a virtual device, with a MAC address that the application chooses.
         * See {@link #virtualNetwork(VirtualNetwork)}.
         *
         * @param network the virtual network
         * @param mac     the MAC address, 1 to 6 octets, unique on the network; the builder keeps a copy
         * @return this builder
         * @throws IllegalArgumentException if the length of {@code mac} is out of range
         */
        public Builder virtualNetwork(VirtualNetwork network, byte[] mac) {
            Objects.requireNonNull(mac, "mac");
            if (mac.length < 1 || mac.length > 6) {
                throw new IllegalArgumentException("a MAC on a virtual network has 1..6 octets");
            }
            this.virtualNetwork = Objects.requireNonNull(network, "network");
            this.virtualMac = mac.clone();
            return this;
        }

        /**
         * Puts the node on a data link of the application, in place of BACnet/IP or BACnet/SC. The node owns the
         * link: it starts it and closes it.
         *
         * @param link the data link
         * @return this builder
         */
        public Builder dataLink(DataLink link) {
            this.dataLink = Objects.requireNonNull(link, "link");
            return this;
        }

        /**
         * Makes the node a BACnet/SC node, in place of BACnet/IP.
         *
         * @param settings the hub, the credentials and the timers
         * @return this builder
         */
        public Builder secureConnect(SecureConnect settings) {
            this.secureConnect = Objects.requireNonNull(settings, "settings");
            return this;
        }

        /**
         * Gives the node a Device object. The instance and the name must be unique on the BACnet internetwork. A
         * node without a Device object cannot have a server. It needs {@link #vendor(int, String)}.
         *
         * @param instance the device instance, 0 to 4194302
         * @param name     the Object_Name of the Device object, 1 to 255 characters
         * @return this builder
         * @throws IllegalArgumentException if the instance is out of range, or the name is empty or too long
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

        /**
         * Sets the vendor of the Device object.
         *
         * @param id   the Vendor_Identifier, 0 to 65535: the number that ASHRAE gave to the vendor
         * @param name the Vendor_Name, up to 255 characters
         * @return this builder
         * @throws IllegalArgumentException if the identifier is out of range, or the name is too long
         */
        public Builder vendor(int id, String name) {
            if (id < 0 || id > 0xFFFF) {
                throw new IllegalArgumentException("vendor identifier out of range 0..65535: " + id);
            }
            this.vendorName = text(name, "vendor name");
            this.vendorId = id;
            return this;
        }

        /**
         * Sets the Model_Name of the Device object. Default {@code bacnet-node}.
         *
         * @param name the name, up to 255 characters
         * @return this builder
         * @throws IllegalArgumentException if the name is too long
         */
        public Builder modelName(String name) {
            this.modelName = text(name, "model name");
            return this;
        }

        /**
         * Sets the Firmware_Revision of the Device object. By default, the version of this library.
         *
         * @param revision the revision, up to 255 characters
         * @return this builder
         * @throws IllegalArgumentException if the revision is too long
         */
        public Builder firmwareRevision(String revision) {
            this.firmwareRevision = text(revision, "firmware revision");
            return this;
        }

        /**
         * Sets the Application_Software_Version of the Device object. By default, the version of this library.
         *
         * @param version the version, up to 255 characters
         * @return this builder
         * @throws IllegalArgumentException if the version is too long
         */
        public Builder applicationSoftwareVersion(String version) {
            this.applicationSoftwareVersion = text(version, "application software version");
            return this;
        }

        /**
         * Sets the Description of the Device object. Default: none, and the object has no such property.
         *
         * @param description the text, up to 255 characters
         * @return this builder
         * @throws IllegalArgumentException if the text is too long
         */
        public Builder description(String description) {
            this.description = text(description, "description");
            return this;
        }

        /**
         * Sets the Location of the Device object. Default: none, and the object has no such property.
         *
         * @param location the text, up to 255 characters
         * @return this builder
         * @throws IllegalArgumentException if the text is too long
         */
        public Builder location(String location) {
            this.location = text(location, "location");
            return this;
        }

        /**
         * Sets how long the node waits for the answer to a confirmed request before it sends the request again.
         * Default 3 s.
         *
         * @param timeout 100 ms to 60 s
         * @return this builder
         * @throws IllegalArgumentException if the time is out of range
         */
        public Builder apduTimeout(Duration timeout) {
            this.apduTimeout = duration(timeout, "APDU timeout");
            return this;
        }

        /**
         * Sets how many times the node sends a confirmed request again after a time-out. Default 3.
         *
         * @param retries 0 to 10
         * @return this builder
         * @throws IllegalArgumentException if {@code retries} is out of range
         */
        public Builder retries(int retries) {
            if (retries < 0 || retries > 10) {
                throw new IllegalArgumentException("retries out of range 0..10: " + retries);
            }
            this.retries = retries;
            return this;
        }

        /**
         * Sets the segment time-out. A sender of segments waits this time for a Segment-ACK before it sends a window
         * again. A receiver waits four times this time for the next segment. Default: the
         * {@linkplain #apduTimeout(Duration) APDU time-out}.
         *
         * @param timeout 100 ms to 60 s
         * @return this builder
         * @throws IllegalArgumentException if the time is out of range
         */
        public Builder segmentTimeout(Duration timeout) {
            this.segmentTimeout = duration(timeout, "segment timeout");
            return this;
        }

        /**
         * Sets the limits of the transactions, of the decoders and of the answers of the node. Default:
         * {@link NodeLimits#defaults()}.
         *
         * @param limits the limits
         * @return this builder
         */
        public Builder limits(NodeLimits limits) {
            this.limits = Objects.requireNonNull(limits, "limits");
            return this;
        }

        /**
         * Sets the executor of the callbacks: completions, notifications and diagnostic events. Default: one thread
         * that the node owns.
         *
         * @param executor the executor; the application owns it
         * @return this builder
         */
        public Builder callbackExecutor(Executor executor) {
            this.callbackExecutor = Objects.requireNonNull(executor, "executor");
            return this;
        }

        /**
         * Sets the scheduler of the time-outs and of the renewals. Its tasks are short and never block. Default: one
         * thread that the node owns.
         *
         * @param scheduler the scheduler; the application owns it
         * @return this builder
         */
        public Builder scheduler(ScheduledExecutorService scheduler) {
            this.scheduler = Objects.requireNonNull(scheduler, "scheduler");
            return this;
        }

        /**
         * Sets the factory of the receive thread and of the other threads that the node owns. Default: daemon
         * threads.
         *
         * @param factory the thread factory
         * @return this builder
         */
        public Builder threadFactory(ThreadFactory factory) {
            this.threadFactory = Objects.requireNonNull(factory, "factory");
            return this;
        }

        /**
         * Sets the receiver of the diagnostic events of the node. Default: the {@link System.Logger} named
         * {@code com.monindo.protocol.bacnet}.
         *
         * @param listener the listener
         * @return this builder
         */
        public Builder diagnosticListener(DiagnosticListener listener) {
            this.diagnosticListener = Objects.requireNonNull(listener, "listener");
            return this;
        }

        /**
         * Whether to log a report of each protocol anomaly: a frame that the node drops as malformed. Each report is
         * one line on the {@link System.Logger} {@code com.monindo.protocol.bacnet.anomaly}, at level WARNING: a
         * sentence that asks you to open an issue, then the report as JSON. The report holds the frame without its
         * passwords, keys and texts, and with other addresses in place of the real ones. The node sends nothing
         * anywhere. A report is logged once for the same anomaly of the same vendor, then at most once an hour; at
         * most ten reports are logged in a minute. Default: {@code false}.
         *
         * @param enabled {@code true} to log the reports
         * @return this builder
         */
        public Builder anomalyReports(boolean enabled) {
            this.anomalyReports = enabled;
            return this;
        }

        /**
         * Makes the node. It does not start it.
         *
         * @return the node
         * @throws IllegalStateException if no link was chosen, if two links were chosen, if a device has no vendor, or
         *                               if the settings do not agree: for example a BBMD that is also a foreign device
         */
        public BACnetNode build() {
            if (virtualNetwork != null) {
                return buildVirtual();
            }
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
            if (routeTo != null && (networkNumber == 0 || ipv6)) {
                throw new IllegalStateException("routeTo(..) needs networkNumber(..), and BACnet/IP, BACnet/SC or a "
                        + "data link");
            }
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
            NodeSettings settings = new NodeSettings(
                    new NodeSettings.Network(NodeSettings.literal(bindAddress), port,
                            NodeSettings.literal(broadcastAddress), NodeSettings.broadcastPort(broadcastPort, port),
                            NodeSettings.literal(multicastGroup)),
                    new NodeSettings.Timers(apduTimeout, retries,
                            segmentTimeout != null ? segmentTimeout : apduTimeout),
                    new NodeSettings.Execution(callbackExecutor, scheduler, threadFactory, diagnosticListener,
                            anomalyReports),
                    secureConnect, identity, limits.toTsmLimits(), rates(), "bacnet-node-");
            return new DefaultBACnetNode(settings,
                    dataLink,
                    foreignDevice, bbmd, networkNumber, routeTo, null, null);
        }

        private NodeSettings.Rates rates() {
            return new NodeSettings.Rates(limits.maxRepliesPerSecond(), limits.maxIAmPerSecond(),
                    limits.maxDiagnosticEventsPerSecond());
        }

        private BACnetNode buildVirtual() {
            if (bindAddress != null || bindAll || secureConnect != null || dataLink != null || foreignDevice != null
                    || bbmd != null || routeTo != null || networkNumber != 0) {
                throw new IllegalStateException("virtualNetwork(..) replaces the link options, foreignDevice(..), "
                        + "bbmd(..), routeTo(..) and networkNumber(..)");
            }
            if (instance < 0 || vendorId < 0) {
                throw new IllegalStateException("virtualNetwork(..) needs device(..) and vendor(..)");
            }
            DeviceIdentity identity = new DeviceIdentity(instance, name, vendorId, vendorName, modelName,
                    firmwareRevision, applicationSoftwareVersion, description, location);
            DefaultVirtualNetwork vn = (DefaultVirtualNetwork) virtualNetwork;
            NodeSettings settings = new NodeSettings(
                    new NodeSettings.Network(null, port, null, NodeSettings.broadcastPort(broadcastPort, port), null),
                    new NodeSettings.Timers(apduTimeout, retries,
                            segmentTimeout != null ? segmentTimeout : apduTimeout),
                    new NodeSettings.Execution(
                            callbackExecutor != null ? callbackExecutor : vn.sharedCallbackExecutor(),
                            scheduler != null ? scheduler : vn.sharedScheduler(), threadFactory, diagnosticListener,
                            anomalyReports),
                    null, identity, limits.toTsmLimits(), rates(), "bacnet-vnode-");
            return new DefaultBACnetNode(settings, null, null, null, 0, null, virtualNetwork, virtualMac);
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
