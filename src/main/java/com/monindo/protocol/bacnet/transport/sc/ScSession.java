package com.monindo.protocol.bacnet.transport.sc;

import java.io.IOException;
import java.time.Duration;
import java.util.Arrays;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import javax.net.ssl.SSLSocket;

/**
 * One established BACnet/SC connection, hub or direct, in the CONNECTED state:
 * the reader loop, the answers to the link-level functions (Heartbeat, Disconnect), the heartbeat check of an
 * initiating peer, the optional idle close, and the graceful and forced close. Everything that is not link-level goes to
 * the {@link Owner}.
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

    /** Starts a reader thread from the thread factory and the periodic checks. */
    void startReading() {
        Thread t = threadFactory.newThread(this::readLoop);
        if (t == null) {
            abort();
            throw new IllegalStateException("thread factory returned null");
        }
        reader = t;
        t.start();
        scheduleTick();
    }

    /** Starts the periodic checks and reads on the calling thread until the connection ends. */
    void readHere() {
        reader = Thread.currentThread();
        scheduleTick();
        readLoop();
    }

    private void scheduleTick() {
        tickTask = scheduler.scheduleWithFixedDelay(this::tick, 1, 1, TimeUnit.SECONDS);
    }

    void send(ScMessage m) throws IOException {
        byte[] frame = ScCodec.encode(m);
        if (frame.length > peerMaxBvlc) {
            throw new ScTransportException(-1, "message of " + frame.length + " octets exceeds the peer's maximum "
                    + peerMaxBvlc);
        }
        if (finished) {
            throw new ScTransportException(-1, "connection closed");
        }
        try {
            ws.sendBinary(frame);
            if (m.function() == ScMessage.ENCAPSULATED_NPDU) {
                lastTrafficNanos = System.nanoTime();
            }
        } finally {
            Arrays.fill(frame, (byte) 0);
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

    private void tick() {
        if (finished || closingByUs) {
            return;
        }
        long now = System.nanoTime();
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
                owner.onFailure(this, "no Heartbeat-ACK");
                endedWithError = true;
                endCode = (int) com.monindo.protocol.bacnet.ErrorCode.TCP_CLOSED_BY_LOCAL.value();
                abort(); // closes the socket: the reader ends and the owner reconnects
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

    /** Closes the socket without ceremony. */
    void abort() {
        ScDial.closeQuietly(socket);
    }

    /** WebSocket close (1000), then the TLS close_notify through {@code close()}. */
    private void shutdown() {
        finished = true;
        ScheduledFuture<?> h = tickTask;
        if (h != null) {
            h.cancel(false);
        }
        ScheduledFuture<?> f = forceClose;
        if (f != null) {
            f.cancel(false);
        }
        try {
            ws.sendClose(WsConnection.CLOSE_NORMAL);
        } catch (IOException e) {
            // the peer is gone
        }
        ScDial.closeQuietly(socket);
    }
}
