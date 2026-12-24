package com.monindo.protocol.bacnet.transport.sc;

import java.io.IOException;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import javax.net.ssl.SSLSocket;

/**
 * One established BACnet/SC connection, hub or direct, in the CONNECTED state:
 * the reader loop, the bounded send queue and its writer thread, the answers to the link-level functions (Heartbeat, Disconnect), the heartbeat check of an
 * initiating peer, the optional idle close, and the graceful and forced close. Everything that is not link-level goes to
 * the {@link Owner}.
 *
 * <p>Sending never blocks: the callers include the scheduler that all the time-outs of a node share, and a peer that no
 * longer reads would stop them. A write that makes no progress for the connect wait ends the connection.
 */
final class ScSession {

    /** What owns the session. Called on the reader thread and on the scheduler. */
    interface Owner {
        /** A message of the node level, i.e. everything except what the session answers itself. */
        void onMessage(ScSession session, ScMessage message);

        /** The connection ended; called once, after the socket is closed. */
        void onClosed(ScSession session, String why);

        /** The connection failed while open (no Heartbeat-ACK); the session is aborted right after. */
        void onFailure(ScSession session, String detail);

        int nextMessageId();
    }

    /** What the owner attached: a hub target, or a direct peer. */
    final Object tag;
    final SSLSocket socket;
    final WsConnection ws;
    final int peerMaxBvlc;
    final int peerMaxNpdu;
    /** The peer's VMAC and UUID when the Connect exchange taught them (direct connections), else {@code null}. */
    private final byte[] peerVmac;
    private final byte[] peerUuid;
    volatile boolean closingByUs;
    volatile boolean finished;
    /** How the connection ended, for the connection status: an error (code, -1 when none applies) or orderly. */
    volatile boolean endedWithError;
    volatile int endCode = -1;
    volatile long lastReceivedNanos = System.nanoTime();
    volatile long heartbeatSentNanos;
    private volatile long lastTrafficNanos = System.nanoTime();

    /** Frames that wait for the writer; more than the requests a node has outstanding by default. */
    static final int QUEUE = 2048;
    private static final byte[] CLOSE = new byte[0];
    /** The time the frames before the close, a Disconnect-ACK for example, have to leave. */
    private static final long FLUSH_MILLIS = 2_000;

    /** Guarded by itself, as {@link #sendClosed}; the writer waits on it. */
    private final ArrayDeque<byte[]> queue = new ArrayDeque<>();
    private boolean sendClosed;
    /** When the write in progress began, or 0. */
    private volatile long writeStartedNanos;
    private volatile Thread writer;

    private final Owner owner;
    private final ThreadFactory threadFactory;
    private final ScheduledExecutorService scheduler;
    private final Duration heartbeat;
    private final Duration connectWait;
    private final Duration disconnectWait;
    /** The initiating peer sends the heartbeats (AB.6.3). */
    private final boolean sendsHeartbeats;
    /** {@code null}: no idle close. */
    private final Duration idleClose;
    private volatile ScheduledFuture<?> tickTask;
    private volatile ScheduledFuture<?> forceClose;
    private volatile Thread reader;

    ScSession(Object tag, SSLSocket socket, WsConnection ws, int peerMaxBvlc, int peerMaxNpdu, byte[] peerVmac,
              byte[] peerUuid, Owner owner, ThreadFactory threadFactory, ScheduledExecutorService scheduler,
              ScSettings settings, boolean sendsHeartbeats, Duration idleClose) {
        this.tag = tag;
        this.socket = socket;
        this.ws = ws;
        this.peerMaxBvlc = peerMaxBvlc;
        this.peerMaxNpdu = peerMaxNpdu;
        this.peerVmac = peerVmac == null ? null : peerVmac.clone();
        this.peerUuid = peerUuid == null ? null : peerUuid.clone();
        this.owner = owner;
        this.threadFactory = threadFactory;
        this.scheduler = scheduler;
        this.heartbeat = settings.heartbeat();
        this.connectWait = settings.connectWait();
        this.disconnectWait = settings.disconnectWait();
        this.sendsHeartbeats = sendsHeartbeats;
        this.idleClose = idleClose;
    }

    /** The peer's VMAC (a copy), or {@code null} when not known. */
    byte[] peerVmac() {
        return peerVmac == null ? null : peerVmac.clone();
    }

    /** The peer's UUID (a copy), or {@code null} when not known. */
    byte[] peerUuid() {
        return peerUuid == null ? null : peerUuid.clone();
    }

    /**
     * Starts the writer, the periodic checks and a reader thread. When one of them cannot start, the connection is
     * closed and the owner is not told: it gets the exception.
     */
    void startReading() {
        boolean started = false;
        try {
            Thread t = newThread(this::readLoop);
            startWriter();
            scheduleTick();
            reader = t;
            start(t);
            started = true;
        } finally {
            if (!started) {
                abort();
                release();
            }
        }
    }

    /**
     * Starts the writer and the periodic checks, and reads on the calling thread until the connection ends. When one
     * of them cannot start, the connection ends at once, and the owner is told as for any other end.
     */
    void readHere() {
        reader = Thread.currentThread();
        boolean started = false;
        try {
            startWriter();
            scheduleTick();
            started = true;
        } catch (RuntimeException e) {
            // the read below fails on the closed socket and ends the connection
        } finally {
            if (!started) {
                abort();
            }
        }
        readLoop();
    }

    private Thread newThread(Runnable task) {
        Thread t = threadFactory.newThread(task);
        if (t == null) {
            throw new IllegalStateException("thread factory returned null");
        }
        return t;
    }

    private static void start(Thread t) {
        try {
            t.start();
        } catch (OutOfMemoryError e) { // "unable to create native thread": this connection fails, not its owner
            throw new IllegalStateException("cannot start a thread", e);
        }
    }

    private void startWriter() {
        Thread t = newThread(this::writeLoop);
        start(t);
        writer = t;
    }

    /** Before the reader starts: the end of the connection can then always cancel the task. */
    private void scheduleTick() {
        tickTask = scheduler.scheduleWithFixedDelay(this::tick, 1, 1, TimeUnit.SECONDS);
    }

    private static void cancel(ScheduledFuture<?> task) {
        if (task != null) {
            task.cancel(false);
        }
    }

    /**
     * Queues a message for the writer; never blocks. A message that is still queued when the connection fails is
     * lost, as one that TCP had not delivered yet.
     *
     * @throws IOException when the message is too long for the peer, the queue is full or the connection is closed
     */
    void send(ScMessage m) throws IOException {
        byte[] frame = ScCodec.encode(m);
        if (frame.length > peerMaxBvlc) {
            throw new ScTransportException(-1, "message of " + frame.length + " octets exceeds the peer's maximum "
                    + peerMaxBvlc);
        }
        String refused;
        synchronized (queue) {
            refused = sendClosed ? "connection closed" : queue.size() >= QUEUE ? "send queue full" : null;
            if (refused == null) {
                queue.add(frame);
                queue.notifyAll();
            }
        }
        if (refused != null) {
            Arrays.fill(frame, (byte) 0);
            throw new ScTransportException(-1, refused);
        }
        if (m.function() == ScMessage.ENCAPSULATED_NPDU) {
            lastTrafficNanos = System.nanoTime();
        }
    }

    private void writeLoop() {
        boolean orderly = false;
        try {
            while (true) {
                byte[] frame;
                synchronized (queue) {
                    while (queue.isEmpty()) {
                        queue.wait();
                    }
                    frame = queue.remove();
                }
                writeStartedNanos = System.nanoTime() | 1; // never 0
                try {
                    if (frame == CLOSE) {
                        ws.sendClose(WsConnection.CLOSE_NORMAL);
                        orderly = true;
                        return;
                    }
                    ws.sendBinary(frame);
                } finally {
                    writeStartedNanos = 0;
                    Arrays.fill(frame, (byte) 0);
                }
            }
        } catch (IOException e) {
            // the peer is gone: the reader ends too, on the closed socket
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt(); // the connection ended while the writer was stuck
        } finally {
            if (!orderly) {
                abort();
            }
        }
    }

    /** Test hook: the frames that wait for the writer. */
    int queued() {
        synchronized (queue) {
            return queue.size();
        }
    }

    private void readLoop() {
        String why = null;
        try {
            while (true) {
                byte[] frame = ws.receive();
                lastReceivedNanos = System.nanoTime();
                if (!handle(frame)) {
                    break;
                }
            }
        } catch (WsClosedException e) {
            why = null; // a close by the peer: orderly only with status 1000 (normal closure)
            if (e.status() != 1000) {
                endedWithError = true;
                endCode = ScErrors.closeCode(e.status());
            }
        } catch (IOException | RuntimeException e) {
            why = ScErrors.describe(e);
            endedWithError = true;
            endCode = (int) com.monindo.protocol.bacnet.ErrorCode.TCP_CLOSED_OTHER.value();
        } finally {
            shutdown();
            owner.onClosed(this, why);
        }
    }

    /** Handles one frame; {@code false} ends the connection. */
    private boolean handle(byte[] frame) throws IOException {
        ScMessage m;
        try {
            m = ScCodec.decode(frame);
        } catch (ScCodecException e) {
            answerFailure(e);
            return true;
        } finally {
            Arrays.fill(frame, (byte) 0);
        }
        ScCodecException unsupported = ScCodec.unsupportedOption(m);
        if (unsupported != null) {
            answerFailure(unsupported);
            return true;
        }
        switch (m.function()) {
            case ScMessage.HEARTBEAT_REQUEST -> send(ScMessage.of(ScMessage.HEARTBEAT_ACK, m.messageId(), null, null,
                    new byte[0]));
            case ScMessage.HEARTBEAT_ACK -> heartbeatSentNanos = 0;
            case ScMessage.DISCONNECT_REQUEST -> {
                send(ScMessage.of(ScMessage.DISCONNECT_ACK, m.messageId(), null, null, new byte[0]));
                return false;
            }
            case ScMessage.DISCONNECT_ACK -> {
                return false;
            }
            case ScMessage.CONNECT_REQUEST, ScMessage.CONNECT_ACCEPT -> {
                // not valid on an established connection
            }
            default -> {
                if (m.function() == ScMessage.ENCAPSULATED_NPDU) {
                    lastTrafficNanos = System.nanoTime();
                }
                if (!closingByUs) {
                    owner.onMessage(this, m);
                }
            }
        }
        return true;
    }

    private void answerFailure(ScCodecException e) throws IOException {
        int f = e.function();
        boolean response = f == ScMessage.BVLC_RESULT || f == ScMessage.CONNECT_ACCEPT
                || f == ScMessage.DISCONNECT_ACK || f == ScMessage.HEARTBEAT_ACK
                || f == ScMessage.ADDRESS_RESOLUTION_ACK;
        if (e.broadcast() || response || e.messageId() < 0) {
            return; // a broadcast, or a response, is never answered
        }
        send(ScCodec.nak(e, e.originating()));
    }

    /** The periodic checks. A scheduled task that throws is never run again, so no failure leaves this method. */
    void tick() {
        try {
            check();
        } catch (RuntimeException e) {
            // a connection that cannot be checked is not kept: the owner makes it again
            endedWithError = true;
            endCode = (int) com.monindo.protocol.bacnet.ErrorCode.TCP_CLOSED_BY_LOCAL.value();
            abort();
            owner.onFailure(this, "periodic check failed: " + e.getClass().getSimpleName());
        }
    }

    private void check() {
        if (finished || closingByUs) {
            return;
        }
        long now = System.nanoTime();
        long writing = writeStartedNanos;
        if (writing != 0 && now - writing >= connectWait.toNanos()) {
            fail("the peer does not read");
            return;
        }
        if (idleClose != null && now - lastTrafficNanos >= idleClose.toNanos()) {
            disconnect(); // no NPDU in either direction for the idle time
            return;
        }
        if (!sendsHeartbeats) {
            return;
        }
        long sent = heartbeatSentNanos;
        if (sent != 0) {
            if (now - sent >= connectWait.toNanos()) {
                fail("no Heartbeat-ACK");
            }
            return;
        }
        if (now - lastReceivedNanos >= heartbeat.toNanos()) {
            heartbeatSentNanos = now;
            try {
                send(ScMessage.of(ScMessage.HEARTBEAT_REQUEST, owner.nextMessageId(), null, null, new byte[0]));
            } catch (IOException e) {
                abort();
            }
        }
    }

    /** Closes the socket: the reader ends and the owner connects again. */
    private void fail(String why) {
        owner.onFailure(this, why);
        endedWithError = true;
        endCode = (int) com.monindo.protocol.bacnet.ErrorCode.TCP_CLOSED_BY_LOCAL.value();
        abort();
    }

    /** Graceful: Disconnect-Request now, forced close when the disconnect wait runs out. */
    void disconnect() {
        if (finished) {
            return;
        }
        closingByUs = true;
        try {
            send(ScMessage.of(ScMessage.DISCONNECT_REQUEST, owner.nextMessageId(), null, null, new byte[0]));
            forceClose = scheduler.schedule(this::abort, disconnectWait.toMillis(), TimeUnit.MILLISECONDS);
        } catch (IOException | RuntimeException e) {
            abort();
        }
    }

    void awaitClosed(long millis) {
        Thread r = reader;
        if (r != null && r != Thread.currentThread()) {
            try {
                r.join(millis);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    /** Closes the socket at once, without ceremony. */
    void abort() {
        ScSockets.abort(socket);
    }

    /** What is queued, the WebSocket close (1000), then the TLS close_notify; at once when the writer is stuck. */
    private void shutdown() {
        finished = true;
        Thread w = writer;
        synchronized (queue) {
            sendClosed = true;
            queue.add(CLOSE);
            queue.notifyAll();
        }
        if (w != null) {
            try {
                w.join(FLUSH_MILLIS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        if (w == null || w.isAlive()) {
            abort();
        } else {
            ScDial.closeQuietly(socket);
        }
        release();
    }

    /** Ends the tasks and the writer, and overwrites what was not sent: a request may carry a password. */
    private void release() {
        finished = true;
        cancel(tickTask);
        cancel(forceClose);
        synchronized (queue) {
            sendClosed = true;
            queue.forEach(f -> Arrays.fill(f, (byte) 0));
            queue.clear();
        }
        Thread w = writer;
        if (w != null) {
            w.interrupt();
        }
    }
}
