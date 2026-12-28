package com.monindo.protocol.bacnet.tsm;

import com.monindo.protocol.bacnet.apdu.ErrorCodec;
import com.monindo.protocol.bacnet.AbortReason;
import com.monindo.protocol.bacnet.BACnetAbortException;
import com.monindo.protocol.bacnet.BACnetAddress;
import com.monindo.protocol.bacnet.BACnetClosedException;
import com.monindo.protocol.bacnet.BACnetErrorException;
import com.monindo.protocol.bacnet.BACnetException;
import com.monindo.protocol.bacnet.BACnetOverloadException;
import com.monindo.protocol.bacnet.BACnetProtocolException;
import com.monindo.protocol.bacnet.BACnetRejectException;
import com.monindo.protocol.bacnet.BACnetTimeoutException;
import com.monindo.protocol.bacnet.BACnetTransportException;
import com.monindo.protocol.bacnet.RejectReason;
import com.monindo.protocol.bacnet.Segmentation;
import com.monindo.protocol.bacnet.apdu.Apdu;
import com.monindo.protocol.bacnet.apdu.ApduCodec;
import com.monindo.protocol.bacnet.codec.ByteWriter;
import com.monindo.protocol.bacnet.codec.DecodeException;
import com.monindo.protocol.bacnet.codec.DecodeLimits;
import com.monindo.protocol.bacnet.codec.EncodeException;
import java.io.IOException;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * Client transaction state machine (clause 5.4).
 *
 * <ul>
 *   <li>A transaction is keyed by (peer address, invoke id); a response is matched on that key and, for SimpleACK,
 *       ComplexACK and Error, on the service choice. Anything else is dropped and reported.</li>
 *   <li>Each attempt waits the APDU timeout; the identical request is retransmitted {@code retries} times before the
 *       transaction fails with a timeout.</li>
 *   <li>Segmented ComplexACKs are reassembled within a bounded buffer and a bounded number of segments, segment 0 is
 *       acknowledged at once, out-of-order segments get a negative Segment-ACK. A segment that the transaction
 *       already has from the current window is a duplicate: it is discarded without an answer, and only as many
 *       duplicates as the window size bring one negative Segment-ACK. The next segment is awaited for four segment
 *       timeouts, then the transaction is aborted. Only a segment in order restarts this wait.</li>
 *   <li>A request too large for one APDU is sent segmented when the peer announces it receives segments
 *       (clause 5.4): segment 0 alone, then windows of the size the peer's Segment-ACK grants; a
 *       negative Segment-ACK resends from the segment after the one it names. A Segment-ACK that acknowledges no
 *       new segment is a duplicate: it sends nothing, and the timer and the retries stay as they are. A segment
 *       timeout resends the window, up to {@code retries} times without progress; then the transaction is aborted.
 *       Once every segment is acknowledged the answer is awaited for one APDU timeout, without retransmission.</li>
 *   <li>Per-device and global bounds on outstanding requests, wait queues bounded per device and in total, and a
 *       circuit breaker after repeated timeouts.</li>
 * </ul>
 *
 * <p>One instance serves every role of a node: invoke ids, the per-device bounds and the circuit breaker are shared.
 * A transaction carries the {@link TsmEvents} of the role that submitted it, which also identifies it in
 * {@link #failAll(BACnetException, TsmEvents)}.
 *
 * <p>All state is guarded by one lock; no future is completed, no datagram sent and no event emitted while it is
 * held. Completions run on the callback executor.
 */
public final class TransactionManager {

    /** Sends one datagram. */
    @FunctionalInterface
    public interface Sender {
        void send(byte[] datagram, BACnetAddress destination) throws IOException;
    }

    /** A successful answer: ComplexACK parameters, or {@code null} for a SimpleACK. */
    public record Ack(byte[] parameters) {
    }

    /** Header octets of a segmented confirmed request (PDU type, max segments/APDU, invoke id, seq, window, service). */
    private static final int SEGMENTED_REQUEST_HEADER = 6;

    /** The peers without requests that are remembered because they did not answer. */
    static final int MAX_IDLE_PEERS = 4096;
    /** A receiver of segments waits this number of segment timeouts for the next segment. */
    static final int SEGMENT_WAIT_FACTOR = 4;

    private final Object lock = new Object();
    /** In the order of the first request, so that the oldest is found first. */
    private final Map<BACnetAddress, Peer> peers = new LinkedHashMap<>();
    private final TsmLimits limits;
    private final DecodeLimits decodeLimits;
    private final Duration apduTimeout;
    private final Duration segmentTimeout;
    /** The wait for the next segment of an answer: four segment timeouts (clause 5.4.1). */
    private final Duration segmentWait;
    private final int retries;
    private final ScheduledExecutorService scheduler;
    private final Executor callbackExecutor;
    private final TsmEvents events;
    private static final SecureRandom RANDOM = new SecureRandom();
    /**
     * The next invoke id to try, for every peer, starting at random. It is not kept per peer: an idle peer is
     * forgotten, and a fresh random id could repeat the one just used, which the peer would take for a
     * retransmission and answer with the previous result. Guarded by {@link #lock}.
     */
    private int nextInvokeId = RANDOM.nextInt(256);
    private volatile Sender sender;
    private int inFlightTotal;
    private int queuedTotal;
    private boolean closed;

    public TransactionManager(TsmLimits limits, Duration apduTimeout, Duration segmentTimeout, int retries,
                              ScheduledExecutorService scheduler, Executor callbackExecutor, TsmEvents events) {
        this.limits = limits;
        this.decodeLimits = new DecodeLimits(limits.maxNestingDepth(), limits.maxDecodedValues());
        this.apduTimeout = apduTimeout;
        this.segmentTimeout = segmentTimeout;
        this.segmentWait = segmentTimeout.multipliedBy(SEGMENT_WAIT_FACTOR);
        this.retries = retries;
        this.scheduler = scheduler;
        this.callbackExecutor = callbackExecutor;
        this.events = events;
    }

    /** Sets the sender used for new datagrams (on connect), or {@code null} (on disconnect). */
    public void setSender(Sender sender) {
        this.sender = sender;
    }

    /** Confirmed requests outstanding. */
    public int inFlight() {
        synchronized (lock) {
            return inFlightTotal;
        }
    }

    /** Requests waiting for a free slot, all peers together. */
    public int queued() {
        synchronized (lock) {
            return queuedTotal;
        }
    }

    private final class Peer {
        final BACnetAddress address;
        final Transaction[] byInvokeId = new Transaction[256];
        final ArrayDeque<Transaction> queue = new ArrayDeque<>();
        int inFlight;
        int consecutiveTimeouts;
        long openUntilNanos;
        boolean open;

        Peer(BACnetAddress address) {
            this.address = address;
        }

        boolean unused() {
            return inFlight == 0 && queue.isEmpty();
        }

        boolean idle() {
            return unused() && consecutiveTimeouts == 0 && !open;
        }
    }

    private final class Transaction {
        final Peer peer;
        final int serviceChoice;
        final byte[] parameters;
        final boolean sensitive;
        final TsmEvents owner;
        final int networkPriority;
        final CompletableFuture<Ack> future = new CompletableFuture<>();
        int invokeId = -1;
        byte[] datagram;
        int attempts;
        ScheduledFuture<?> timer;
        /** Names the current timer: one that already waits for the lock when it is replaced does nothing. */
        long timerGeneration;
        boolean finished;
        // Segmented answer reassembly.
        ByteWriter reassembly;
        int expectedSequence;
        int actualWindow;
        int sinceAck;
        /** The duplicates discarded without an answer since the last Segment-ACK. */
        int duplicates;
        int segments;
        // Segmented request sending: segmentCount > 1 when the request is sent in segments.
        int segmentSize;
        int segmentCount;
        boolean sending;
        int base;
        int windowEnd;
        int sendWindow = 1;

        Transaction(Peer peer, int serviceChoice, byte[] parameters, boolean sensitive, TsmEvents owner,
                    int networkPriority) {
            this.owner = owner;
            this.networkPriority = networkPriority;
            this.peer = peer;
            this.serviceChoice = serviceChoice;
            this.parameters = parameters;
            this.sensitive = sensitive;
        }
    }

    /**
     * Actions decided under the lock, executed after it is released. An action can add more: a send that fails adds
     * the end of its transaction and the send of the next queued one to the list that is running. It does not run them
     * on its own stack, so a link that fails under a full queue does not recurse once for each queued request.
     */
    private static final class Actions {
        private final ArrayDeque<Runnable> pending = new ArrayDeque<>(4);

        void add(Runnable r) {
            pending.add(r);
        }

        void run() {
            for (Runnable r = pending.poll(); r != null; r = pending.poll()) {
                r.run();
            }
        }
    }

    /**
     * Submits a confirmed request. The returned future completes with the {@link Ack}, or exceptionally with a
     * {@link BACnetException}. Completing or cancelling it from outside releases the transaction.
     *
     * @param peerMaxApdu largest APDU the peer accepts (requests longer than that are refused: the peer's
     *                    segmentation support is not known here)
     */
    public CompletableFuture<Ack> submit(BACnetAddress peer, int serviceChoice, byte[] parameters, int peerMaxApdu) {
        return submit(peer, serviceChoice, parameters, peerMaxApdu, Segmentation.UNKNOWN, false);
    }

    /**
     * Same as {@link #submit(BACnetAddress, int, byte[], int)}; when {@code sensitive} (the parameters carry a
     * password), {@code parameters} and the datagram built from them are overwritten with zeros once the transaction
     * is finished. A {@link Sender} must therefore not keep the datagram after {@code send} returns. A refused
     * submission (the returned future already failed) leaves {@code parameters} to the caller.
     */
    public CompletableFuture<Ack> submit(BACnetAddress peer, int serviceChoice, byte[] parameters, int peerMaxApdu,
                                         boolean sensitive) {
        return submit(peer, serviceChoice, parameters, peerMaxApdu, Segmentation.UNKNOWN, sensitive);
    }

    /**
     * Same as {@link #submit(BACnetAddress, int, byte[], int, boolean)}; a request longer than {@code peerMaxApdu} is
     * sent in segments when {@code peerSegmentation} says the peer receives them, in at most
     * {@link TsmLimits#maxSegmentsAccepted()} segments. Otherwise it is refused with a
     * {@link BACnetProtocolException}, as is a request that would need more segments.
     */
    public CompletableFuture<Ack> submit(BACnetAddress peer, int serviceChoice, byte[] parameters, int peerMaxApdu,
                                         Segmentation peerSegmentation, boolean sensitive) {
        return submit(peer, serviceChoice, parameters, peerMaxApdu, peerSegmentation, sensitive, events);
    }

    /**
     * Same as {@link #submit(BACnetAddress, int, byte[], int, Segmentation, boolean)} for one role of the node: what
     * happens to this transaction is reported to {@code owner}.
     */
    public CompletableFuture<Ack> submit(BACnetAddress peer, int serviceChoice, byte[] parameters, int peerMaxApdu,
                                         Segmentation peerSegmentation, boolean sensitive, TsmEvents owner) {
        return submit(peer, serviceChoice, parameters, peerMaxApdu, peerSegmentation, sensitive, owner,
                Frames.NORMAL_PRIORITY);
    }

    /**
     * Same as {@link #submit(BACnetAddress, int, byte[], int, Segmentation, boolean, TsmEvents)}; every message of the
     * transaction has the network priority {@code networkPriority}, 0 (normal) to 3 (life safety).
     *
     * @throws IllegalArgumentException for a priority outside 0..3
     */
    public CompletableFuture<Ack> submit(BACnetAddress peer, int serviceChoice, byte[] parameters, int peerMaxApdu,
                                         Segmentation peerSegmentation, boolean sensitive, TsmEvents owner,
                                         int networkPriority) {
        if (networkPriority < 0 || networkPriority > 3) {
            throw new IllegalArgumentException("network priority out of range 0..3: " + networkPriority);
        }
        int maxRequest = Math.min(peerMaxApdu, 1476);
        int segmentSize = 0;
        int segmentCount = 0;
        if (4 + parameters.length > maxRequest) {
            if (!peerSegmentation.canReceive()) {
                return CompletableFuture.failedFuture(new BACnetProtocolException("request of "
                        + (4 + parameters.length) + " octets exceeds the device's maximum of " + maxRequest
                        + " and the device does not announce that it receives segmented requests"));
            }
            segmentSize = maxRequest - SEGMENTED_REQUEST_HEADER;
            segmentCount = (parameters.length + segmentSize - 1) / segmentSize;
            if (segmentCount > limits.maxSegmentsAccepted()) {
                return CompletableFuture.failedFuture(new BACnetProtocolException("request of "
                        + (4 + parameters.length) + " octets needs " + segmentCount + " segments of " + maxRequest
                        + " octets, more than the " + limits.maxSegmentsAccepted() + " allowed"));
            }
        }
        Actions actions = new Actions();
        Transaction tx;
        synchronized (lock) {
            if (closed || sender == null) {
                return CompletableFuture.failedFuture(new BACnetClosedException("client not connected"));
            }
            Peer p = peers.computeIfAbsent(peer, Peer::new);
            tx = new Transaction(p, serviceChoice, parameters, sensitive, owner, networkPriority);
            tx.segmentSize = segmentSize;
            tx.segmentCount = segmentCount;
            if (p.open) {
                if (System.nanoTime() - p.openUntilNanos < 0) {
                    removeIfIdle(p);
                    BACnetOverloadException e = new BACnetOverloadException(
                            "device skipped after " + p.consecutiveTimeouts + " consecutive timeouts");
                    actions.add(() -> owner.overload(peer, "breaker open"));
                    actions.run();
                    return CompletableFuture.failedFuture(e);
                }
                // Half-open: let requests through; the next timeout re-opens the breaker at once.
                p.open = false;
                actions.add(() -> owner.breaker(peer, false));
            }
            if (canStart(p)) {
                start(tx, actions);
            } else if (p.queue.size() >= limits.maxQueuedPerDevice()) {
                removeIfIdle(p);
                actions.add(() -> owner.overload(peer, "per-device queue full"));
                actions.run();
                return CompletableFuture.failedFuture(new BACnetOverloadException(
                        "more than " + limits.maxQueuedPerDevice() + " requests queued for " + peer));
            } else if (queuedTotal >= limits.maxQueuedTotal()) {
                removeIfIdle(p);
                actions.add(() -> owner.overload(peer, "total queue full"));
                actions.run();
                return CompletableFuture.failedFuture(new BACnetOverloadException(
                        "more than " + limits.maxQueuedTotal() + " requests queued over all devices"));
            } else {
                p.queue.add(tx);
                queuedTotal++;
            }
        }
        tx.future.whenComplete((ack, error) -> onFutureDone(tx));
        actions.run();
        return tx.future;
    }

    private boolean canStart(Peer p) {
        return p.inFlight < limits.maxInFlightPerDevice() && inFlightTotal < limits.maxInFlightTotal()
                && p.inFlight < 255;
    }

    /** Under the lock: allocates an invoke id, builds the datagram, and queues the first send. */
    private void start(Transaction tx, Actions actions) {
        Peer p = tx.peer;
        int id = -1;
        for (int i = 0; i < 256; i++) {
            int candidate = (nextInvokeId + i) & 0xFF;
            if (p.byInvokeId[candidate] == null) {
                id = candidate;
                break;
            }
        }
        // canStart() keeps inFlight below 255, so a free id always exists.
        nextInvokeId = (id + 1) & 0xFF;
        tx.invokeId = id;
        p.byInvokeId[id] = tx;
        p.inFlight++;
        inFlightTotal++;
        tx.attempts = 1;
        if (tx.segmentCount > 1) {
            tx.sending = true;
            tx.base = 0;
            tx.sendWindow = 1;
            sendWindow(tx, actions);
            return;
        }
        Apdu.ConfirmedRequest request = new Apdu.ConfirmedRequest(false, false, true,
                ApduCodec.maxSegmentsCode(limits.maxSegmentsAccepted()),
                ApduCodec.maxApduCode(limits.maxApduLengthAccepted()), id, 0, 0, tx.serviceChoice, tx.parameters);
        tx.datagram = Frames.unicast(p.address, true, tx.networkPriority, request);
        Sender s = sender;
        actions.add(() -> send(tx, s, actions));
    }

    private void send(Transaction tx, Sender s, Actions actions) {
        synchronized (lock) {
            if (tx.finished || tx.reassembly != null) {
                return; // finished, or the answer began to arrive before this retry
            }
            arm(tx, apduTimeout);
        }
        try {
            if (s == null) {
                throw new IOException("not connected");
            }
            s.send(tx.datagram, tx.peer.address);
            tx.owner.sent();
        } catch (IOException | RuntimeException e) {
            sendFailed(tx, e, actions);
        }
    }

    /**
     * Under the lock: sends the segments of the current window, from {@code base} (segment 0 goes alone: the peer's
     * first Segment-ACK sets the window), and arms the segment timer.
     */
    private void sendWindow(Transaction tx, Actions actions) {
        int end = Math.min(tx.base + tx.sendWindow, tx.segmentCount);
        tx.windowEnd = end;
        Sender s = sender;
        for (int i = tx.base; i < end; i++) {
            byte[] datagram = segmentFrame(tx, i);
            actions.add(() -> sendSegment(tx, s, datagram, actions));
        }
        arm(tx, segmentTimeout);
    }

    private byte[] segmentFrame(Transaction tx, int index) {
        int from = index * tx.segmentSize;
        int to = Math.min(from + tx.segmentSize, tx.parameters.length);
        byte[] chunk = Arrays.copyOfRange(tx.parameters, from, to);
        Apdu.ConfirmedRequest request = new Apdu.ConfirmedRequest(true, index < tx.segmentCount - 1, true,
                ApduCodec.maxSegmentsCode(limits.maxSegmentsAccepted()),
                ApduCodec.maxApduCode(limits.maxApduLengthAccepted()), tx.invokeId, index & 0xFF, limits.windowSize(),
                tx.serviceChoice, chunk);
        byte[] datagram = Frames.unicast(tx.peer.address, true, tx.networkPriority, request);
        if (tx.sensitive) {
            Arrays.fill(chunk, (byte) 0);
        }
        return datagram;
    }

    private void sendSegment(Transaction tx, Sender s, byte[] datagram, Actions actions) {
        try {
            synchronized (lock) {
                if (tx.finished) {
                    return;
                }
            }
            if (s == null) {
                throw new IOException("not connected");
            }
            s.send(datagram, tx.peer.address);
            tx.owner.sent();
        } catch (IOException | RuntimeException e) {
            sendFailed(tx, e, actions);
        } finally {
            if (tx.sensitive) {
                Arrays.fill(datagram, (byte) 0);
            }
        }
    }

    /**
     * Under the lock: a Segment-ACK from the server for a request being sent. Its sequence number must name a segment
     * of the window in flight, or the one before it; anything else is stray.
     */
    private void onSegmentAck(Transaction tx, Apdu.SegmentAck ack, Actions actions) {
        int delta = (ack.sequenceNumber() - (tx.base - 1)) & 0xFF;
        if (!tx.sending || !ack.fromServer() || delta > tx.windowEnd - tx.base) {
            actions.add(() -> tx.owner.unsolicitedResponse(tx.peer.address, "Segment-ACK"));
            return;
        }
        int window = ack.actualWindowSize();
        if (window < 1 || window > 127) {
            actions.add(() -> tx.owner.segmentationFailure(tx.peer.address, "window size " + window));
            abortToPeer(tx, AbortReason.WINDOW_SIZE_OUT_OF_RANGE, actions);
            finish(tx, new BACnetProtocolException("actual window size out of range"), actions);
            return;
        }
        if (delta == 0) {
            // A duplicate, positive or negative: it acknowledges no new segment, so nothing is sent. The retries
            // and the timer stay as they are: the segment timeout sends the window again.
            return;
        }
        tx.sendWindow = Math.min(window, limits.windowSize());
        tx.base += delta;
        tx.attempts = 1;
        if (tx.base >= tx.segmentCount) {
            // Every segment acknowledged: wait for the answer.
            tx.sending = false;
            arm(tx, apduTimeout);
        } else {
            // Positive: the next window; negative: resend from the segment after the one acknowledged.
            sendWindow(tx, actions);
        }
    }

    /** Under the lock: resends the window without progress, or aborts once {@code retries} resends are spent. */
    private void resendWindow(Transaction tx, String why, Actions actions) {
        if (tx.attempts <= retries) {
            tx.attempts++;
            int attempt = tx.attempts;
            actions.add(() -> tx.owner.retry(tx.peer.address, attempt));
            sendWindow(tx, actions);
            return;
        }
        actions.add(() -> tx.owner.segmentationFailure(tx.peer.address, "segmented request stalled: " + why));
        abortToPeer(tx, AbortReason.TSM_TIMEOUT, actions);
        finish(tx, new BACnetTimeoutException("segmented request stalled", tx.attempts), actions);
    }

    /** Under the lock: starts the timer of a transaction, in place of the previous one. */
    private void arm(Transaction tx, Duration delay) {
        disarm(tx);
        long mine = tx.timerGeneration;
        try {
            tx.timer = scheduler.schedule(() -> onTimeout(tx, mine), delay.toNanos(), TimeUnit.NANOSECONDS);
        } catch (RejectedExecutionException e) {
            // Scheduler shut down: the client is closing; failAll() completes the transaction.
            tx.timer = null;
        }
    }

    /** Under the lock: stops the timer of a transaction, also one that has fired and waits for the lock. */
    private void disarm(Transaction tx) {
        tx.timerGeneration++;
        if (tx.timer != null) {
            tx.timer.cancel(false);
            tx.timer = null;
        }
    }

    private void onTimeout(Transaction tx, long timer) {
        Actions actions = new Actions();
        synchronized (lock) {
            if (tx.finished || timer != tx.timerGeneration) {
                return;
            }
            if (tx.reassembly != null) {
                actions.add(() -> tx.owner.segmentationFailure(tx.peer.address, "segment timeout"));
                abortToPeer(tx, AbortReason.TSM_TIMEOUT, actions);
                finish(tx, new BACnetTimeoutException("segmented answer stalled", tx.attempts), actions);
            } else if (tx.sending) {
                resendWindow(tx, "segment timeout", actions);
            } else if (tx.attempts <= retries && tx.segmentCount <= 1) {
                tx.attempts++;
                int attempt = tx.attempts;
                Sender s = sender;
                actions.add(() -> tx.owner.retry(tx.peer.address, attempt));
                actions.add(() -> send(tx, s, actions));
            } else {
                Peer p = tx.peer;
                p.consecutiveTimeouts++;
                actions.add(() -> tx.owner.timeout(p.address));
                if (limits.breakerThreshold() > 0 && p.consecutiveTimeouts >= limits.breakerThreshold() && !p.open) {
                    p.open = true;
                    p.openUntilNanos = System.nanoTime() + limits.breakerOpenDuration().toNanos();
                    actions.add(() -> tx.owner.breaker(p.address, true));
                }
                finish(tx, new BACnetTimeoutException("no answer after " + tx.attempts + " attempts", tx.attempts),
                        actions);
            }
        }
        actions.run();
    }

    /**
     * Handles a response PDU (SimpleACK, ComplexACK, SegmentACK, Error, Reject, Abort) from {@code source}.
     */
    public void onResponse(BACnetAddress source, Apdu apdu) {
        Actions actions = new Actions();
        synchronized (lock) {
            Peer p = peers.get(source);
            Transaction tx = p == null ? null : p.byInvokeId[apdu.invokeId() & 0xFF];
            if (tx == null || tx.finished || apdu.invokeId() < 0) {
                String what = apdu.getClass().getSimpleName() + " invoke " + apdu.invokeId();
                actions.add(() -> events.unsolicitedResponse(source, what));
            } else {
                handle(tx, apdu, actions);
            }
        }
        actions.run();
    }

    private void handle(Transaction tx, Apdu apdu, Actions actions) {
        if (apdu instanceof Apdu.SegmentAck s) {
            onSegmentAck(tx, s, actions);
            return;
        }
        switch (apdu) {
            case Apdu.SimpleAck s -> {
                if (checkService(tx, s.serviceChoice(), actions) && tx.reassembly == null) {
                    finish(tx, new Ack(null), actions);
                }
            }
            case Apdu.ComplexAck c -> {
                if (!checkService(tx, c.serviceChoice(), actions)) {
                    return;
                }
                if (!c.segmented() && tx.reassembly == null) {
                    finish(tx, new Ack(c.parameters()), actions);
                } else {
                    segment(tx, c, actions);
                }
            }
            case Apdu.Error e -> {
                if (checkService(tx, e.serviceChoice(), actions)) {
                    BACnetException failure;
                    try {
                        ErrorCodec.ErrorInfo info = ErrorCodec.decodeError(e.serviceChoice(), e.parameters(), decodeLimits);
                        failure = new BACnetErrorException(info.error(), e.serviceChoice(), info.firstFailedWrite(),
                                info.firstFailedElement());
                    } catch (DecodeException ex) {
                        failure = new BACnetProtocolException("malformed Error PDU: " + ex.getMessage());
                    }
                    finish(tx, failure, actions);
                }
            }
            case Apdu.Reject r -> finish(tx, new BACnetRejectException(RejectReason.of(r.reason())), actions);
            case Apdu.Abort a -> {
                if (a.fromServer()) {
                    finish(tx, new BACnetAbortException(AbortReason.of(a.reason()), true), actions);
                } else {
                    actions.add(() -> tx.owner.unsolicitedResponse(tx.peer.address, "client Abort"));
                }
            }
            default -> actions.add(() -> tx.owner.unsolicitedResponse(tx.peer.address, "request PDU"));
        }
    }

    private boolean checkService(Transaction tx, int received, Actions actions) {
        if (received != tx.serviceChoice) {
            int expected = tx.serviceChoice;
            actions.add(() -> tx.owner.serviceMismatch(tx.peer.address, expected, received));
            return false;
        }
        return true;
    }

    private void segment(Transaction tx, Apdu.ComplexAck c, Actions actions) {
        int seq = c.sequenceNumber();
        if (tx.reassembly == null) {
            if (seq != 0 || !c.segmented()) {
                actions.add(() -> tx.owner.segmentationFailure(tx.peer.address, "first segment is not segment 0"));
                abortToPeer(tx, AbortReason.INVALID_APDU_IN_THIS_STATE, actions);
                finish(tx, new BACnetProtocolException("segmented answer does not start with segment 0"), actions);
                return;
            }
            int proposed = c.proposedWindowSize();
            if (proposed < 1 || proposed > 127) {
                actions.add(() -> tx.owner.segmentationFailure(tx.peer.address, "window size " + proposed));
                abortToPeer(tx, AbortReason.WINDOW_SIZE_OUT_OF_RANGE, actions);
                finish(tx, new BACnetProtocolException("proposed window size out of range"), actions);
                return;
            }
            // A segmented answer also ends the sending of a segmented request.
            tx.sending = false;
            tx.reassembly = new ByteWriter(limits.maxReassemblyLength());
            tx.actualWindow = Math.min(proposed, limits.windowSize());
            tx.expectedSequence = 0;
        }
        if (seq != tx.expectedSequence) {
            // Not the next segment: discarded, and the timer is not reset.
            int last = (tx.expectedSequence - 1) & 0xFF;
            int first = (last - tx.sinceAck + 1) & 0xFF; // the first segment received since the last Segment-ACK
            boolean duplicate = ((seq - first) & 0xFF) < tx.sinceAck;
            if (duplicate && tx.duplicates < tx.actualWindow) {
                // The server sent again a segment of this window: no answer, or it sends each next segment twice.
                tx.duplicates++;
                return;
            }
            // A gap, a segment of an earlier window, or too many duplicates: negative ACK with the last segment
            // received in order. The server starts a new window after that segment.
            sendSegmentAck(tx, true, last, actions);
            tx.sinceAck = 0;
            tx.duplicates = 0;
            return;
        }
        tx.segments++;
        if (tx.segments > limits.maxSegmentsAccepted()) {
            overflow(tx, actions);
            return;
        }
        try {
            tx.reassembly.bytes(c.parameters());
        } catch (EncodeException e) {
            overflow(tx, actions);
            return;
        }
        tx.expectedSequence = (seq + 1) & 0xFF;
        tx.sinceAck++;
        boolean last = !c.moreFollows();
        if (seq == 0 || last || tx.sinceAck >= tx.actualWindow) {
            // Segment 0 is acknowledged at once: the sender waits for it (clause 5.4).
            sendSegmentAck(tx, false, seq, actions);
            tx.sinceAck = 0;
            tx.duplicates = 0;
        }
        if (last) {
            finish(tx, new Ack(tx.reassembly.toByteArray()), actions);
            return;
        }
        arm(tx, segmentWait);
    }

    private void overflow(Transaction tx, Actions actions) {
        actions.add(() -> tx.owner.segmentationFailure(tx.peer.address, "answer exceeds the reassembly bound"));
        abortToPeer(tx, AbortReason.BUFFER_OVERFLOW, actions);
        finish(tx, new BACnetAbortException(AbortReason.BUFFER_OVERFLOW, false), actions);
    }

    private void sendSegmentAck(Transaction tx, boolean negative, int seq, Actions actions) {
        byte[] datagram = Frames.unicast(tx.peer.address, false, tx.networkPriority,
                new Apdu.SegmentAck(negative, false, tx.invokeId, seq, tx.actualWindow));
        sendRaw(tx, datagram, actions);
    }

    private void abortToPeer(Transaction tx, AbortReason reason, Actions actions) {
        byte[] datagram = Frames.unicast(tx.peer.address, false, tx.networkPriority,
                new Apdu.Abort(false, tx.invokeId, (int) reason.value()));
        sendRaw(tx, datagram, actions);
    }

    private void sendRaw(Transaction tx, byte[] datagram, Actions actions) {
        BACnetAddress peer = tx.peer.address;
        Sender s = sender;
        if (s == null) {
            return;
        }
        actions.add(() -> {
            try {
                s.send(datagram, peer);
                tx.owner.sent();
            } catch (IOException | RuntimeException e) {
                tx.owner.sendFailed(peer, e instanceof IOException io ? io : new IOException(e));
            }
        });
    }

    /** Fails a transaction whose datagram could not be sent; {@code actions} is the list that is running. */
    private void sendFailed(Transaction tx, Exception e, Actions actions) {
        tx.owner.sendFailed(tx.peer.address, e instanceof IOException io ? io : new IOException(e));
        synchronized (lock) {
            finish(tx, new BACnetTransportException("send failed", e), actions);
        }
    }

    /** Under the lock: marks the transaction finished, frees its slot, starts the next queued one, completes it. */
    private void finish(Transaction tx, Object outcome, Actions actions) {
        if (tx.finished) {
            return;
        }
        release(tx, actions);
        if (outcome instanceof Ack) {
            tx.peer.consecutiveTimeouts = 0;
        } else if (!(outcome instanceof BACnetTimeoutException) && !(outcome instanceof BACnetClosedException)
                && !(outcome instanceof BACnetTransportException)) {
            // Any answer from the device shows it is alive.
            tx.peer.consecutiveTimeouts = 0;
        }
        removeIfIdle(tx.peer);
        actions.add(() -> complete(tx.future, outcome));
    }

    /** Under the lock: frees the transaction's resources and starts queued transactions. */
    private void release(Transaction tx, Actions actions) {
        tx.finished = true;
        disarm(tx);
        if (tx.sensitive) {
            // A send already in progress may go out zeroed: an invalid BVLC that the peer drops.
            Arrays.fill(tx.parameters, (byte) 0);
            if (tx.datagram != null) {
                Arrays.fill(tx.datagram, (byte) 0);
            }
        }
        Peer p = tx.peer;
        if (tx.invokeId >= 0) {
            if (p.byInvokeId[tx.invokeId] == tx) {
                p.byInvokeId[tx.invokeId] = null;
                p.inFlight--;
                inFlightTotal--;
            }
        } else if (p.queue.remove(tx)) {
            queuedTotal--;
        }
        startQueued(actions);
    }

    /** Under the lock: starts queued transactions while slots are free. */
    private void startQueued(Actions actions) {
        if (closed || sender == null) {
            return;
        }
        for (Peer p : peers.values()) {
            while (!p.queue.isEmpty() && canStart(p)) {
                Transaction next = p.queue.poll();
                queuedTotal--;
                if (!next.finished) {
                    start(next, actions);
                }
            }
        }
    }

    /**
     * Under the lock: forgets a peer without requests. A peer whose last requests timed out is kept for its circuit
     * breaker, but at most {@value #MAX_IDLE_PEERS} of them: over that, the oldest is forgotten.
     */
    private void removeIfIdle(Peer p) {
        if (p.idle()) {
            peers.remove(p.address);
        } else if (p.unused() && peers.size() > MAX_IDLE_PEERS) {
            // The peers passed over have requests, which the total limits bound.
            for (Iterator<Peer> i = peers.values().iterator(); i.hasNext(); ) {
                if (i.next().unused()) {
                    i.remove();
                    return;
                }
            }
        }
    }

    /** Test hook: the peers remembered. */
    int peers() {
        synchronized (lock) {
            return peers.size();
        }
    }

    private void complete(CompletableFuture<Ack> future, Object outcome) {
        Runnable r = outcome instanceof Ack ack
                ? () -> future.complete(ack)
                : () -> future.completeExceptionally((Throwable) outcome);
        try {
            callbackExecutor.execute(r);
        } catch (RejectedExecutionException e) {
            r.run();
        }
    }

    /** Called when a future completes by any path; releases the transaction if it is still active (cancellation). */
    private void onFutureDone(Transaction tx) {
        Actions actions = new Actions();
        synchronized (lock) {
            if (tx.finished) {
                return;
            }
            if (tx.reassembly != null || tx.sending) {
                abortToPeer(tx, AbortReason.OTHER, actions);
            }
            release(tx, actions);
            removeIfIdle(tx.peer);
        }
        actions.run();
    }

    /** Fails every pending and queued transaction (disconnect or close). */
    public void failAll(BACnetException reason) {
        failAll(reason, null);
    }

    /**
     * Fails the pending and queued transactions submitted with {@code owner} ({@code null}: of every owner); those of
     * the other roles of the node go on.
     */
    public void failAll(BACnetException reason, TsmEvents owner) {
        Actions actions = new Actions();
        synchronized (lock) {
            boolean wasClosed = closed;
            closed = true; // nothing queued is started while failing
            // Queued ones first: they hold no invoke id.
            for (Peer p : new ArrayList<>(peers.values())) {
                for (Transaction tx : new ArrayList<>(p.queue)) {
                    if (owner == null || tx.owner == owner) {
                        finish(tx, reason, actions);
                    }
                }
            }
            for (Peer p : new ArrayList<>(peers.values())) {
                for (Transaction tx : p.byInvokeId.clone()) {
                    if (tx != null && (owner == null || tx.owner == owner)) {
                        finish(tx, reason, actions);
                    }
                }
            }
            if (owner == null) {
                peers.clear();
                inFlightTotal = 0;
                queuedTotal = 0;
            }
            closed = wasClosed;
            startQueued(actions); // the other owners' requests take the freed slots
        }
        actions.run();
    }

    /** Confirmed requests of {@code owner} awaiting an answer. */
    public int inFlight(TsmEvents owner) {
        synchronized (lock) {
            int n = 0;
            for (Peer p : peers.values()) {
                for (Transaction tx : p.byInvokeId) {
                    if (tx != null && tx.owner == owner) {
                        n++;
                    }
                }
            }
            return n;
        }
    }

    /** Requests of {@code owner} waiting for a per-device slot. */
    public int queued(TsmEvents owner) {
        synchronized (lock) {
            int n = 0;
            for (Peer p : peers.values()) {
                for (Transaction tx : p.queue) {
                    if (tx.owner == owner) {
                        n++;
                    }
                }
            }
            return n;
        }
    }

    /** Refuses new transactions for good. */
    public void close() {
        synchronized (lock) {
            closed = true;
        }
    }
}
