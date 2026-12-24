package com.monindo.protocol.bacnet.transport.sc;

import com.monindo.protocol.bacnet.ErrorCode;
import java.io.IOException;
import java.net.URI;
import java.security.SecureRandom;
import java.time.InstantSource;
import java.util.Objects;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import javax.net.ssl.SSLSocket;

/**
 * The hub connector of a BACnet/SC node (Annex AB.5.2): keeps one
 * connection to the primary hub, or to the failover hub while the primary is unreachable, and while on the failover keeps
 * trying the primary. The wait between attempts to one URI starts at the minimum reconnect time, doubles after every
 * failure up to the maximum, and is reset by a connection that lasted longer than the maximum. Sends fail at once when
 * no hub connection is established.
 *
 * <p>Threads: one connector thread, one reader thread per connection (from the caller's thread factory); heartbeat
 * checks run on the caller's scheduler, which is never shut down here.
 */
public final class HubConnector implements AutoCloseable {

    /** Receives what the connector produces. Called on connection threads; must not block for long. */
    public interface Listener {
        /** A message of the node level: everything except the link-local functions the connector answers itself. */
        void onMessage(ScMessage message);

        /** Hub connection status changed: 0 none, 1 connected to the primary, 2 connected to the failover. */
        void onHubStatus(int status);

        /** A connection attempt or an established connection failed; {@code errorCode} is -1 when none applies. */
        void onFailure(int errorCode, String detail);
    }

    private static final SecureRandom RANDOM = new SecureRandom();

    private final ScSettings settings;
    private final Listener listener;
    private final ThreadFactory threadFactory;
    private final ScheduledExecutorService scheduler;
    private final AtomicInteger messageIds = new AtomicInteger(RANDOM.nextInt(0x10000));
    private final Object monitor = new Object();
    private final Target primary;
    private final Target failover;
    private final InstantSource clock;
    private final Thread thread;
    private final AtomicReference<byte[]> vmac = new AtomicReference<>();
    private volatile ScSession active;
    private volatile boolean closed;
    /** The socket of the attempt in progress, so that {@link #close()} can abort it. */
    private volatile SSLSocket connecting;

    /** Backoff state of one hub URI. */
    private static final class Target {
        final URI uri;
        final boolean primary;
        long nextAttemptNanos = System.nanoTime();
        long backoffNanos;
        long connectedAtNanos;
        /** What the Network Port reports for this hub; replaced as a whole, read without a lock. */
        volatile ScConnectionStatus status = ScConnectionStatus.initial();

        Target(URI uri, boolean primary, long minNanos) {
            this.uri = uri;
            this.primary = primary;
            this.backoffNanos = minNanos;
        }
    }

    public HubConnector(ScSettings settings, Listener listener, ThreadFactory threadFactory,
                        ScheduledExecutorService scheduler) {
        this(settings, listener, threadFactory, scheduler, InstantSource.system());
    }

    /** As above with the wall clock that stamps the connection status (tests inject a fixed one). */
    public HubConnector(ScSettings settings, Listener listener, ThreadFactory threadFactory,
                        ScheduledExecutorService scheduler, InstantSource clock) {
        this.clock = Objects.requireNonNull(clock, "clock");
        this.settings = Objects.requireNonNull(settings, "settings");
        this.listener = Objects.requireNonNull(listener, "listener");
        this.threadFactory = Objects.requireNonNull(threadFactory, "threadFactory");
        this.scheduler = Objects.requireNonNull(scheduler, "scheduler");
        long min = Math.min(settings.minimumReconnect().toNanos(), settings.maximumReconnect().toNanos());
        this.primary = new Target(settings.primaryHub(), true, min);
        this.failover = settings.failoverHub() == null ? null : new Target(settings.failoverHub(), false, min);
        byte[] fixed = settings.fixedVmac();
        this.vmac.set(fixed != null ? fixed : randomVmac());
        this.thread = Objects.requireNonNull(threadFactory.newThread(this::run), "thread factory returned null");
    }

    /** A Random-48 VMAC: the low 4 bits of the first octet are 0010, the rest is random (AB.1.5.2). */
    public static byte[] randomVmac() {
        byte[] v = new byte[6];
        RANDOM.nextBytes(v);
        v[0] = (byte) ((v[0] & 0xF0) | 0x02);
        return v;
    }

    /** Starts connecting. */
    public void start() {
        thread.start();
    }

    /** The node's VMAC (a copy); it changes after a NODE_DUPLICATE_VMAC refusal. */
    public byte[] vmac() {
        return vmac.get().clone();
    }

    /** 0 no hub connection, 1 connected to the primary, 2 connected to the failover. */
    public int hubStatus() {
        ScSession s = active;
        return s == null ? 0 : target(s).primary ? 1 : 2;
    }

    /** Status of the primary hub connection (BACnetSCHubConnection source); never {@code null}. */
    public ScConnectionStatus primaryStatus() {
        return primary.status;
    }

    /** Status of the failover hub connection, or {@code null} when no failover hub is configured. */
    public ScConnectionStatus failoverStatus() {
        return failover == null ? null : failover.status;
    }

    /** The largest NPDU the connected hub accepts, or 0 when not connected. */
    public int peerMaxNpdu() {
        ScSession s = active;
        return s == null ? 0 : s.peerMaxNpdu;
    }

    /** A fresh message ID. */
    public int nextMessageId() {
        return messageIds.incrementAndGet() & 0xFFFF;
    }

    /** Sends a message on the active hub connection; fails at once when there is none. */
    public void send(ScMessage message) throws IOException {
        ScSession s = active;
        if (s == null) {
            throw new ScTransportException(-1, "no hub connection");
        }
        s.send(message);
    }

    @Override
    public void close() {
        ScSession s;
        synchronized (monitor) {
            if (closed) {
                return;
            }
            closed = true;
            s = active;
            monitor.notifyAll();
        }
        ScDial.closeQuietly(connecting); // an attempt in progress ends at once instead of running out its connect wait
        if (s != null) {
            s.disconnect();
            s.awaitClosed(settings.disconnectWait().toMillis() + 1_000);
        }
        if (Thread.currentThread() != thread) {
            thread.interrupt();
            try {
                thread.join(2_000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    // ---- connector thread ---------------------------------------------------------------------------------------

    private void run() {
        while (true) {
            Target toTry = null;
            synchronized (monitor) {
                if (closed) {
                    return;
                }
                long now = System.nanoTime();
                ScSession cur = active;
                long waitNanos = TimeUnit.SECONDS.toNanos(5);
                if (cur == null) {
                    for (Target t : new Target[] {primary, failover}) {
                        if (t == null) {
                            continue;
                        }
                        if (t.nextAttemptNanos - now <= 0) {
                            toTry = t;
                            break;
                        }
                        waitNanos = Math.min(waitNanos, t.nextAttemptNanos - now);
                    }
                } else if (!target(cur).primary) {
                    if (primary.nextAttemptNanos - now <= 0) {
                        toTry = primary;
                    } else {
                        waitNanos = Math.min(waitNanos, primary.nextAttemptNanos - now);
                    }
                }
                if (toTry == null) {
                    try {
                        monitor.wait(Math.max(1, TimeUnit.NANOSECONDS.toMillis(waitNanos)));
                    } catch (InterruptedException e) {
                        return;
                    }
                    continue;
                }
            }
            try {
                attempt(toTry);
            } catch (RuntimeException e) {
                recover(toTry, e);
            }
        }
    }

    /** A defect during an attempt, a listener that throws for example, must not end the connector thread. */
    private void recover(Target t, RuntimeException cause) {
        synchronized (monitor) {
            failed(t); // never retried in a tight loop
        }
        try {
            listener.onFailure(-1, t.uri + ": connection attempt failed: " + cause.getClass().getSimpleName());
        } catch (RuntimeException e) {
            // the listener is what fails: there is no one left to tell
        }
    }

    private void attempt(Target t) {
        ScSession s;
        try {
            s = connect(t);
        } catch (IOException | RuntimeException e) {
            synchronized (monitor) {
                failed(t);
                t.status = t.status.failedToConnect(clock.millis(),
                        e instanceof ScTransportException st ? st.errorCode() : -1);
                monitor.notifyAll();
            }
            listener.onFailure(e instanceof ScTransportException st ? st.errorCode() : -1,
                    t.uri + ": " + ScErrors.describe(e));
            return;
        }
        ScSession old = null;
        boolean publish;
        synchronized (monitor) {
            publish = !closed;
            if (publish) {
                old = active;
                if (old != null) {
                    old.closingByUs = true; // replaced on purpose: its end is not a failure
                }
                active = s;
                t.connectedAtNanos = System.nanoTime();
                t.status = t.status.connected(clock.millis());
                monitor.notifyAll();
            }
        }
        if (!publish) {
            s.abort();
            return;
        }
        try {
            s.startReading();
        } catch (RuntimeException e) {
            // no reader will ever report this session closed: unpublish it here and count the attempt as failed
            s.abort();
            synchronized (monitor) {
                if (active == s) {
                    active = null;
                }
                failed(t);
                t.status = t.status.failedToConnect(clock.millis(), -1);
                monitor.notifyAll();
            }
            listener.onHubStatus(hubStatus());
            listener.onFailure(-1, t.uri + ": cannot start the connection: " + ScErrors.describe(e));
            if (old != null) {
                old.disconnect();
            }
            return;
        }
        if (old != null) {
            old.disconnect(); // the primary is back: the failover connection is closed
        }
        listener.onHubStatus(hubStatus());
    }

    /** Called with the monitor held. */
    private void failed(Target t) {
        long now = System.nanoTime();
        t.nextAttemptNanos = now + t.backoffNanos;
        t.backoffNanos = Math.min(settings.maximumReconnect().toNanos(), t.backoffNanos * 2);
    }

    private void sessionClosed(ScSession s, String why) {
        boolean wasActive;
        synchronized (monitor) {
            wasActive = active == s;
            if (wasActive) {
                active = null;
            }
            Target t = target(s);
            if (wasActive || t.status.state() == ScConnectionStatus.CONNECTED) {
                t.status = t.status.disconnected(clock.millis(), !s.closingByUs && s.endedWithError, s.endCode);
            }
            if (!s.closingByUs) {
                long now = System.nanoTime();
                long lived = now - t.connectedAtNanos;
                long min = Math.min(settings.minimumReconnect().toNanos(), settings.maximumReconnect().toNanos());
                if (lived >= settings.maximumReconnect().toNanos()) {
                    t.backoffNanos = min; // a long-lived connection resets the back-off
                }
                if (lived >= min) {
                    // An established connection was lost: this hub is tried again at once, and a lost primary before
                    // the failover (Annex AB.5.2). The back-off applies from the
                    // next failed attempt on.
                    t.nextAttemptNanos = now;
                } else {
                    failed(t); // a hub that drops the connection at once is not hammered
                }
            }
            monitor.notifyAll();
        }
        if (wasActive) {
            listener.onHubStatus(0);
        }
        if (!s.closingByUs) {
            listener.onFailure(-1, target(s).uri + ": connection lost" + (why == null ? "" : " (" + why + ")"));
        }
    }

    // ---- one hub connection -------------------------------------------------------------------------------------

    /** TCP, TLS, WebSocket upgrade and the Connect handshake; the session is returned CONNECTED but not yet reading. */
    private ScSession connect(Target target) throws IOException {
        ScDial.Opened o;
        try {
            o = ScDial.open(settings, target.uri, WsHandshake.HUB_SUBPROTOCOL, vmac.get(), nextMessageId(),
                    sock -> connecting = sock, () -> closed);
        } catch (ScTransportException e) {
            if (e.errorCode() == ScDial.code(ErrorCode.NODE_DUPLICATE_VMAC) && settings.fixedVmac() == null) {
                vmac.set(randomVmac()); // a new Random-48 VMAC for the next attempt
            }
            throw e;
        }
        return new ScSession(target, o.socket(), o.ws(), o.peer().maxBvlc(), o.peer().maxNpdu(), null, null,
                sessionOwner, threadFactory, scheduler, settings, true, null);
    }

    private static Target target(ScSession s) {
        return (Target) s.tag;
    }

    private final ScSession.Owner sessionOwner = new ScSession.Owner() {
        @Override
        public void onMessage(ScSession session, ScMessage message) {
            listener.onMessage(message);
        }

        @Override
        public void onClosed(ScSession session, String why) {
            sessionClosed(session, why);
        }

        @Override
        public void onFailure(ScSession session, String detail) {
            listener.onFailure(-1, target(session).uri + ": " + detail);
        }

        @Override
        public int nextMessageId() {
            return HubConnector.this.nextMessageId();
        }
    };
}
