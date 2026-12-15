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
import com.monindo.protocol.bacnet.apdu.ApduCodec;
import com.monindo.protocol.bacnet.apdu.ServiceChoice;
import com.monindo.protocol.bacnet.codec.ByteReader;
import com.monindo.protocol.bacnet.codec.DecodeException;
import com.monindo.protocol.bacnet.codec.DecodeLimits;
import com.monindo.protocol.bacnet.diagnostics.DiagnosticEvent.Kind;
import com.monindo.protocol.bacnet.network.Npdu;
import com.monindo.protocol.bacnet.network.NpduCodec;
import com.monindo.protocol.bacnet.node.BACnetNode;
import com.monindo.protocol.bacnet.node.BbmdSettings;
import com.monindo.protocol.bacnet.node.ForeignDevice;
import com.monindo.protocol.bacnet.node.ForeignDeviceStatus;
import com.monindo.protocol.bacnet.support.Diagnostics;
import com.monindo.protocol.bacnet.transport.BipLink;
import com.monindo.protocol.bacnet.transport.BipTables;
import com.monindo.protocol.bacnet.transport.Bvlc;
import com.monindo.protocol.bacnet.transport.BvlcCodec;
import com.monindo.protocol.bacnet.transport.Link;
import com.monindo.protocol.bacnet.transport.UdpTransport;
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
import java.security.GeneralSecurityException;
import java.util.Arrays;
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
import java.util.concurrent.atomic.AtomicInteger;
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
    /** Guards the link and the roles; never taken on a receive thread. */
    private final Object lifecycle = new Object();
    private volatile LinkOpener opener;
    private volatile Link link;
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
        checkFamily(settings, foreignDevice, bbmdSettings);
        this.settings = settings;
        this.dataLink = dataLink;
        this.decodeLimits = new DecodeLimits(settings.tsmLimits().maxNestingDepth(),
                settings.tsmLimits().maxDecodedValues());
        this.threadFactory = settings.threadFactory() != null ? settings.threadFactory()
                : new DaemonThreads(settings.threadPrefix());
        if (settings.scheduler() != null) {
            this.scheduler = settings.scheduler();
            this.ownedScheduler = null;
        } else {
            ScheduledThreadPoolExecutor s = new ScheduledThreadPoolExecutor(1, threadFactory);
            s.setRemoveOnCancelPolicy(true);
            s.setExecuteExistingDelayedTasksAfterShutdownPolicy(false);
            this.scheduler = s;
            this.ownedScheduler = s;
        }
        if (settings.callbackExecutor() != null) {
            this.callbackExecutor = settings.callbackExecutor();
            this.ownedCallbackExecutor = null;
        } else {
            ThreadPoolExecutor e = new ThreadPoolExecutor(CALLBACK_THREADS, CALLBACK_THREADS, 0, TimeUnit.MILLISECONDS,
                    new ArrayBlockingQueue<>(CALLBACK_QUEUE), threadFactory);
            this.callbackExecutor = e;
            this.ownedCallbackExecutor = e;
        }
        this.diagnostics = new Diagnostics(settings.diagnosticListener(), callbackExecutor,
                suppressedEvents::increment, () -> { },
                settings.maxDiagnosticEventsPerSecond());
        this.transactions = new TransactionManager(settings.tsmLimits(), settings.apduTimeout(),
                settings.segmentTimeout(), settings.retries(), scheduler, callbackExecutor, new DefaultEvents());
        this.responder = settings.identity() == null ? null
                : new Responder(settings, decodeLimits, () -> client != null, new ResponderOutput());
        this.foreign = foreignDevice == null ? null : new ForeignRegistration(foreignDevice, settings.apduTimeout(),
                settings.retries(), scheduler, new RegistrationOutput());
        this.bbmd = bbmdSettings == null || settings.ipv6() ? null
                : new Bbmd(bbmdSettings, new BbmdOutput(), System::nanoTime);
        this.bbmdSettings6 = settings.ipv6() ? bbmdSettings : null;
        this.tables6 = bbmdSettings6 == null ? null : new BbmdTables(bbmdSettings6,
                (kind, peer, detail) -> primary().drop(kind, Bbmd.peer(peer), detail), System::nanoTime);
        this.distributionTable = bbmdSettings == null ? List.of() : bbmdSettings.distributionTable();
        this.management = new BvlcRequests(settings.apduTimeout(), settings.retries(), scheduler, callbackExecutor,
                this::sendBip);
        this.network = new NetworkLayer(networkNumber, new NetworkOutput());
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
                    : dataLink != null ? openDataLink()
                    : settings.secureConnect() != null ? openSecureConnect() : settings.ipv6() ? openIp6() : openUdp();
            link = t;
            transactions.setSender(t::send);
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
            transactions.setSender(null);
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

    /** The open link, or {@code null}. */
    public Link link() {
        return link;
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

    private Link openUdp() throws BACnetTransportException {
        try {
            UdpTransport udp = UdpTransport.open(settings.bind(), settings.port(), this::onDatagram,
                    new TransportEvents(), threadFactory);
            try {
                BipLink bip = new BipLink(udp, new InetSocketAddress(broadcastAddress(), settings.broadcastPort()));
                if (bbmd != null) {
                    return new BbmdLink(bip, bbmd);
                }
                return foreign == null ? bip : new ForeignDeviceLink(bip, foreign.bbmd());
            } catch (IOException | RuntimeException e) {
                udp.close();
                throw e;
            }
        } catch (IOException | RuntimeException e) {
            primary().openFailed();
            throw new BACnetTransportException("cannot bind UDP port " + settings.port(), e);
        }
    }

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

    private Link openIp6() throws BACnetTransportException {
        try {
            int port = settings.port();
            InetAddress group = settings.broadcast() != null ? settings.broadcast()
                    : InetAddress.getByName(NodeSettings.DEFAULT_MULTICAST_GROUP);
            Ip6Wire wire = new Ip6Wire(group);
            Bip6Link six = new Bip6Link(wire, new Ip6Host(),
                    settings.identity() == null ? -1 : settings.identity().instance(),
                    foreign == null ? null : foreign.bbmd(), scheduler, settings.maxRepliesPerSecond());
            if (tables6 != null) {
                six.bbmd(new Bbmd6(bbmdSettings6, tables6, wire,
                        (kind, peer, detail) -> primary().drop(kind, Bbmd.peer(peer), detail)));
            }
            wire.open(six, port);
            six.announce();
            return six;
        } catch (IOException | RuntimeException e) {
            primary().openFailed();
            throw new BACnetTransportException("cannot bind UDP port " + settings.port(), e);
        }
    }

    /** The sockets of a BACnet/IPv6 node. */
    private final class Ip6Wire implements Bip6Link.Wire {
        private final InetAddress group;
        private volatile UdpTransport udp;
        private volatile InetSocketAddress groupTarget;

        Ip6Wire(InetAddress group) {
            this.group = group;
        }

        void open(Bip6Link six, int port) throws IOException {
            // A datagram can arrive before openMulticast returns: the link's answers wait for this lock.
            synchronized (this) {
                udp = UdpTransport.openMulticast(settings.bind(), port, group, six::receive, new TransportEvents(),
                        threadFactory);
                int target = NodeSettings.broadcastPort(-1, udp.localAddress().getPort());
                groupTarget = new InetSocketAddress(group, port == 0 ? BACnetAddress.DEFAULT_PORT : target);
            }
        }

        private synchronized UdpTransport udp() {
            return udp;
        }

        @Override
        public void send(byte[] datagram, InetSocketAddress destination) {
            try {
                udp().send(datagram, destination);
            } catch (IOException | RuntimeException e) {
                primary().networkError(Bbmd.peer(destination), "send failed: " + e.getClass().getSimpleName());
            }
        }

        @Override
        public void multicast(byte[] datagram) {
            send(datagram, groupTarget);
        }

        @Override
        public InetSocketAddress own() {
            return udp().localAddress();
        }

        @Override
        public void close() {
            UdpTransport u = udp;
            if (u != null) {
                u.close();
            }
        }
    }

    private final class Ip6Host implements Bip6Link.Host {
        @Override
        public void deliver(byte[] frame, InetSocketAddress source) {
            onDatagram(frame, frame.length, source);
        }

        @Override
        public void report(Kind kind, InetSocketAddress peer, String detail) {
            primary().drop(kind, Bbmd.peer(peer), detail);
        }

        @Override
        public boolean answers() {
            return communication != CommunicationState.DISABLED;
        }
    }

    private InetAddress broadcastAddress() throws IOException {
        if (settings.broadcast() != null) {
            return settings.broadcast();
        }
        InetAddress bind = settings.bind();
        if (bind != null && !bind.isAnyLocalAddress()) {
            InetAddress b = UdpTransport.broadcastAddressOf(bind);
            if (b != null) {
                return b;
            }
        }
        return InetAddress.getByAddress(new byte[] {(byte) 255, (byte) 255, (byte) 255, (byte) 255});
    }

    /**
     * BACnet/SC: reads the credentials (fail closed), starts the hub connector and waits for the first hub connection,
     * so that what follows can send. The connector keeps reconnecting afterwards.
     */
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

    private Link openSecureConnect() throws BACnetTransportException {
        ScSettings sc;
        try {
            sc = ScSettings.from(settings.secureConnect());
        } catch (IOException | GeneralSecurityException e) {
            primary().openFailed();
            throw new BACnetTransportException("cannot use the BACnet/SC credentials: " + e.getMessage(), e);
        }
        return openSecureLink(sc, link -> { });
    }

    /**
     * Opens a BACnet/SC link with {@code sc}, runs {@code prepare} on it before it connects, and waits for the first
     * hub connection.
     */
    public ScLink openSecureLink(ScSettings sc, LinkOpener.Preparation prepare) throws BACnetTransportException {
        SecureEvents events = new SecureEvents();
        ScLink secure = new ScLink(sc, this::onFrame, events, threadFactory, scheduler);
        try {
            prepare.accept(secure);
        } catch (BACnetTransportException | RuntimeException e) {
            secure.close();
            throw e;
        }
        secure.start();
        long deadline = System.nanoTime() + sc.connectWait().toNanos() * 2 + TimeUnit.SECONDS.toNanos(2);
        int attempts = sc.failoverHub() == null ? 1 : 2; // every configured hub has been tried once
        while (secure.hubStatus() == 0) {
            if (System.nanoTime() > deadline || events.lastFailure != null && events.failures.get() >= attempts) {
                String why = events.lastFailure;
                secure.close();
                primary().openFailed();
                throw new BACnetTransportException("no BACnet/SC hub connection"
                        + (why == null ? "" : ": " + why), null);
            }
            try {
                Thread.sleep(25);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                secure.close();
                throw new BACnetTransportException("interrupted while connecting to the BACnet/SC hub", e);
            }
        }
        return secure;
    }

    /** Link events on BACnet/SC: failures and hub status changes become diagnostics. */
    private final class SecureEvents implements ScLink.Events {
        volatile String lastFailure;
        final AtomicInteger failures = new AtomicInteger();

        @Override
        public void onFailure(int errorCode, String detail) {
            lastFailure = detail;
            failures.incrementAndGet();
            primary().networkError(null, "BACnet/SC: " + detail
                    + (errorCode >= 0 ? " (error " + errorCode + ")" : ""));
        }

        @Override
        public void onHubStatus(int status) {
            primary().stateChanged("BACnet/SC hub connection: "
                    + (status == 0 ? "none" : status == 1 ? "primary" : "failover"));
        }

        @Override
        public void onDropped(String why) {
            primary().datagramDropped();
        }
    }

    private final class TransportEvents implements UdpTransport.Events {
        @Override
        public void onOwnDatagramDropped() {
            primary().datagramDropped();
        }

        @Override
        public void onOversizeDatagramDropped(InetSocketAddress source) {
            primary().drop(Kind.MALFORMED_DATAGRAM, BACnetAddress.ip(source), "oversized datagram");
        }

        @Override
        public void onReceiveError(IOException e) {
            primary().networkError(null, "receive failed: " + e.getClass().getSimpleName());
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

    /** Handles one UDP datagram on a receive thread. Never throws. */
    public void onDatagram(byte[] data, int length, InetSocketAddress udpSource) {
        ServerRole s = server;
        // What the BBMD of a foreign device relays or answers is not a request of the BBMD itself: the server's peer
        // filter applies to the originator of a Forwarded-NPDU, not to the BBMD.
        int function = length > 1 ? data[1] & 0xFF : -1;
        boolean relayed = foreign != null && foreign.isBbmd(udpSource)
                && (function == Bvlc.FORWARDED_NPDU || function == Bvlc.RESULT);
        boolean served = relayed || s == null || s.peerAllowed(udpSource);
        if (!served && client == null && bbmd == null) {
            s.datagramReceived();
            s.datagramDropped();
            Arrays.fill(data, (byte) 0);
            return;
        }
        handle(data, length, BACnetAddress.ip(udpSource), served, true);
    }

    /**
     * Handles one BACnet/IP-framed datagram from a link that is not UDP, from {@code linkSource} (the BACnet/SC peer
     * whose NPDU the link re-framed). Never throws.
     */
    public void onFrame(byte[] data, int length, BACnetAddress linkSource) {
        handle(data, length, linkSource, true, false);
    }

    private void handle(byte[] data, int length, BACnetAddress linkSource, boolean served, boolean udp) {
        NodeRole s = server;
        NodeRole c = client;
        if (s != null) {
            s.datagramReceived();
        }
        if (c != null) {
            c.datagramReceived();
        }
        try {
            receive(data, length, linkSource, served, udp);
        } catch (DecodeException e) {
            primary().drop(Kind.MALFORMED_DATAGRAM, linkSource, e.getMessage());
        } catch (RuntimeException e) {
            // Defensive: a decoder bug must not kill the receive thread. Fuzz tests keep this path unused.
            primary().drop(Kind.MALFORMED_DATAGRAM, linkSource, "unexpected " + e.getClass().getSimpleName());
        } finally {
            // The decoded APDU holds its own copies.
            Arrays.fill(data, (byte) 0);
        }
    }

    private void receive(byte[] data, int length, BACnetAddress linkSource, boolean served, boolean udp)
            throws DecodeException {
        Bvlc bvlc;
        try {
            bvlc = BvlcCodec.decode(data, length);
        } catch (BvlcCodec.LengthMismatch e) {
            primary().drop(Kind.BVLC_LENGTH_MISMATCH, linkSource, e.getMessage());
            return;
        }
        if (udp && managementAnswer(bvlc, data, length, linkSource.socketAddress())) {
            return;
        }
        if (udp && bbmd != null) {
            if (!bbmd.receive(bvlc, data, length, linkSource.socketAddress())) {
                return; // handled, or not to be processed
            }
        } else {
            int nak = bvlc.nakForNonBbmd();
            if (nak >= 0) {
                if (communication == CommunicationState.DISABLED || !served) {
                    primary().datagramDropped(); // no answer while disabled or to a peer not served
                } else {
                    primary().bvlcNak(nak, linkSource);
                }
                return;
            }
        }
        if (!bvlc.carriesNpdu()) {
            return; // nothing left to do with a BVLC message without NPDU
        }
        BACnetAddress origin = linkSource;
        if (bvlc.function() == Bvlc.FORWARDED_NPDU) {
            if (foreign != null && udp && !foreign.isBbmd(linkSource.socketAddress())) {
                primary().drop(Kind.UNTRUSTED_FORWARD, linkSource, "Forwarded-NPDU not from the BBMD");
                return;
            }
            InetSocketAddress forwarded = bvlc.originator(); // answers go to the originator
            origin = BACnetAddress.ip(forwarded);
            InetSocketAddress local = boundAddress();
            if (local != null && forwarded.getPort() == local.getPort()
                    && forwarded.getAddress().equals(local.getAddress())) {
                primary().datagramDropped(); // our own broadcast, forwarded back by a BBMD
                return;
            }
            ServerRole s = server;
            if (udp && served && s != null && !s.peerAllowed(forwarded)) {
                if (client == null) {
                    primary().datagramDropped();
                    return;
                }
                served = false;
            }
        }
        ByteReader r = new ByteReader(data, bvlc.npduOffset(), bvlc.npduLength());
        Npdu npdu = NpduCodec.decode(r);
        if (npdu.isNetworkMessage()) {
            if (communication == CommunicationState.DISABLED) {
                primary().datagramDropped();
                return;
            }
            // A data link does not say whether what it delivers was a broadcast.
            boolean broadcast = dataLink != null || bvlc.function() != Bvlc.ORIGINAL_UNICAST_NPDU;
            network.receive(npdu, data, origin, broadcast, served);
            return;
        }
        if (npdu.hasDestination() && npdu.destinationNet() != Npdu.GLOBAL_BROADCAST) {
            return; // for a remote network: not ours to route
        }
        BACnetAddress source;
        try {
            source = npdu.hasSource()
                    ? BACnetAddress.remote(origin, npdu.sourceNet(), npdu.sourceMac())
                    : origin;
        } catch (IllegalArgumentException e) {
            throw new DecodeException("bad source address");
        }
        Apdu apdu = ApduCodec.decode(r);
        if (communication == CommunicationState.DISABLED && !isDeviceControl(apdu)) {
            // only DeviceCommunicationControl and ReinitializeDevice are processed.
            primary().datagramDropped();
            return;
        }
        dispatch(source, apdu, served);
    }

    /** Whether the datagram is the answer to something this node sent to a BBMD. */
    private boolean managementAnswer(Bvlc bvlc, byte[] data, int length, InetSocketAddress source) {
        switch (bvlc.function()) {
            case Bvlc.RESULT -> {
                boolean registration = foreign != null && foreign.awaiting(source, bvlc.resultCode());
                if (registration || !management.onResult(source, bvlc.resultCode())) {
                    if (foreign != null) {
                        foreign.onResult(source, bvlc.resultCode());
                    }
                }
                return true;
            }
            case Bvlc.READ_BDT_ACK, Bvlc.READ_FDT_ACK -> {
                management.onAck(source, bvlc.function(), data, length);
                return true;
            }
            default -> {
                return false;
            }
        }
    }

    private static boolean isDeviceControl(Apdu apdu) {
        return apdu instanceof Apdu.ConfirmedRequest c && !c.segmented()
                && (c.serviceChoice() == ServiceChoice.DEVICE_COMMUNICATION_CONTROL
                || c.serviceChoice() == ServiceChoice.REINITIALIZE_DEVICE);
    }

    /** Routes one APDU; {@code served} is false when the server's peer filter refused the peer. */
    private void dispatch(BACnetAddress source, Apdu apdu, boolean served) {
        ServerRole s = server;
        NodeRole c = client;
        switch (apdu) {
            case Apdu.ConfirmedRequest r -> {
                boolean notification = r.serviceChoice() == ServiceChoice.CONFIRMED_COV_NOTIFICATION
                        || r.serviceChoice() == ServiceChoice.CONFIRMED_EVENT_NOTIFICATION;
                if (c != null && notification) {
                    c.confirmedRequest(source, r);
                } else if (s != null) {
                    if (served) {
                        s.confirmedRequest(source, r);
                    } else {
                        s.datagramDropped();
                    }
                } else if (responder != null && (c == null || Responder.executes(r))) {
                    responder.confirmed(source, r);
                } else if (c != null) {
                    c.confirmedRequest(source, r);
                }
            }
            case Apdu.UnconfirmedRequest r -> {
                boolean forClient = r.serviceChoice() == ServiceChoice.I_AM
                        || r.serviceChoice() == ServiceChoice.I_HAVE
                        || r.serviceChoice() == ServiceChoice.UNCONFIRMED_COV_NOTIFICATION
                        || r.serviceChoice() == ServiceChoice.UNCONFIRMED_EVENT_NOTIFICATION;
                boolean discovery = r.serviceChoice() == ServiceChoice.WHO_IS
                        || r.serviceChoice() == ServiceChoice.WHO_HAS;
                if (c != null && forClient) {
                    c.unconfirmedRequest(source, r);
                } else if (s != null) {
                    if (served) {
                        s.unconfirmedRequest(source, r);
                    } else {
                        s.datagramDropped();
                    }
                } else if (responder != null && discovery) {
                    responder.unconfirmed(source, r);
                } else if (c != null) {
                    c.unconfirmedRequest(source, r);
                }
            }
            case Apdu.SegmentAck a when !a.fromServer() && s != null -> {
                if (served) {
                    s.segmentAck(source, a);
                }
            }
            case Apdu.Abort a when !a.fromServer() && s != null -> {
                if (served) {
                    s.requesterAbort(source, a.invokeId());
                }
            }
            default -> {
                // An answer to a request of ours. Without a client only served peers get through (above).
                if (served || c != null) {
                    transactions.onResponse(source, apdu);
                }
            }
        }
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
            return local != null ? local : new InetSocketAddress(settings.bind(), settings.port());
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
            Link t = link;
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
