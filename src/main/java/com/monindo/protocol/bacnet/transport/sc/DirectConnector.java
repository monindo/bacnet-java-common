package com.monindo.protocol.bacnet.transport.sc;

import com.monindo.protocol.bacnet.ErrorClass;
import com.monindo.protocol.bacnet.ErrorCode;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.time.Duration;
import java.time.InstantSource;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadFactory;
import java.util.function.LongSupplier;
import javax.net.ssl.SSLSocket;

/**
 * The node switch of a BACnet/SC node (Annex AB.4): keeps at most one direct
 * connection per peer, whichever side opened it.
 *
 * <p><b>Initiating.</b> After a unicast to a peer has gone through the hub, and when the node is set to initiate, the
 * node asks the hub to relay an Address-Resolution to the peer. The answer (the peer's {@code wss://} URIs) goes into a
 * bounded {@link AddressCache}; the URIs configured for the peer come first. A dial runs on its own thread, which then
 * reads the connection. Nothing waits for it: until a direct connection is up, and after it fails or closes, unicast goes
 * through the hub.
 *
 * <p><b>Accepting.</b> A node with accept settings is handed each accepted connection by its listener and runs the
 * accepting peer's cases A, B and C against the same registry.
 *
 * <p>Every collection is bounded: sessions by the two limits in {@link ScSettings.Direct}, the address cache, the
 * outstanding resolutions and the back-off table by constants.
 */
public final class DirectConnector implements AutoCloseable {

    /** Receives what arrives on direct connections. Called on the reader threads of the connections. */
    interface Listener {
        /** A message of the node level from the peer with this VMAC; {@code reply} answers on the same connection. */
        void onDirectMessage(byte[] peerVmac, ScMessage message, Reply reply);

        /** A connection attempt or an established direct connection failed. */
        void onFailure(int errorCode, String detail);
    }

    /** Sends back on the connection a message came from. */
    @FunctionalInterface
    interface Reply {
        void send(ScMessage message) throws IOException;
    }

    /** Address-resolution cache entries, outstanding resolutions, and peers with a back-off. */
    static final int CACHE_ENTRIES = 64;
    static final int PENDING_MAX = 64;
    static final int BACKOFF_MAX = 128;
    /** URIs taken from one Address-Resolution-ACK, and the length of one. */
    static final int MAX_DISCOVERED_URIS = 8;
    static final int MAX_URI_LENGTH = 512;
    /** Ended connections and failed dials kept for the status list. */
    static final int HISTORY_MAX = 32;
    static final Duration POSITIVE_TTL = Duration.ofMinutes(5);
    static final Duration NEGATIVE_TTL = Duration.ofMinutes(10);

    private static final HexFormat HEX = HexFormat.of();

    private record Pending(int messageId, long deadlineNanos) {
    }

    /** What the status list knows about a live connection beyond the session. */
    private record Live(String uri, ScHostPort peer, long connectedAtMillis) {
    }

    /** Reconnect back-off of one peer (AB.6.2.2: the reconnect timer applies per accepting peer). */
    private static final class Backoff {
        long nextAttemptNanos;
        long backoffNanos;

        Backoff(long minNanos) {
            this.backoffNanos = minNanos;
        }
    }

    private final ScSettings settings;
    private final ScSettings.Direct cfg;
    private final HubConnector hub;
    private final Listener listener;
    private final ThreadFactory threadFactory;
    private final ScheduledExecutorService scheduler;
    private final LongSupplier clock;
    private final AddressCache cache = new AddressCache(CACHE_ENTRIES, POSITIVE_TTL, NEGATIVE_TTL);
    private final Object lock = new Object();
    private final Map<String, ScSession> byVmac = new HashMap<>();
    private final Map<String, ScSession> byUuid = new HashMap<>();
    private final Map<String, Pending> pending = lru(PENDING_MAX);
    private final Map<String, Backoff> backoff = lru(BACKOFF_MAX);
    private final Set<String> dialing = new HashSet<>();
    private final Map<String, SSLSocket> attempts = new HashMap<>();
    private final InstantSource wall;
    private final ScFailedRequests failedRequests = new ScFailedRequests();
    /** Live connections (guarded by {@link #lock}); bounded by the session limits. */
    private final Map<ScSession, Live> live = new IdentityHashMap<>();
    /** Ended connections (key: peer VMAC) and failed dials (key: URI), newest kept; guarded by {@link #lock}. */
    private final Map<String, ScPeerStatus> history = lru(HISTORY_MAX);
    private volatile boolean closed;
    private volatile boolean stopped;

    DirectConnector(ScSettings settings, HubConnector hub, Listener listener, ThreadFactory threadFactory,
                    ScheduledExecutorService scheduler, LongSupplier clock) {
        this(settings, hub, listener, threadFactory, scheduler, clock, InstantSource.system());
    }

    DirectConnector(ScSettings settings, HubConnector hub, Listener listener, ThreadFactory threadFactory,
                    ScheduledExecutorService scheduler, LongSupplier clock, InstantSource wall) {
        this.wall = wall;
        this.settings = settings;
        this.cfg = settings.direct();
        this.hub = hub;
        this.listener = listener;
        this.threadFactory = threadFactory;
        this.scheduler = scheduler;
        this.clock = clock;
    }

    private static <V> Map<String, V> lru(int max) {
        return new BoundedLru<>(max);
    }

    private static String hex(byte[] b) {
        return HEX.formatHex(b);
    }

    /** {@code true} when the node opens direct connections. */
    public boolean initiating() {
        return cfg.initiate() && cfg.maxInitiated() > 0;
    }

    /** {@code true} when the node accepts direct connections (it is set up with accept URIs). */
    public boolean accepting() {
        return cfg.accepts() && !stopped;
    }

    /** The listener is gone: from now on the node advertises and accepts no direct connections. */
    public void stopAccepting() {
        stopped = true;
    }

    /** The URIs this node returns in an Address-Resolution-ACK; empty when it knows none or does not accept. */
    List<URI> acceptUris() {
        return cfg.acceptUris() == null ? List.of() : cfg.acceptUris();
    }

    /**
     * The status of the direct connections: the live ones, then the most recent ended connections and failed dials
     * (at most {@value #HISTORY_MAX}). A snapshot, never {@code null}.
     */
    public List<ScPeerStatus> connectionStatus() {
        List<ScPeerStatus> out = new ArrayList<>();
        synchronized (lock) {
            for (Map.Entry<ScSession, Live> e : live.entrySet()) {
                Live l = e.getValue();
                String key = hex(e.getKey().peerVmac());
                ScPeerStatus old = history.get(key);
                long disconnected = old == null ? ScConnectionStatus.NEVER : old.status().disconnectedAtMillis();
                out.add(new ScPeerStatus(new ScConnectionStatus(ScConnectionStatus.CONNECTED, l.connectedAtMillis(),
                        disconnected, ScConnectionStatus.NO_ERROR, ""), l.uri(), l.peer(), e.getKey().peerVmac(),
                        e.getKey().peerUuid()));
            }
            for (Map.Entry<String, ScPeerStatus> h : history.entrySet()) {
                if (!byVmac.containsKey(h.getKey())) {
                    out.add(h.getValue());
                }
            }
        }
        return out;
    }

    /** Failed connection requests of the accepting side (SC_Failed_Connection_Requests). */
    public ScFailedRequests failedRequests() {
        return failedRequests;
    }

    private static ScHostPort peerOf(SSLSocket s) {
        return s.getRemoteSocketAddress() instanceof InetSocketAddress a && !a.isUnresolved() ? ScHostPort.of(a) : null;
    }

    private void failedRequest(SSLSocket socket, byte[] vmac, byte[] uuid, int code, String details) {
        ScHostPort peer = peerOf(socket);
        if (peer != null) {
            failedRequests.record(new ScFailedRequest(wall.millis(), peer, vmac, uuid, ScErrors.normalise(code),
                    details));
        }
    }

    /** The direct connections that are up, both directions. */
    public int connections() {
        synchronized (lock) {
            return byUuid.size();
        }
    }

    private int count(boolean initiated) {
        int n = 0;
        for (ScSession s : byUuid.values()) {
            if (Boolean.TRUE.equals(s.tag) == initiated) {
                n++;
            }
        }
        return n;
    }

    // ---- sending ------------------------------------------------------------------------------------------------

    /**
     * Sends an NPDU to {@code destination} on the direct connection to it, with both VMAC fields absent.
     *
     * @return {@code false} when there is no usable direct connection: the caller uses the hub
     */
    boolean trySend(byte[] destination, byte[] npdu) {
        ScSession s;
        synchronized (lock) {
            s = byVmac.get(hex(destination));
        }
        if (s == null || s.finished || s.closingByUs || npdu.length > s.peerMaxNpdu) {
            return false;
        }
        try {
            s.send(ScMessage.of(ScMessage.ENCAPSULATED_NPDU, hub.nextMessageId(), null, null, npdu));
            return true;
        } catch (IOException | RuntimeException e) {
            return false;
        }
    }

    /**
     * A unicast to {@code destination} has gone through the hub: when no direct connection to it is up or being set up,
     * start one, resolving its address first if nothing is known.
     */
    void noteUnicast(byte[] destination) {
        if (!initiating() || closed) {
            return;
        }
        String key = hex(destination);
        long now = clock.getAsLong();
        List<URI> dial = null;
        int resolveId = -1;
        synchronized (lock) {
            if (byVmac.containsKey(key) || dialing.contains(key)
                    || count(true) + dialing.size() >= cfg.maxInitiated()) {
                return;
            }
            Backoff b = backoff.get(key);
            if (b != null && b.nextAttemptNanos - now > 0) {
                return;
            }
            List<URI> configured = cfg.peers().get(key);
            AddressCache.Resolved e = cache.get(key, now);
            if (configured == null && e != null && e.negative()) {
                return;
            }
            if (configured == null && e == null) {
                Pending p = pending.get(key);
                if (p != null && p.deadlineNanos() - now > 0) {
                    return; // the answer is awaited
                }
                if (p != null) {
                    pending.remove(key);
                    cache.putNegative(key, now); // no answer in time: not asked again for a while
                    return;
                }
                resolveId = hub.nextMessageId();
                pending.put(key, new Pending(resolveId, now + settings.connectWait().toNanos()));
            } else {
                dial = urisToDial(configured, e);
                if (dial.isEmpty()) {
                    return;
                }
                dialing.add(key);
            }
        }
        if (resolveId >= 0) {
            try {
                hub.send(ScMessage.of(ScMessage.ADDRESS_RESOLUTION, resolveId, null, destination, new byte[0]));
            } catch (IOException | RuntimeException ex) {
                synchronized (lock) {
                    pending.remove(key);
                }
            }
            return;
        }
        startDial(key, destination.clone(), dial);
    }

    /** Configured URIs first, then the discovered ones; only {@code wss://} is ever dialled. */
    private static List<URI> urisToDial(List<URI> configured, AddressCache.Resolved discovered) {
        Set<URI> out = new LinkedHashSet<>();
        if (configured != null) {
            for (URI u : configured) {
                if (usable(u)) {
                    out.add(u);
                }
            }
        }
        if (discovered != null) {
            for (URI u : discovered.uris()) {
                if (usable(u)) {
                    out.add(u);
                }
            }
        }
        return new ArrayList<>(out);
    }

    static boolean usable(URI u) {
        return u != null && u.getHost() != null && Ascii.equalsIgnoreCase("wss", String.valueOf(u.getScheme()));
    }

    // ---- Address-Resolution results -----------------------------------------------------------------------------

    /** An Address-Resolution-ACK arrived through the hub from {@code origin}. Unsolicited ones are ignored. */
    void onResolved(byte[] origin, int messageId, List<String> uris) {
        if (origin == null || closed) {
            return;
        }
        String key = hex(origin);
        long now = clock.getAsLong();
        synchronized (lock) {
            Pending p = pending.get(key);
            if (p == null || p.messageId() != messageId) {
                return;
            }
            pending.remove(key);
            List<URI> usable = new ArrayList<>();
            for (String s : uris) {
                if (usable.size() >= MAX_DISCOVERED_URIS) {
                    break;
                }
                if (s.length() > MAX_URI_LENGTH) {
                    continue;
                }
                try {
                    URI u = URI.create(s);
                    if (usable(u)) {
                        usable.add(u);
                    }
                } catch (IllegalArgumentException e) {
                    // not a URI: ignored
                }
            }
            if (usable.isEmpty()) {
                cache.putNegative(key, now); // "accepted, no URI known", or nothing dialable
            } else {
                cache.putPositive(key, usable, now);
            }
        }
        noteUnicast(origin);
    }

    /** A BVLC-Result NAK for our Address-Resolution arrived: the peer does not accept direct connections. */
    void onResolutionRefused(byte[] origin, int messageId) {
        if (origin == null) {
            return;
        }
        String key = hex(origin);
        synchronized (lock) {
            Pending p = pending.get(key);
            if (p != null && p.messageId() == messageId) {
                pending.remove(key);
                cache.putNegative(key, clock.getAsLong());
            }
        }
    }

    // ---- initiating ---------------------------------------------------------------------------------------------

    private void startDial(String key, byte[] vmac, List<URI> uris) {
        Thread t;
        try {
            t = threadFactory.newThread(() -> dialLoop(key, vmac, uris));
        } catch (RuntimeException e) {
            t = null;
        }
        if (t == null) {
            synchronized (lock) {
                dialing.remove(key);
            }
            return;
        }
        t.start();
    }

    /** The initiating peer: try the URIs in turn, register the connection, then read it on this thread. */
    private void dialLoop(String key, byte[] expectedVmac, List<URI> uris) {
        ScSession session = null;
        int lastCode = -1;
        String lastDetail = "no URI";
        URI usedUri = null;
        ScHostPort usedPeer = null;
        for (URI uri : uris) {
            if (closed) {
                break;
            }
            try {
                ScDial.Opened o = ScDial.open(settings, uri, WsHandshake.DIRECT_SUBPROTOCOL, hub.vmac(),
                        hub.nextMessageId(), sock -> track(key, sock), () -> closed);
                if (!Arrays.equals(o.peer().vmac(), expectedVmac)) {
                    // the node behind the URI is not the one asked for: it is not used
                    ScDial.closeQuietly(o.socket());
                    lastCode = -1;
                    lastDetail = "the peer's VMAC is not the one resolved";
                    dialFailed(uri, -1);
                    continue;
                }
                usedUri = uri;
                usedPeer = peerOf(o.socket());
                session = new ScSession(Boolean.TRUE, o.socket(), o.ws(), o.peer().maxBvlc(), o.peer().maxNpdu(),
                        o.peer().vmac(), o.peer().uuid(), sessionOwner, threadFactory, scheduler, settings, true,
                        cfg.idleClose());
                break;
            } catch (IOException | RuntimeException e) {
                lastCode = e instanceof ScTransportException st ? st.errorCode() : -1;
                // no URI in the detail: the peer can advertise it (SEC-ERR-002)
                lastDetail = ScErrors.describe(e);
                dialFailed(uri, lastCode);
            }
        }
        boolean keep = false;
        synchronized (lock) {
            dialing.remove(key);
            if (session == null) {
                failed(key);
            } else {
                // one connection per node pair: one that appeared meanwhile, from either side, wins
                String uuidKey = hex(session.peerUuid());
                keep = !closed && !byVmac.containsKey(key) && !byUuid.containsKey(uuidKey);
                if (keep) {
                    byVmac.put(key, session);
                    byUuid.put(uuidKey, session);
                    backoff.remove(key);
                    live.put(session, new Live(usedUri.toString(), usedPeer, wall.millis()));
                }
            }
        }
        if (session == null) {
            if (!closed) {
                listener.onFailure(lastCode, "direct connection to " + key + ": " + lastDetail);
            }
            return;
        }
        if (!keep) {
            session.disconnect();
        }
        session.readHere();
    }

    private void dialFailed(URI uri, int code) {
        String key = "u:" + uri;
        ScConnectionStatus st = ScConnectionStatus.initial().failedToConnect(wall.millis(), code);
        synchronized (lock) {
            history.put(key, new ScPeerStatus(st, uri.toString(), null, null, null));
        }
    }

    private void track(String key, SSLSocket s) {
        synchronized (lock) {
            if (s == null) {
                attempts.remove(key);
            } else {
                attempts.put(key, s);
            }
        }
    }

    /** Called with the lock held. */
    private void failed(String key) {
        long now = clock.getAsLong();
        long min = Math.min(settings.minimumReconnect().toNanos(), settings.maximumReconnect().toNanos());
        Backoff b = backoff.computeIfAbsent(key, k -> new Backoff(min));
        b.nextAttemptNanos = now + b.backoffNanos;
        b.backoffNanos = Math.min(settings.maximumReconnect().toNanos(), b.backoffNanos * 2);
    }

    // ---- accepting ----------------------------------------------------------------------------------------------

    /**
     * Serves one connection the listener accepted, whose WebSocket upgrade with the direct-connection sub-protocol is
     * done: the accepting peer's cases A, B and C (AB.6.2.1), then reading the connection on the calling thread until
     * it ends. The socket is closed on return.
     */
    public void accept(WsConnection ws, SSLSocket socket) {
        if (!accepting() || closed) {
            ScDial.closeQuietly(socket);
            return;
        }
        ScMessage request;
        try {
            socket.setSoTimeout((int) Math.min(Integer.MAX_VALUE, settings.connectWait().toMillis()));
            request = awaitConnectRequest(ws);
            socket.setSoTimeout(0);
        } catch (IOException | ScCodecException | RuntimeException e) {
            // only text fixed by the library reaches the status: the exception message may carry peer octets
            failedRequest(socket, null, null, -1, e instanceof SocketTimeoutException
                    || (e instanceof ScTransportException t && t.getCause() instanceof SocketTimeoutException)
                    ? "connect wait timeout" : "no valid Connect-Request");
            ScDial.closeQuietly(socket);
            return;
        }
        ScCodec.Connect peer = ScCodec.connect(request);
        String vmacKey = hex(peer.vmac());
        String uuidKey = hex(peer.uuid());
        ScSession session = new ScSession(Boolean.FALSE, socket, ws, peer.maxBvlc(), peer.maxNpdu(), peer.vmac(),
                peer.uuid(), sessionOwner, threadFactory, scheduler, settings, false, cfg.idleClose());
        ScSession replaced = null;
        boolean refuse = false;
        boolean full = false;
        synchronized (lock) {
            ScSession sameUuid = byUuid.get(uuidKey);
            ScSession sameVmac = byVmac.get(vmacKey);
            if (closed || Arrays.equals(hub.vmac(), peer.vmac())) {
                refuse = true; // case C: the node's own VMAC
            } else if (sameUuid != null) {
                if (sameVmac != null && sameVmac != sameUuid) {
                    refuse = true; // UUID of one connection, VMAC of another: neither is touched
                } else {
                    replaced = sameUuid; // case B: the same node again replaces the old connection
                }
            } else if (sameVmac != null) {
                refuse = true; // case C: another node holds the VMAC
            } else if (count(false) >= cfg.maxAccepted()) {
                full = true; // the limit: closed without an answer, not a duplicate VMAC
            }
            if (!refuse && !full) {
                if (replaced != null) {
                    byVmac.remove(hex(replaced.peerVmac()), replaced);
                }
                byVmac.put(vmacKey, session);
                byUuid.put(uuidKey, session);
            }
        }
        if (full) {
            ScDial.closeQuietly(socket);
            return;
        }
        if (refuse) {
            failedRequest(socket, peer.vmac(), peer.uuid(), (int) ErrorCode.NODE_DUPLICATE_VMAC.value(),
                    ScErrors.detail((int) ErrorCode.NODE_DUPLICATE_VMAC.value()));
            refuse(ws, socket, request);
            return;
        }
        synchronized (lock) {
            live.put(session, new Live("", peerOf(socket), wall.millis())); // accepted: the URI is an empty string
        }
        if (replaced != null) {
            replaced.disconnect();
        }
        try {
            ScCodec.Connect self = new ScCodec.Connect(hub.vmac(), ScDial.uuidBytes(settings.deviceUuid()),
                    settings.maxBvlc(), settings.maxNpdu());
            ws.sendBinary(ScCodec.encode(ScMessage.of(ScMessage.CONNECT_ACCEPT, request.messageId(), null, null,
                    self.encode())));
        } catch (IOException | RuntimeException e) {
            session.abort();
        }
        session.readHere();
    }

    /** AWAITING_REQUEST, bounded by the connect wait through the socket timeout: the first message must be the request. */
    private static ScMessage awaitConnectRequest(WsConnection ws) throws IOException, ScCodecException {
        byte[] frame;
        try {
            frame = ws.receive();
        } catch (SocketTimeoutException e) {
            throw new ScTransportException(-1, "connect wait timeout", e);
        }
        ScMessage m = ScCodec.decode(frame);
        if (m.function() != ScMessage.CONNECT_REQUEST) {
            throw new ScTransportException(-1, "the first message is not a Connect-Request");
        }
        return m;
    }

    private static void refuse(WsConnection ws, SSLSocket socket, ScMessage request) {
        ScCodec.Result r = new ScCodec.Result(ScMessage.CONNECT_REQUEST, true, 0, (int) ErrorClass.COMMUNICATION.value(),
                (int) ErrorCode.NODE_DUPLICATE_VMAC.value(), "");
        try {
            ws.sendBinary(ScCodec.encode(ScMessage.of(ScMessage.BVLC_RESULT, request.messageId(), null, null,
                    r.encode())));
            ws.sendClose(WsConnection.CLOSE_NORMAL);
        } catch (IOException e) {
            // the peer is gone
        }
        ScDial.closeQuietly(socket);
    }

    // ---- sessions -----------------------------------------------------------------------------------------------

    private final ScSession.Owner sessionOwner = new ScSession.Owner() {
        @Override
        public void onMessage(ScSession session, ScMessage message) {
            listener.onDirectMessage(session.peerVmac(), message, session::send);
        }

        @Override
        public void onClosed(ScSession session, String why) {
            sessionClosed(session);
        }

        @Override
        public void onFailure(ScSession session, String detail) {
            listener.onFailure(-1, "direct connection to " + hex(session.peerVmac()) + ": " + detail);
        }

        @Override
        public int nextMessageId() {
            return hub.nextMessageId();
        }
    };

    private void sessionClosed(ScSession s) {
        String vmacKey = hex(s.peerVmac());
        boolean lostByUs;
        synchronized (lock) {
            byVmac.remove(vmacKey, s); // only if the map still points at this session
            byUuid.remove(hex(s.peerUuid()), s);
            Live l = live.remove(s);
            if (l != null) {
                ScConnectionStatus ended = new ScConnectionStatus(ScConnectionStatus.CONNECTED, l.connectedAtMillis(),
                        ScConnectionStatus.NEVER, ScConnectionStatus.NO_ERROR, "")
                        .disconnected(wall.millis(), !s.closingByUs && s.endedWithError, s.endCode);
                history.put(vmacKey, new ScPeerStatus(ended, l.uri(), l.peer(), s.peerVmac(), s.peerUuid()));
            }
            lostByUs = s.closingByUs;
            if (!lostByUs && Boolean.TRUE.equals(s.tag)) {
                failed(vmacKey); // a connection that drops is not redialled at once
            }
        }
        if (!lostByUs && !closed) {
            listener.onFailure(-1, "direct connection to " + vmacKey + " lost");
        }
    }

    @Override
    public void close() {
        List<ScSession> sessions;
        List<SSLSocket> dials;
        synchronized (lock) {
            if (closed) {
                return;
            }
            closed = true;
            sessions = new ArrayList<>(byUuid.values());
            dials = new ArrayList<>(attempts.values());
        }
        for (SSLSocket s : dials) {
            ScDial.closeQuietly(s);
        }
        for (ScSession s : sessions) {
            s.disconnect();
        }
        for (ScSession s : sessions) {
            s.awaitClosed(settings.disconnectWait().toMillis() + 1_000);
        }
    }
}
