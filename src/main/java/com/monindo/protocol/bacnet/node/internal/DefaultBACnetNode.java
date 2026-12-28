package com.monindo.protocol.bacnet.node.internal;

import com.monindo.protocol.bacnet.NetworkNumber;
import com.monindo.protocol.bacnet.link.DataLink;
import com.monindo.protocol.bacnet.BACnetAddress;
import com.monindo.protocol.bacnet.BACnetClosedException;
import com.monindo.protocol.bacnet.BACnetException;
import com.monindo.protocol.bacnet.BACnetProtocolException;
import com.monindo.protocol.bacnet.BroadcastDistributionEntry;
import com.monindo.protocol.bacnet.ForeignDeviceEntry;
import com.monindo.protocol.bacnet.BACnetTransportException;
import com.monindo.protocol.bacnet.CommunicationState;
import com.monindo.protocol.bacnet.DeviceIdentifier;
import com.monindo.protocol.bacnet.Segmentation;
import com.monindo.protocol.bacnet.apdu.Apdu;
import com.monindo.protocol.bacnet.codec.DecodeException;
import com.monindo.protocol.bacnet.codec.DecodeLimits;
import com.monindo.protocol.bacnet.diagnostics.DiagnosticEvent.Kind;
import com.monindo.protocol.bacnet.node.BACnetNode;
import com.monindo.protocol.bacnet.node.BbmdSettings;
import com.monindo.protocol.bacnet.node.ForeignDevice;
import com.monindo.protocol.bacnet.node.ForeignDeviceStatus;
import com.monindo.protocol.bacnet.node.VirtualNetwork;
import com.monindo.protocol.bacnet.support.AnomalyReports;
import com.monindo.protocol.bacnet.support.Diagnostics;
import com.monindo.protocol.bacnet.support.FrameRedaction;
import com.monindo.protocol.bacnet.transport.BipLink;
import com.monindo.protocol.bacnet.transport.BipTables;
import com.monindo.protocol.bacnet.transport.Bvlc;
import com.monindo.protocol.bacnet.transport.BvlcCodec;
import com.monindo.protocol.bacnet.transport.Link;
import com.monindo.protocol.bacnet.transport.sc.ScLink;
import com.monindo.protocol.bacnet.transport.sc.ScSettings;
import com.monindo.protocol.bacnet.tsm.TransactionManager;
import com.monindo.protocol.bacnet.tsm.TsmEvents;
import java.io.IOException;
import java.net.InetAddress;
import java.util.Objects;
import java.util.List;
import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetSocketAddress;
import java.net.UnknownHostException;
import java.util.Arrays;
import java.util.Map;
import java.util.ArrayList;
import java.util.Optional;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.LongAdder;

/**
 * The {@link BACnetNode} implementation: the link, the executors, the one {@link TransactionManager} and the receive
 * path shared by the client and the server. Not part of the exported API.
 *
 * <p>Receive path (receive thread, never blocks): peer filter → BVLC (length checked, BBMD functions NAKed) → NPDU
 * (network messages and remote destinations ignored) → APDU → the role it is for. Answers to our own requests go to
 * the transaction manager. Every datagram is overwritten once handled: it may carry a password.
 */
public final class DefaultBACnetNode implements BACnetNode {

    private static final int CALLBACK_QUEUE = 10_000;
    /** Threads of the default callback executor: a slow callback does not hold the others. */
    private static final int CALLBACK_THREADS = 4;

    private final NodeSettings settings;
    private final LinkSetup links;
    /** The application's data link, or {@code null}. */
    private final DataLink dataLink;
    private final DecodeLimits decodeLimits;
    private final ThreadFactory threadFactory;
    private final ScheduledExecutorService scheduler;
    private final ScheduledExecutorService ownedScheduler;
    private final Executor callbackExecutor;
    private final ExecutorService ownedCallbackExecutor;
    private final Diagnostics diagnostics;
    private final LongAdder suppressedEvents = new LongAdder();
    private final TransactionManager transactions;
    private final Responder responder;
    private final NodeRole unattached = new Unattached();
    /** The registration with a BBMD, or {@code null}. */
    private final ForeignRegistration foreign;
    /** The BBMD function, or {@code null}. */
    private final Bbmd bbmd;
    /** The BBMD of a BACnet/IPv6 node: its function is part of the link, its tables outlive it. */
    private final BbmdSettings bbmdSettings6;
    private final BbmdTables tables6;
    private final List<BroadcastDistributionEntry> distributionTable;
    private final BvlcRequests management;
    private final NetworkLayer network;
    /** The router of a gateway node, or {@code null}. */
    private final Router router;
    /** The virtual network of a virtual node, or {@code null}. */
    private final VirtualNetwork virtualNetwork;
    /** The MAC of a virtual node on its virtual network, or {@code null}. */
    private final byte[] virtualMac;
    private final FrameReports reports;
    private final ReceivePath receivePath;
    /** One event a minute for a peer that keeps being refused or discarded. */
    private final RepeatGate repeats = new RepeatGate();
    /** Guards the link and the roles; never taken on a receive thread. */
    private final Object lifecycle = new Object();
    private volatile LinkOpener opener;
    private volatile Link link;
    /** What the node's own application sends through: the link, and for a gateway also the router. */
    private volatile Link appLink;
    /** The IPv4 values of the open BACnet/IP port, once asked for; {@code null} before. */
    private volatile Ipv4Port ipv4;
    private volatile ServerRole server;
    private volatile NodeRole client;
    private volatile CommunicationState communication = CommunicationState.ENABLED;
    private volatile boolean closed;

    public DefaultBACnetNode(NodeSettings settings) {
        this(settings, null);
    }

    /** A node on an application's data link ({@code null}: on BACnet/IP or BACnet/SC, as the settings say). */
    public DefaultBACnetNode(NodeSettings settings, DataLink dataLink) {
        this(settings, dataLink, null, null);
    }

    /**
     * As above, and registered as a foreign device with a BBMD ({@code foreignDevice}) or a BBMD itself
     * ({@code bbmdSettings}); both {@code null} for neither.
     */
    public DefaultBACnetNode(NodeSettings settings, DataLink dataLink, ForeignDevice foreignDevice,
                             BbmdSettings bbmdSettings) {
        this(settings, dataLink, foreignDevice, bbmdSettings, 0);
    }

    /** As above, on the network {@code networkNumber} (1..65534), or 0 when it is not configured. */
    public DefaultBACnetNode(NodeSettings settings, DataLink dataLink, ForeignDevice foreignDevice,
                             BbmdSettings bbmdSettings, int networkNumber) {
        this(settings, dataLink, foreignDevice, bbmdSettings, networkNumber, null, null, null);
    }

    /**
     * As above; {@code routeTo}: the node is the router from its own network to that virtual network (a gateway);
     * {@code virtualNetwork}: the node is a virtual device on that network, with {@code mac} there (the 3-octet device
     * instance when {@code null}). At most one of the two.
     */
    public DefaultBACnetNode(NodeSettings settings, DataLink dataLink, ForeignDevice foreignDevice,
                             BbmdSettings bbmdSettings, int networkNumber, VirtualNetwork routeTo,
                             VirtualNetwork virtualNetwork, byte[] mac) {
        checkFamily(settings, foreignDevice, bbmdSettings);
        this.settings = settings;
        this.dataLink = dataLink;
        this.decodeLimits = new DecodeLimits(settings.tsmLimits().maxNestingDepth(),
                settings.tsmLimits().maxDecodedValues());
        this.threadFactory = settings.execution().threadFactory() != null ? settings.execution().threadFactory()
                : new DaemonThreads(settings.threadPrefix());
        if (settings.execution().scheduler() != null) {
            this.scheduler = settings.execution().scheduler();
            this.ownedScheduler = null;
        } else {
            ScheduledThreadPoolExecutor s = new ScheduledThreadPoolExecutor(1, threadFactory);
            s.setRemoveOnCancelPolicy(true);
            s.setExecuteExistingDelayedTasksAfterShutdownPolicy(false);
            this.scheduler = s;
            this.ownedScheduler = s;
        }
        if (settings.execution().callbackExecutor() != null) {
            this.callbackExecutor = settings.execution().callbackExecutor();
            this.ownedCallbackExecutor = null;
        } else {
            ThreadPoolExecutor e = new ThreadPoolExecutor(CALLBACK_THREADS, CALLBACK_THREADS, 0, TimeUnit.MILLISECONDS,
                    new ArrayBlockingQueue<>(CALLBACK_QUEUE), threadFactory);
            this.callbackExecutor = e;
            this.ownedCallbackExecutor = e;
        }
        this.diagnostics = new Diagnostics(settings.execution().diagnosticListener(), callbackExecutor,
                suppressedEvents::increment, () -> { },
                settings.rates().maxDiagnosticEventsPerSecond());
        this.transactions = new TransactionManager(settings.tsmLimits(), settings.timers().apduTimeout(),
                settings.timers().segmentTimeout(), settings.timers().retries(), scheduler, callbackExecutor, new DefaultEvents());
        this.responder = settings.identity() == null ? null
                : new Responder(settings, decodeLimits, () -> client != null, new ResponderOutput());
        this.foreign = foreignDevice == null ? null : new ForeignRegistration(foreignDevice, settings.timers().apduTimeout(),
                settings.timers().retries(), scheduler, new RegistrationOutput());
        this.bbmd = bbmdSettings == null || settings.ipv6() ? null
                : new Bbmd(bbmdSettings, new BbmdOutput(), System::nanoTime);
        this.bbmdSettings6 = settings.ipv6() ? bbmdSettings : null;
        this.tables6 = bbmdSettings6 == null ? null : new BbmdTables(bbmdSettings6,
                (kind, peer, detail) -> primary().drop(kind, Bbmd.peer(peer), detail), System::nanoTime);
        this.links = new LinkSetup(settings, scheduler, this.threadFactory, foreign, bbmd, bbmdSettings6, tables6,
                new LinkHost());
        this.distributionTable = bbmdSettings == null ? List.of() : bbmdSettings.distributionTable();
        this.management = new BvlcRequests(settings.timers().apduTimeout(), settings.timers().retries(), scheduler, callbackExecutor,
                this::sendBip);
        this.virtualNetwork = virtualNetwork;
        if (virtualNetwork != null && settings.identity() == null) {
            throw new IllegalStateException("a virtual device needs device(..)");
        }
        this.virtualMac = virtualNetwork == null ? null : mac != null ? mac.clone()
                : instanceMac(settings.identity().instance());
        this.network = new NetworkLayer(virtualNetwork != null ? virtualNetwork.networkNumber() : networkNumber,
                new NetworkOutput());
        if (routeTo != null && networkNumber == 0) {
            throw new IllegalStateException("routeTo(..) needs networkNumber(..)");
        }
        this.router = routeTo == null ? null : new Router(new RouterHost(), (DefaultVirtualNetwork) routeTo);
        this.reports = new FrameReports(settings.execution().anomalyReports() ? new AnomalyReports(callbackExecutor,
                AnomalyReports.systemLogger(), Map.of("decodeMaxDepth", decodeLimits.maxDepth(),
                "decodeMaxValues", decodeLimits.maxValues()), System::nanoTime) : null);
        this.receivePath = new ReceivePath(new ReceiveState(), new ReceivePath.Parts(settings, foreign, bbmd, router,
                dataLink != null, virtualNetwork != null, network, responder, management, transactions, repeats,
                reports));
        diagnostics.reporter(this::reported);
    }

    // ---- public API ---------------------------------------------------------------------------------------------

    @Override
    public void start() throws BACnetTransportException {
        synchronized (lifecycle) {
            if (closed) {
                throw new IllegalStateException("node closed");
            }
            if (link != null) {
                return;
            }
            Link t = opener != null ? opener.open(this)
                    : virtualNetwork != null ? openVirtual()
                    : dataLink != null ? openDataLink()
                    : settings.secureConnect() != null ? links.openSecureConnect()
                    : settings.ipv6() ? links.openIp6() : links.openUdp();
            link = t;
            Link app = t;
            if (router != null) {
                try {
                    router.start();
                } catch (IOException | RuntimeException e) {
                    router.stop(); // leaves the virtual network, so that a later start can join it
                    link = null;
                    t.close();
                    primary().openFailed();
                    throw new BACnetTransportException("cannot route to the virtual network: " + e.getMessage(), e);
                }
                app = new GatewayLink(t, router);
            }
            appLink = app;
            transactions.setSender(app::send);
            if (foreign != null && (t instanceof ForeignDeviceLink || t instanceof Bip6Link)) {
                foreign.start();
            }
        }
    }

    @Override
    public boolean isRunning() {
        return link != null;
    }

    @Override
    public Optional<InetSocketAddress> localAddress() {
        return Optional.ofNullable(boundAddress());
    }

    @Override
    public Optional<DeviceIdentifier> device() {
        DeviceIdentity identity = settings.identity();
        return identity == null ? Optional.empty() : Optional.of(DeviceIdentifier.of(identity.instance()));
    }

    @Override
    public Optional<ForeignDeviceStatus> foreignDeviceStatus() {
        return foreign == null ? Optional.empty() : Optional.of(foreign.status());
    }

    @Override
    public List<BroadcastDistributionEntry> broadcastDistributionTable() {
        return distributionTable;
    }

    @Override
    public List<ForeignDeviceEntry> foreignDeviceTable() {
        if (tables6 != null) {
            return tables6.foreignDevices();
        }
        return bbmd == null ? List.of() : bbmd.foreignDevices();
    }

    @Override
    public Optional<NetworkNumber> networkNumber() {
        return network.number();
    }

    @Override
    public CommunicationState communicationState() {
        return communication;
    }

    @Override
    public long suppressedDiagnosticEvents() {
        return suppressedEvents.sum();
    }

    @Override
    public void close() {
        synchronized (lifecycle) {
            if (closed) {
                return;
            }
            closed = true;
        }
        ServerRole s = server;
        if (s != null) {
            s.nodeClosing();
        }
        NodeRole c = client;
        if (c != null) {
            c.nodeClosing();
        }
        stop();
        transactions.close();
        if (ownedScheduler != null) {
            ownedScheduler.shutdownNow();
        }
        if (ownedCallbackExecutor != null) {
            ownedCallbackExecutor.shutdown();
        }
    }

    // ---- for the client and the server --------------------------------------------------------------------------

    /** Closes the link; {@link #start()} opens it again. */
    public void stop() {
        Link t;
        synchronized (lifecycle) {
            t = link;
            link = null;
            appLink = null;
            ipv4 = null;
            transactions.setSender(null);
            if (router != null) {
                router.stop();
            }
            if (foreign != null) {
                foreign.stop();
            }
            management.failAll();
        }
        if (t != null) {
            t.close();
        }
    }

    /**
     * Replaces the node's own link.
     *
     * @throws IllegalStateException when the node is closed or started, or another opener is set
     */
    public void linkOpener(LinkOpener linkOpener) {
        synchronized (lifecycle) {
            requireOpen();
            if (link != null) {
                throw new IllegalStateException("the node is already started");
            }
            if (opener != null) {
                throw new IllegalStateException("the node already has a server");
            }
            if (foreign != null) {
                throw new IllegalStateException("a foreign device needs the node's BACnet/IP link");
            }
            if (bbmd != null) {
                throw new IllegalStateException("a BBMD needs the node's BACnet/IP link");
            }
            this.opener = linkOpener;
        }
    }

    /** Gives the link back to the node: the next {@link #start()} opens the node's own. */
    public void releaseLinkOpener(LinkOpener linkOpener) {
        synchronized (lifecycle) {
            if (opener == linkOpener) {
                opener = null;
            }
        }
    }

    public void attachClient(NodeRole role) {
        synchronized (lifecycle) {
            requireOpen();
            if (client != null && client != role) {
                throw new IllegalStateException("the node already has a client");
            }
            client = role;
        }
    }

    public void attachServer(ServerRole role) {
        synchronized (lifecycle) {
            requireOpen();
            if (server != null && server != role) {
                throw new IllegalStateException("the node already has a server");
            }
            server = role;
        }
    }

    /** Detaches a role; a server takes its DeviceCommunicationControl state with it. */
    public void detach(NodeRole role) {
        synchronized (lifecycle) {
            if (client == role) {
                client = null;
            }
            if (server == role) {
                server = null;
                communication = CommunicationState.ENABLED;
            }
        }
    }

    private void requireOpen() {
        if (closed) {
            throw new IllegalStateException("node closed");
        }
    }

    public boolean hasClient() {
        return client != null;
    }

    public NodeSettings settings() {
        return settings;
    }

    public ScheduledExecutorService scheduler() {
        return scheduler;
    }

    public Executor callbackExecutor() {
        return callbackExecutor;
    }

    public ThreadFactory threadFactory() {
        return threadFactory;
    }

    /** Submits a confirmed request to the node's one transaction manager; {@code owner} gets its events. */
    public CompletableFuture<TransactionManager.Ack> submit(BACnetAddress peer, int serviceChoice, byte[] parameters,
                                                            int peerMaxApdu, Segmentation peerSegmentation,
                                                            boolean sensitive, TsmEvents owner) {
        return transactions.submit(peer, serviceChoice, parameters, peerMaxApdu, peerSegmentation, sensitive, owner);
    }

    /** Sends one confirmed request of a role with a network priority, 0 (normal) to 3 (life safety). */
    public CompletableFuture<TransactionManager.Ack> submit(BACnetAddress peer, int serviceChoice, byte[] parameters,
                                                            int peerMaxApdu, Segmentation peerSegmentation,
                                                            boolean sensitive, TsmEvents owner, int networkPriority) {
        return transactions.submit(peer, serviceChoice, parameters, peerMaxApdu, peerSegmentation, sensitive, owner,
                networkPriority);
    }

    /** Fails the requests of one role, queued or in flight. */
    public void failAll(BACnetException reason, TsmEvents owner) {
        transactions.failAll(reason, owner);
    }

    public int inFlight(TsmEvents owner) {
        return transactions.inFlight(owner);
    }

    public int queued(TsmEvents owner) {
        return transactions.queued(owner);
    }

    /** The open link that the node's own application sends through, or {@code null}. */
    public Link link() {
        return appLink;
    }

    // ---- routing and virtual networks ---------------------------------------------------------------------------

    /** The default MAC of a virtual device: its instance in 3 octets, most significant first. */
    static byte[] instanceMac(int instance) {
        return new byte[] {(byte) (instance >> 16), (byte) (instance >> 8), (byte) instance};
    }

    /** Whether the node is a virtual device on a virtual network. */
    public boolean isVirtual() {
        return virtualNetwork != null;
    }

    /** The number of the virtual network of a virtual device, or 0. */
    public int virtualNetworkNumber() {
        return virtualNetwork == null ? 0 : virtualNetwork.networkNumber();
    }

    /** The virtual network as the library implements it. */
    private DefaultVirtualNetwork vnet() {
        return (DefaultVirtualNetwork) virtualNetwork;
    }

    /** The MAC of a virtual device on its virtual network (a copy), or {@code null}. */
    public byte[] virtualMac() {
        return virtualMac == null ? null : virtualMac.clone();
    }

    /** The executor that the servers of a virtual network share for their requests, or {@code null}. */
    public java.util.concurrent.ExecutorService sharedRequestExecutor() {
        return virtualNetwork == null ? null : vnet().requestExecutor();
    }

    /** Whether the node is the router of a gateway. */
    public boolean isRouter() {
        return router != null;
    }

    /** The number of the virtual network that a gateway routes to, or 0. */
    public int routedNetwork() {
        return router == null ? 0 : router.virtualNetwork();
    }

    /** The router's MAC on its virtual network (a copy). */
    public static byte[] routerMac() {
        return DefaultVirtualNetwork.ROUTER_ADDRESS.clone();
    }

    /**
     * A network that a gateway reaches through a router on its own link.
     *
     * @param network   the network number
     * @param routerMac the MAC of the next router on the link (6 octets on BACnet/IP)
     * @param busy      whether that router said it is busy for the network
     */
    public record LearnedRoute(int network, byte[] routerMac, boolean busy) {
        public LearnedRoute {
            routerMac = routerMac.clone();
        }

        @Override
        public byte[] routerMac() {
            return routerMac.clone();
        }
    }

    /** The networks that a gateway learned behind its own link (a snapshot). */
    public List<LearnedRoute> learnedRoutes() {
        if (router == null) {
            return List.of();
        }
        RouterHost host = new RouterHost();
        List<LearnedRoute> out = new ArrayList<>();
        for (Router.Route r : router.routes()) {
            out.add(new LearnedRoute(r.network(), host.realMac(r.nextHop()), r.busy()));
        }
        return out;
    }

    /** The IPv4 address, UDP port and subnet mask of the node's own BACnet/IP port, when it has one. */
    public Optional<Ipv4Port> ipv4Port() {
        Link t = link;
        if (!onIpv4() || t == null) {
            return Optional.empty();
        }
        Ipv4Port known = ipv4;
        if (known == null) {
            known = localAddress().map(a -> Ipv4Port.of(a, settings.network().broadcastAddress())).orElse(null);
            ipv4 = known; // the interfaces are listed once per start
        }
        return Optional.ofNullable(known);
    }

    /** Whether the node's own link is BACnet/IP (IPv4). */
    public boolean onIpv4() {
        return dataLink == null && virtualNetwork == null && settings.secureConnect() == null && !settings.ipv6();
    }

    /**
     * The IP endpoint that sent a request: a local BACnet/IP or BACnet/IPv6 peer, or a routed peer whose SNET
     * is a BACnet/IPv4 network of this device (for a virtual device: its gateway's own network) and whose SADR has 6
     * octets. {@code null} for every other peer.
     */
    public InetSocketAddress requesterAddress(BACnetAddress peer) {
        if (!peer.isRemote()) {
            return peer.socketAddress();
        }
        byte[] mac = peer.mac();
        int ipv4 = ipv4Network();
        if (ipv4 == 0 || peer.network() != ipv4 || mac.length != 6) {
            return null;
        }
        try {
            return new InetSocketAddress(InetAddress.getByAddress(Arrays.copyOf(mac, 4)),
                    ((mac[4] & 0xFF) << 8) | (mac[5] & 0xFF));
        } catch (UnknownHostException e) {
            return null;
        }
    }

    /** The network of a BACnet/IPv4 port that this device reaches requesters through, or 0. */
    private int ipv4Network() {
        if (virtualNetwork == null) {
            return 0; // the node's own network is local: a routed peer never comes from it
        }
        Router r = vnet().router();
        return r != null && r.realIsIpv4() ? r.realNetwork() : 0;
    }

    private Link openVirtual() throws BACnetTransportException {
        try {
            return VirtualPort.open(vnet(), virtualMac, settings.identity().instance(), this);
        } catch (IOException e) {
            primary().openFailed();
            throw new BACnetTransportException("cannot join the virtual network: " + e.getMessage(), e);
        }
    }

    /** The router's view of this gateway node. */
    private final class RouterHost implements Router.Host {
        @Override
        public Link realLink() {
            return link;
        }

        @Override
        public int realNetwork() {
            return network.number().map(NetworkNumber::number).orElse(0);
        }

        @Override
        public byte[] realMac(BACnetAddress station) {
            if (station.isRemote()) {
                return new byte[0];
            }
            InetSocketAddress s = station.socketAddress();
            if (s != null) {
                byte[] ip = s.getAddress().getAddress();
                if (ip.length != 4) {
                    return new byte[0];
                }
                return new byte[] {ip[0], ip[1], ip[2], ip[3], (byte) (s.getPort() >> 8), (byte) s.getPort()};
            }
            byte[] mac = station.isSecureConnect() ? station.vmac() : station.linkMac();
            return mac == null ? new byte[0] : mac;
        }

        @Override
        public BACnetAddress realAddress(byte[] mac) {
            if (dataLink != null) {
                return BACnetAddress.link(mac);
            }
            if (mac.length != 6) {
                return null;
            }
            if (settings.secureConnect() != null) {
                return BACnetAddress.sc(mac);
            }
            try {
                return BACnetAddress.ip(InetAddress.getByAddress(Arrays.copyOf(mac, 4)),
                        Math.max(1, ((mac[4] & 0xFF) << 8) | (mac[5] & 0xFF)));
            } catch (UnknownHostException | IllegalArgumentException e) {
                return null;
            }
        }

        @Override
        public boolean realIsIpv4() {
            return onIpv4();
        }

        @Override
        public void deliverLocal(byte[] npdu, boolean broadcast) {
            byte[] datagram = BvlcCodec.wrap(broadcast ? Bvlc.ORIGINAL_BROADCAST_NPDU : Bvlc.ORIGINAL_UNICAST_NPDU,
                    npdu);
            receivePath.deliverRouted(datagram, BACnetAddress.link(DefaultVirtualNetwork.ROUTER_ADDRESS));
        }

        @Override
        public int deviceInstance() {
            DeviceIdentity identity = settings.identity();
            return identity == null ? -1 : identity.instance();
        }

        @Override
        public void discarded(BACnetAddress peer, String detail) {
            NodeRole role = primary();
            if (repeats.due(Kind.ROUTING_DISCARD + " " + peer + " " + detail, System.nanoTime())) {
                role.drop(Kind.ROUTING_DISCARD, peer, detail);
            } else {
                role.datagramDropped();
            }
        }

        @Override
        public void malformed(BACnetAddress peer, String detail) {
            primary().drop(Kind.MALFORMED_DATAGRAM, peer, detail);
        }

        @Override
        public void sendFailed(BACnetAddress peer, String detail) {
            primary().networkError(peer, detail);
        }

        @Override
        public ScheduledExecutorService scheduler() {
            return scheduler;
        }
    }

    /** The bound local endpoint on BACnet/IP, or {@code null}. */
    public InetSocketAddress boundAddress() {
        if (link instanceof Bip6Link six) {
            return six.localAddress();
        }
        BipLink b = bip();
        return b == null ? null : b.localAddress();
    }

    /**
     * What DeviceCommunicationControl now allows. Leaving {@code ENABLED} fails every request in flight or queued, of
     * every role: a retransmission would initiate communication.
     */
    public void communication(CommunicationState state) {
        communication = state;
        if (state != CommunicationState.ENABLED) {
            transactions.failAll(new BACnetClosedException("disabled by DeviceCommunicationControl"));
        }
    }

    // ---- BBMD management, for the client ------------------------------------------------------------------------

    /** Reads the Broadcast Distribution Table of the BBMD at {@code at}. */
    public CompletableFuture<List<BroadcastDistributionEntry>> readDistributionTable(InetSocketAddress at) {
        return manage(at, BvlcCodec.wrap(Bvlc.READ_BDT, new byte[0]), Bvlc.READ_BDT_ACK, 0x0020)
                .thenCompose(p -> decoded(() -> BipTables.decodeDistribution(p, 0, p.length)));
    }

    /** Replaces the Broadcast Distribution Table of an older BBMD. */
    public CompletableFuture<Void> writeDistributionTable(InetSocketAddress at,
                                                          List<BroadcastDistributionEntry> table) {
        if (table.size() > BipTables.MAX_ENTRIES) {
            throw new IllegalArgumentException("at most " + BipTables.MAX_ENTRIES + " entries");
        }
        return manage(at, BvlcCodec.wrap(Bvlc.WRITE_BDT, BipTables.encodeDistribution(table)), Bvlc.RESULT, 0x0010)
                .thenApply(p -> null);
    }

    /** Reads the Foreign Device Table of the BBMD at {@code at}. */
    public CompletableFuture<List<ForeignDeviceEntry>> readForeignDevices(InetSocketAddress at) {
        return manage(at, BvlcCodec.wrap(Bvlc.READ_FDT, new byte[0]), Bvlc.READ_FDT_ACK, 0x0040)
                .thenCompose(p -> decoded(() -> BipTables.decodeForeignDevices(p, 0, p.length)));
    }

    /** Deletes one entry of the Foreign Device Table of the BBMD at {@code at}. */
    public CompletableFuture<Void> deleteForeignDevice(InetSocketAddress at, InetSocketAddress entry) {
        return manage(at, BvlcCodec.wrap(Bvlc.DELETE_FDT_ENTRY, BipTables.address(entry)), Bvlc.RESULT, 0x0050)
                .thenApply(p -> null);
    }

    private CompletableFuture<byte[]> manage(InetSocketAddress at, byte[] datagram, int ackFunction, int nak) {
        Objects.requireNonNull(at, "bbmd");
        if (at.isUnresolved() || !(at.getAddress() instanceof Inet4Address)) {
            throw new IllegalArgumentException("a BBMD needs a resolved IPv4 address: " + at);
        }
        if (bip() == null) {
            return CompletableFuture.failedFuture(
                    new BACnetTransportException("BBMD management needs a running BACnet/IP node", null));
        }
        if (communication != CommunicationState.ENABLED) {
            return CompletableFuture.failedFuture(
                    new BACnetClosedException("disabled by DeviceCommunicationControl"));
        }
        return management.submit(at, datagram, ackFunction, nak);
    }

    private interface Decoding<T> {
        T run() throws DecodeException;
    }

    private static <T> CompletableFuture<T> decoded(Decoding<T> decoding) {
        try {
            return CompletableFuture.completedFuture(decoding.run());
        } catch (DecodeException | IllegalArgumentException e) {
            return CompletableFuture.failedFuture(new BACnetProtocolException("bad table from the BBMD"));
        }
    }

    /** The UDP link under the node's link, or {@code null} when the node is not running on BACnet/IP. */
    private BipLink bip() {
        return switch (link) {
            case BipLink b -> b;
            case ForeignDeviceLink f -> f.bip();
            case BbmdLink m -> m.bip();
            case null, default -> null;
        };
    }

    private void sendBip(byte[] datagram, InetSocketAddress destination) throws IOException {
        BipLink b = bip();
        if (b == null) {
            throw new IOException("not running");
        }
        b.send(datagram, BACnetAddress.ip(destination));
    }

    // ---- links --------------------------------------------------------------------------------------------------

    /** Family checks that apply to every builder: a node is on BACnet/IP or on BACnet/IPv6, never both. */
    private static void checkFamily(NodeSettings settings, ForeignDevice foreignDevice, BbmdSettings bbmd) {
        boolean ipv6 = settings.ipv6();
        if (foreignDevice != null && foreignDevice.bbmd().getAddress() instanceof Inet6Address != ipv6) {
            throw new IllegalStateException("foreignDevice(..) needs a BBMD of the family of bindAddress(..)");
        }
        if (bbmd == null) {
            return;
        }
        if (bbmd.distributionTable().stream().anyMatch(e -> e.address().getAddress() instanceof Inet6Address != ipv6)) {
            throw new IllegalStateException("the distribution table needs addresses of the family of bindAddress(..)");
        }
        if (ipv6 && bbmd.natAddress().isPresent()) {
            throw new IllegalStateException("natAddress(..) is for BACnet/IP");
        }
    }

    private Link openDataLink() throws BACnetTransportException {
        try {
            return DataLinkAdapter.open(dataLink, this);
        } catch (IOException e) {
            primary().openFailed();
            throw new BACnetTransportException("cannot start the data link: " + e.getMessage(), e);
        }
    }

    /** Whether the node is on an application's data link. */
    public boolean usesDataLink() {
        return dataLink != null;
    }

    void linkDrop(BACnetAddress peer, String detail) {
        primary().datagramReceived();
        primary().drop(Kind.MALFORMED_DATAGRAM, peer, detail);
    }

    /**
     * Opens a BACnet/SC link with {@code sc}, runs {@code prepare} on it before it connects, and waits for the first
     * hub connection.
     */
    public ScLink openSecureLink(ScSettings sc, LinkOpener.Preparation prepare) throws BACnetTransportException {
        return links.openSecureLink(sc, prepare);
    }

    /** What the links of the node call. */
    private final class LinkHost implements LinkSetup.Host {
        @Override
        public NodeRole primary() {
            return DefaultBACnetNode.this.primary();
        }

        @Override
        public boolean answers() {
            return communication != CommunicationState.DISABLED;
        }

        @Override
        public void onDatagram(byte[] data, int length, InetSocketAddress source) {
            receivePath.onDatagram(data, length, source);
        }

        @Override
        public void receive6(Bip6Link six, byte[] data, int length, InetSocketAddress source) {
            receivePath.receive6(six, data, length, source);
        }

        @Override
        public void onFrame(byte[] data, int length, BACnetAddress source) {
            DefaultBACnetNode.this.onFrame(data, length, source);
        }

        @Override
        public String reported(Kind kind, BACnetAddress peer, String detail, RuntimeException unexpected) {
            return DefaultBACnetNode.this.reported(kind, peer, detail, unexpected);
        }
    }

    // ---- receive path -------------------------------------------------------------------------------------------

    /** The role that answers for the node as a whole. */
    private NodeRole primary() {
        NodeRole s = server;
        if (s != null) {
            return s;
        }
        NodeRole c = client;
        return c != null ? c : unattached;
    }

    /**
     * The detail of a diagnostic event: with anomaly reports on, an anomaly in the frame that this thread receives is
     * reported, once per frame, and the detail names the report. The {@link Diagnostics.Reporter} of the node's and
     * the roles' diagnostics.
     */
    public String reported(Kind kind, BACnetAddress peer, String detail) {
        return reported(kind, peer, detail, null);
    }

    /** As {@link #reported(Kind, BACnetAddress, String)}, for an unchecked exception that escaped a decoder. */
    public String reported(Kind kind, BACnetAddress peer, String detail, RuntimeException unexpected) {
        return reports.reported(kind, role(), peer, detail, unexpected);
    }

    /**
     * The detail of a diagnostic event or exception about the parameters of one service, decoded where the frame may
     * be gone or be only the last segment (an answer, a request run by a worker): with anomaly reports on, the
     * parameters are reported, and the detail names the report. On a receive thread, the frame then counts as
     * reported.
     */
    public String reportedParameters(Kind kind, BACnetAddress peer, String detail, FrameRedaction.ServicePdu pdu,
                                     int service, byte[] parameters) {
        if (reports.anomalyReports() == null) {
            return detail;
        }
        String link = dataLink != null ? "application" : settings.secureConnect() != null ? "sc"
                : settings.ipv6() ? "bip6" : "bip";
        return reports.reportedParameters(kind, role(), peer, detail, pdu, service, parameters, link);
    }

    private String role() {
        return server != null && client != null ? "node" : server != null ? "server"
                : client != null ? "client" : "node";
    }

    /** Handles one UDP datagram on a receive thread. Never throws. */
    public void onDatagram(byte[] data, int length, InetSocketAddress udpSource) {
        receivePath.onDatagram(data, length, udpSource);
    }

    /**
     * Handles one BACnet/IP-framed datagram from a link that is not UDP, from {@code linkSource} (the BACnet/SC peer
     * whose NPDU the link re-framed). Never throws.
     */
    public void onFrame(byte[] data, int length, BACnetAddress linkSource) {
        receivePath.onFrame(data, length, linkSource);
    }

    /** What the receive path reads of the node. */
    private final class ReceiveState implements ReceivePath.Node {
        @Override
        public ServerRole server() {
            return server;
        }

        @Override
        public NodeRole client() {
            return client;
        }

        @Override
        public NodeRole primary() {
            return DefaultBACnetNode.this.primary();
        }

        @Override
        public boolean disabled() {
            return communication == CommunicationState.DISABLED;
        }

        @Override
        public InetSocketAddress boundAddress() {
            return DefaultBACnetNode.this.boundAddress();
        }

        @Override
        public InetSocketAddress requesterAddress(BACnetAddress peer) {
            return DefaultBACnetNode.this.requesterAddress(peer);
        }

        @Override
        public String reported(Kind kind, BACnetAddress peer, String detail, RuntimeException unexpected) {
            return DefaultBACnetNode.this.reported(kind, peer, detail, unexpected);
        }
    }

    /** The anomaly reports of this node, or {@code null} when they are off. */
    public AnomalyReports anomalyReports() {
        return reports.anomalyReports();
    }

    // ---- a node with no role ------------------------------------------------------------------------------------

    private final class Unattached implements NodeRole {
        @Override
        public void datagramReceived() {
        }

        @Override
        public void datagramDropped() {
        }

        @Override
        public void drop(Kind kind, BACnetAddress peer, String detail) {
            diagnostics.emit(kind, peer, detail);
        }

        @Override
        public void networkError(BACnetAddress peer, String detail) {
            diagnostics.emit(Kind.NETWORK_ERROR, peer, detail);
        }

        @Override
        public void openFailed() {
        }

        @Override
        public void stateChanged(String detail) {
            diagnostics.emit(Kind.STATE_CHANGED, null, detail);
        }

        @Override
        public void bvlcNak(int code, BACnetAddress to) {
            if (responder != null) {
                responder.reply(to, BvlcCodec.result(code));
            }
        }

        @Override
        public void confirmedRequest(BACnetAddress source, Apdu.ConfirmedRequest request) {
        }

        @Override
        public void unconfirmedRequest(BACnetAddress source, Apdu.UnconfirmedRequest request) {
        }

        @Override
        public TsmEvents tsmEvents() {
            return new DefaultEvents();
        }

        @Override
        public void nodeClosing() {
        }
    }

    private final class RegistrationOutput implements ForeignRegistration.Output {
        @Override
        public void send(byte[] datagram, InetSocketAddress destination) throws IOException {
            if (link instanceof ForeignDeviceLink f) {
                f.bip().send(datagram, BACnetAddress.ip(destination));
            } else if (link instanceof Bip6Link six) {
                six.send(datagram, BACnetAddress.ip(destination));
            }
        }

        @Override
        public void report(String detail) {
            primary().stateChanged(detail);
        }
    }

    private final class BbmdOutput implements Bbmd.Output {
        @Override
        public void send(byte[] datagram, InetSocketAddress destination) {
            try {
                sendBip(datagram, destination);
            } catch (IOException e) {
                primary().networkError(Bbmd.peer(destination), "send failed: " + e.getClass().getSimpleName());
            }
        }

        @Override
        public void broadcast(byte[] datagram) {
            BipLink b = bip();
            if (b == null) {
                return;
            }
            try {
                b.broadcast(datagram);
            } catch (IOException e) {
                primary().networkError(null, "broadcast failed: " + e.getClass().getSimpleName());
            }
        }

        @Override
        public InetSocketAddress own() {
            InetSocketAddress local = boundAddress();
            return local != null ? local : new InetSocketAddress(settings.bind(), settings.network().port());
        }

        @Override
        public void report(Kind kind, InetSocketAddress peer, String detail) {
            primary().drop(kind, Bbmd.peer(peer), detail);
        }
    }

    private final class NetworkOutput implements NetworkLayer.Output {
        @Override
        public void broadcast(byte[] datagram) {
            Link t = link;
            if (t == null) {
                return;
            }
            try {
                t.broadcast(datagram);
            } catch (IOException e) {
                primary().networkError(null, "broadcast failed: " + e.getClass().getSimpleName());
            }
        }

        @Override
        public void routerAnnounced(BACnetAddress router, List<Integer> networks) {
            NodeRole c = client;
            if (c != null) {
                c.routerAnnounced(router, networks);
            }
            ServerRole s = server;
            if (s != null) {
                s.routerAnnounced(router, networks);
            }
        }

        @Override
        public void numberReported(NetworkNumber reported) {
            NodeRole c = client;
            if (c != null) {
                c.networkNumberReported(reported);
            }
        }

        @Override
        public void rejected(BACnetAddress from, int reason, int rejected) {
            diagnostics.emit(Kind.NETWORK_REJECTED, from,
                    "router rejected a message for network " + rejected + ", reason " + reason);
        }
    }

    private final class ResponderOutput implements Responder.Output {
        @Override
        public void unicast(BACnetAddress to, byte[] datagram) {
            Link t = appLink;
            if (t == null) {
                return;
            }
            try {
                t.send(datagram, to);
            } catch (IOException e) {
                primary().networkError(to, "send failed: " + e.getClass().getSimpleName());
            }
        }

        @Override
        public void broadcast(byte[] datagram) {
            Link t = appLink;
            if (t == null) {
                return;
            }
            try {
                t.broadcast(datagram);
            } catch (IOException e) {
                primary().networkError(null, "broadcast failed: " + e.getClass().getSimpleName());
            }
        }

        @Override
        public void report(Kind kind, BACnetAddress peer, String detail) {
            diagnostics.emit(kind, peer, detail);
        }
    }

    /**
     * The transaction manager's own events: what belongs to no transaction (an unsolicited answer) goes to the role
     * that answers for the node.
     */
    private final class DefaultEvents implements TsmEvents {
        @Override
        public void retry(BACnetAddress peer, int attempt) {
        }

        @Override
        public void timeout(BACnetAddress peer) {
        }

        @Override
        public void unsolicitedResponse(BACnetAddress peer, String what) {
            NodeRole role = client != null ? client : primary();
            if (role != unattached) {
                role.tsmEvents().unsolicitedResponse(peer, what);
            } else {
                diagnostics.emit(Kind.UNSOLICITED_RESPONSE, peer, what);
            }
        }

        @Override
        public void serviceMismatch(BACnetAddress peer, int expected, int received) {
        }

        @Override
        public void segmentationFailure(BACnetAddress peer, String what) {
        }

        @Override
        public void breaker(BACnetAddress peer, boolean open) {
        }

        @Override
        public void overload(BACnetAddress peer, String what) {
        }

        @Override
        public void sent() {
        }

        @Override
        public void sendFailed(BACnetAddress peer, Exception e) {
        }
    }
}
