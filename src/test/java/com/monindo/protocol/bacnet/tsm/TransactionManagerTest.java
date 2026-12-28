package com.monindo.protocol.bacnet.tsm;

import com.monindo.protocol.bacnet.apdu.ErrorCodec;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.monindo.protocol.bacnet.AbortReason;
import com.monindo.protocol.bacnet.BACnetAbortException;
import com.monindo.protocol.bacnet.BACnetAddress;
import com.monindo.protocol.bacnet.BACnetClosedException;
import com.monindo.protocol.bacnet.BACnetError;
import com.monindo.protocol.bacnet.BACnetErrorException;
import com.monindo.protocol.bacnet.BACnetOverloadException;
import com.monindo.protocol.bacnet.BACnetProtocolException;
import com.monindo.protocol.bacnet.BACnetRejectException;
import com.monindo.protocol.bacnet.BACnetTimeoutException;
import com.monindo.protocol.bacnet.BACnetTransportException;
import com.monindo.protocol.bacnet.ErrorClass;
import com.monindo.protocol.bacnet.ErrorCode;
import com.monindo.protocol.bacnet.RejectReason;
import com.monindo.protocol.bacnet.Segmentation;
import com.monindo.protocol.bacnet.apdu.Apdu;
import com.monindo.protocol.bacnet.apdu.ApduCodec;
import com.monindo.protocol.bacnet.codec.ByteReader;
import com.monindo.protocol.bacnet.codec.DecodeException;
import com.monindo.protocol.bacnet.kb.Requirement;
import com.monindo.protocol.bacnet.network.Npdu;
import com.monindo.protocol.bacnet.network.NpduCodec;
import com.monindo.protocol.bacnet.transport.Bvlc;
import com.monindo.protocol.bacnet.transport.BvlcCodec;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** The transaction state machine on its own: a capturing sender plays the network, the test plays the device. */
class TransactionManagerTest {

    private static final int READ_PROPERTY = 12;
    private static final Duration LONG = Duration.ofSeconds(30);

    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "tsm-test");
        t.setDaemon(true);
        return t;
    });
    private final List<byte[]> sent = Collections.synchronizedList(new ArrayList<>());
    private final List<String> events = Collections.synchronizedList(new ArrayList<>());
    private final BACnetAddress peer = address(47809);

    @AfterEach
    void stop() {
        scheduler.shutdownNow();
    }

    private static BACnetAddress address(int port) {
        return BACnetAddress.ip(InetAddress.getLoopbackAddress(), port);
    }

    private final TsmEvents recorder = new TsmEvents() {
        @Override
        public void retry(BACnetAddress p, int attempt) {
            events.add("retry " + attempt);
        }

        @Override
        public void timeout(BACnetAddress p) {
            events.add("timeout");
        }

        @Override
        public void unsolicitedResponse(BACnetAddress p, String what) {
            events.add("unsolicited " + what);
        }

        @Override
        public void serviceMismatch(BACnetAddress p, int expected, int received) {
            events.add("mismatch " + expected + "/" + received);
        }

        @Override
        public void segmentationFailure(BACnetAddress p, String what) {
            events.add("segmentation " + what);
        }

        @Override
        public void breaker(BACnetAddress p, boolean open) {
            events.add("breaker " + open);
        }

        @Override
        public void overload(BACnetAddress p, String what) {
            events.add("overload " + what);
        }

        @Override
        public void sent() {
        }

        @Override
        public void sendFailed(BACnetAddress p, Exception e) {
            events.add("sendFailed");
        }
    };

    private static TsmLimits limits(int maxSegments, int maxApdu, int window, int perDevice, int queued, int total,
                                    int breaker, Duration open) {
        return new TsmLimits(maxApdu, maxSegments, window, perDevice, queued, total, 32, 10_000, breaker, open,
                TsmLimits.DEFAULT_MAX_QUEUED_TOTAL);
    }

    private TransactionManager manager(TsmLimits limits, Duration timeout, int retries) {
        TransactionManager tm = new TransactionManager(limits, timeout, timeout, retries, scheduler, Runnable::run,
                recorder);
        tm.setSender((datagram, destination) -> sent.add(datagram));
        return tm;
    }

    private TransactionManager manager() {
        return manager(TsmLimits.defaults(), LONG, 0);
    }

    /** The APDU of a datagram the manager sent. */
    private static Apdu apdu(byte[] datagram) throws DecodeException {
        Bvlc bvlc = BvlcCodec.decode(datagram, datagram.length);
        Npdu npdu = NpduCodec.decode(new ByteReader(datagram, bvlc.npduOffset(), bvlc.npduLength()));
        return ApduCodec.decode(new ByteReader(datagram, npdu.payloadOffset(),
                npdu.payloadLength()));
    }

    private Apdu.ConfirmedRequest request(int index) throws DecodeException {
        return (Apdu.ConfirmedRequest) apdu(sent.get(index));
    }

    private static void await(BooleanSupplier condition) throws InterruptedException {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (!condition.getAsBoolean()) {
            assertThat(System.nanoTime() - end).as("condition reached in time").isNegative();
            Thread.onSpinWait();
            TimeUnit.MILLISECONDS.sleep(2);
        }
    }

    private static Throwable cause(CompletableFuture<?> f) {
        assertThat(f).isDone();
        try {
            f.get();
        } catch (ExecutionException e) {
            return e.getCause();
        } catch (InterruptedException e) {
            throw new AssertionError(e);
        }
        throw new AssertionError("completed normally");
    }

    private static Apdu.ComplexAck segment(int invokeId, int seq, boolean more, int window, byte[] data) {
        return new Apdu.ComplexAck(true, more, invokeId, seq, window, READ_PROPERTY, data);
    }

    @Test
    void simpleAndComplexAcksCompleteTheMatchingTransaction() throws Exception {
        TransactionManager tm = manager();
        CompletableFuture<TransactionManager.Ack> a = tm.submit(peer, READ_PROPERTY, new byte[] {1}, 1476);
        CompletableFuture<TransactionManager.Ack> b = tm.submit(peer, 15, new byte[] {2}, 1476);
        assertThat(tm.inFlight()).isEqualTo(2);
        Apdu.ConfirmedRequest ra = request(0);
        Apdu.ConfirmedRequest rb = request(1);
        assertThat(ra.serviceChoice()).isEqualTo(READ_PROPERTY);
        assertThat(rb.invokeId()).isNotEqualTo(ra.invokeId());

        tm.onResponse(peer, new Apdu.ComplexAck(false, false, ra.invokeId(), 0, 0, READ_PROPERTY, new byte[] {9}));
        tm.onResponse(peer, new Apdu.SimpleAck(rb.invokeId(), 15));
        assertThat(a.get().parameters()).containsExactly(9);
        assertThat(b.get().parameters()).isNull();
        assertThat(tm.inFlight()).isZero();

        // A late duplicate and an answer from another address are unsolicited.
        tm.onResponse(peer, new Apdu.SimpleAck(rb.invokeId(), 15));
        tm.onResponse(address(1), new Apdu.SimpleAck(rb.invokeId(), 15));
        assertThat(events).filteredOn(e -> e.startsWith("unsolicited")).hasSize(2);
    }

    @Test
    void aRequestCarriesTheNetworkPriorityOfItsCaller() throws Exception {
        TransactionManager tm = manager();
        tm.submit(peer, READ_PROPERTY, new byte[0], 1476);
        tm.submit(peer, READ_PROPERTY, new byte[0], 1476, Segmentation.UNKNOWN, false, recorder, 3);
        assertThat(networkPriority(0)).isZero();
        assertThat(networkPriority(1)).isEqualTo(3);
        assertThatThrownBy(() -> tm.submit(peer, READ_PROPERTY, new byte[0], 1476, Segmentation.UNKNOWN, false,
                recorder, 4)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Frames.unicast(peer, false, -1, new Apdu.SimpleAck(1, 15)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private int networkPriority(int index) throws DecodeException {
        byte[] datagram = sent.get(index);
        Bvlc bvlc = BvlcCodec.decode(datagram, datagram.length);
        return NpduCodec.decode(new ByteReader(datagram, bvlc.npduOffset(), bvlc.npduLength())).priority();
    }

    @Test
    void answersOfAnotherServiceAreRefusedAndTheTransactionStaysOpen() throws Exception {
        TransactionManager tm = manager();
        CompletableFuture<TransactionManager.Ack> f = tm.submit(peer, READ_PROPERTY, new byte[0], 1476);
        int id = request(0).invokeId();
        tm.onResponse(peer, new Apdu.SimpleAck(id, 15));
        tm.onResponse(peer, new Apdu.ComplexAck(false, false, id, 0, 0, 14, new byte[0]));
        tm.onResponse(peer, new Apdu.Error(id, 14, ErrorCodec.encodeError(
                new BACnetError(ErrorClass.OBJECT, ErrorCode.UNKNOWN_OBJECT))));
        assertThat(f).isNotDone();
        assertThat(events).containsExactly("mismatch 12/15", "mismatch 12/14", "mismatch 12/14");
        f.cancel(false);
        assertThat(tm.inFlight()).isZero();
    }

    @Test
    void errorRejectAndAbortFailTheRequest() throws Exception {
        TransactionManager tm = manager();
        List<CompletableFuture<TransactionManager.Ack>> fs = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            fs.add(tm.submit(peer, READ_PROPERTY, new byte[0], 1476));
        }
        int[] ids = new int[5];
        for (int i = 0; i < 5; i++) {
            ids[i] = request(i).invokeId();
        }
        tm.onResponse(peer, new Apdu.Error(ids[0], READ_PROPERTY, ErrorCodec.encodeError(
                new BACnetError(ErrorClass.PROPERTY, ErrorCode.UNKNOWN_PROPERTY))));
        tm.onResponse(peer, new Apdu.Error(ids[1], READ_PROPERTY, new byte[] {(byte) 0xFF}));
        tm.onResponse(peer, new Apdu.Reject(ids[2], 4));
        tm.onResponse(peer, new Apdu.Abort(true, ids[3], 4));
        // An Abort marked as coming from a client is not an answer to our request.
        tm.onResponse(peer, new Apdu.Abort(false, ids[4], 4));
        // This client never sends segmented requests, so a Segment-ACK is stray; so is a request PDU.
        tm.onResponse(peer, new Apdu.SegmentAck(false, true, ids[4], 0, 1));
        tm.onResponse(peer, new Apdu.ConfirmedRequest(false, false, false, 0, 5, ids[4], 0, 0, 12, new byte[0]));

        assertThat(cause(fs.get(0))).isInstanceOfSatisfying(BACnetErrorException.class,
                e -> assertThat(e.error().errorCode()).isEqualTo(ErrorCode.UNKNOWN_PROPERTY));
        assertThat(cause(fs.get(1))).isInstanceOf(BACnetProtocolException.class);
        assertThat(cause(fs.get(2))).isInstanceOfSatisfying(BACnetRejectException.class,
                e -> assertThat(e.reason()).isEqualTo(RejectReason.of(4)));
        assertThat(cause(fs.get(3))).isInstanceOfSatisfying(BACnetAbortException.class,
                e -> assertThat(e.fromServer()).isTrue());
        assertThat(fs.get(4)).isNotDone();
        assertThat(events).containsExactly("unsolicited client Abort", "unsolicited Segment-ACK",
                "unsolicited request PDU");
    }

    @Test
    void requestsLargerThanThePeerAcceptsAreRefused() {
        TransactionManager tm = manager();
        assertThat(cause(tm.submit(peer, READ_PROPERTY, new byte[60], 50)))
                .isInstanceOf(BACnetProtocolException.class);
        assertThat(cause(tm.submit(peer, READ_PROPERTY, new byte[1473], 65535)))
                .isInstanceOf(BACnetProtocolException.class);
        assertThat(sent).isEmpty();
    }

    @Test
    void withoutSenderOrAfterCloseNothingIsSent() {
        TransactionManager tm = manager();
        tm.setSender(null);
        assertThat(cause(tm.submit(peer, READ_PROPERTY, new byte[0], 1476)))
                .isInstanceOf(BACnetClosedException.class);
        tm.setSender((d, a) -> sent.add(d));
        tm.close();
        assertThat(cause(tm.submit(peer, READ_PROPERTY, new byte[0], 1476)))
                .isInstanceOf(BACnetClosedException.class);
        assertThat(sent).isEmpty();
    }

    @Test
    void aFailingSendFailsTheRequest() {
        TransactionManager tm = manager();
        tm.setSender((d, a) -> {
            throw new IOException("unreachable");
        });
        assertThat(cause(tm.submit(peer, READ_PROPERTY, new byte[0], 1476)))
                .isInstanceOf(BACnetTransportException.class);
        tm.setSender((d, a) -> {
            throw new IllegalStateException("broken");
        });
        assertThat(cause(tm.submit(peer, READ_PROPERTY, new byte[0], 1476)))
                .isInstanceOf(BACnetTransportException.class);
        assertThat(events).containsExactly("sendFailed", "sendFailed");
        assertThat(tm.inFlight()).isZero();
    }

    @Test
    void aLinkThatFailsUnderAFullQueueFailsEveryRequestWithoutDeepRecursion() {
        int queued = 4_000;
        TransactionManager tm = manager(limits(64, 1476, 16, 1, queued, 512, 0, LONG), LONG, 0);
        List<CompletableFuture<TransactionManager.Ack>> fs = new ArrayList<>();
        for (int i = 0; i <= queued; i++) {
            fs.add(tm.submit(peer, READ_PROPERTY, new byte[0], 1476));
        }
        List<Integer> depths = new ArrayList<>();
        tm.setSender((d, a) -> {
            depths.add(Thread.currentThread().getStackTrace().length);
            throw new IOException("network is down");
        });
        // The first answer frees the slot: every queued request is then started and fails to send.
        tm.onResponse(peer, new Apdu.SimpleAck(invokeIdOfFirstRequest(), READ_PROPERTY));

        assertThat(fs).allMatch(CompletableFuture::isDone);
        assertThat(tm.queued()).isZero();
        assertThat(tm.inFlight()).isZero();
        assertThat(depths).hasSize(queued);
        assertThat(depths.getLast()).isLessThanOrEqualTo(depths.getFirst());
    }

    private int invokeIdOfFirstRequest() {
        try {
            return request(0).invokeId();
        } catch (DecodeException e) {
            throw new AssertionError(e);
        }
    }

    @Test
    void timeoutsRetryThenFailAndOpenTheBreaker() throws Exception {
        TransactionManager tm = manager(limits(64, 1476, 16, 8, 64, 512, 2, LONG), Duration.ofMillis(20), 1);
        CompletableFuture<TransactionManager.Ack> first = tm.submit(peer, READ_PROPERTY, new byte[0], 1476);
        await(first::isDone);
        assertThat(cause(first)).isInstanceOfSatisfying(BACnetTimeoutException.class,
                e -> assertThat(e.attempts()).isEqualTo(2));
        assertThat(sent).hasSize(2);
        assertThat(request(1).invokeId()).isEqualTo(request(0).invokeId());

        CompletableFuture<TransactionManager.Ack> second = tm.submit(peer, READ_PROPERTY, new byte[0], 1476);
        await(second::isDone);
        assertThat(events).contains("retry 2", "timeout", "breaker true");

        // Open: requests fail at once, without a datagram.
        int before = sent.size();
        assertThat(cause(tm.submit(peer, READ_PROPERTY, new byte[0], 1476)))
                .isInstanceOf(BACnetOverloadException.class);
        assertThat(sent).hasSize(before);
        assertThat(events).contains("overload breaker open");
    }

    @Test
    void anExpiredBreakerLetsTheNextRequestThrough() throws Exception {
        TransactionManager tm = manager(limits(64, 1476, 16, 8, 64, 512, 1, Duration.ZERO), Duration.ofMillis(20), 0);
        CompletableFuture<TransactionManager.Ack> first = tm.submit(peer, READ_PROPERTY, new byte[0], 1476);
        await(first::isDone);
        assertThat(events).contains("breaker true");
        CompletableFuture<TransactionManager.Ack> next = tm.submit(peer, READ_PROPERTY, new byte[0], 1476);
        assertThat(events).contains("breaker false");
        tm.onResponse(peer, new Apdu.SimpleAck(request(1).invokeId(), READ_PROPERTY));
        assertThat(next.get().parameters()).isNull();
    }

    @Test
    void theQueueIsBoundedOverAllDevices() {
        TransactionManager tm = manager(limits(64, 1476, 16, 1, 8, 1, 5, LONG).withMaxQueuedTotal(2), LONG, 0);
        BACnetAddress other = address(47900);
        tm.submit(peer, READ_PROPERTY, new byte[0], 1476);
        tm.submit(peer, READ_PROPERTY, new byte[0], 1476);
        CompletableFuture<TransactionManager.Ack> waiting = tm.submit(other, READ_PROPERTY, new byte[0], 1476);
        assertThat(tm.queued()).isEqualTo(2);

        // A third device has an empty queue: only the total bound refuses it.
        CompletableFuture<TransactionManager.Ack> refused =
                tm.submit(address(47901), READ_PROPERTY, new byte[0], 1476);
        assertThat(cause(refused)).isInstanceOf(BACnetOverloadException.class)
                .hasMessage("more than 2 requests queued over all devices");
        assertThat(events).contains("overload total queue full");

        // A request that leaves the queue makes room for another.
        waiting.cancel(true);
        assertThat(tm.queued()).isEqualTo(1);
        assertThat(tm.submit(other, READ_PROPERTY, new byte[0], 1476)).isNotDone();
        assertThat(tm.queued()).isEqualTo(2);
    }

    @Test
    void perDeviceAndTotalCapsQueueThenRefuse() throws Exception {
        TransactionManager tm = manager(limits(64, 1476, 16, 2, 2, 3, 5, LONG), LONG, 0);
        List<CompletableFuture<TransactionManager.Ack>> fs = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            fs.add(tm.submit(peer, READ_PROPERTY, new byte[0], 1476));
        }
        assertThat(tm.inFlight()).isEqualTo(2);
        assertThat(tm.queued()).isEqualTo(2);
        assertThat(cause(tm.submit(peer, READ_PROPERTY, new byte[0], 1476)))
                .isInstanceOf(BACnetOverloadException.class);
        assertThat(events).contains("overload per-device queue full");

        // The total cap (3) lets one request of another device through, then queues.
        BACnetAddress other = address(47900);
        CompletableFuture<TransactionManager.Ack> o1 = tm.submit(other, READ_PROPERTY, new byte[0], 1476);
        CompletableFuture<TransactionManager.Ack> o2 = tm.submit(other, READ_PROPERTY, new byte[0], 1476);
        assertThat(tm.inFlight()).isEqualTo(3);
        assertThat(tm.queued()).isEqualTo(3);

        // A queued request cancelled before it starts leaves the queue.
        fs.get(3).cancel(false);
        assertThat(tm.queued()).isEqualTo(2);

        // An answer frees a slot: the next queued request starts.
        int sentBefore = sent.size();
        tm.onResponse(peer, new Apdu.SimpleAck(request(0).invokeId(), READ_PROPERTY));
        assertThat(fs.get(0)).isDone();
        assertThat(sent).hasSize(sentBefore + 1);
        assertThat(tm.inFlight()).isEqualTo(3);

        tm.failAll(new BACnetClosedException("closing"));
        assertThat(cause(fs.get(1))).isInstanceOf(BACnetClosedException.class);
        assertThat(cause(o1)).isInstanceOf(BACnetClosedException.class);
        assertThat(cause(o2)).isInstanceOf(BACnetClosedException.class);
        assertThat(tm.inFlight()).isZero();
        assertThat(tm.queued()).isZero();
        // failAll does not close: new requests are accepted again.
        assertThat(tm.submit(peer, READ_PROPERTY, new byte[0], 1476)).isNotDone();
    }

    @Test
    void segmentedAnswersAreReassembledAndAcknowledged() throws Exception {
        TransactionManager tm = manager(limits(64, 1476, 2, 8, 64, 512, 5, LONG), LONG, 0);
        CompletableFuture<TransactionManager.Ack> f = tm.submit(peer, READ_PROPERTY, new byte[0], 1476);
        int id = request(0).invokeId();
        tm.onResponse(peer, segment(id, 0, true, 4, new byte[] {1}));
        // Segment 0 is acknowledged at once, with the window reduced to ours (2).
        Apdu.SegmentAck ack0 = (Apdu.SegmentAck) apdu(sent.get(1));
        assertThat(ack0.negative()).isFalse();
        assertThat(ack0.sequenceNumber()).isZero();
        assertThat(ack0.actualWindowSize()).isEqualTo(2);

        // A gap gets a negative ACK naming the last segment received in order.
        tm.onResponse(peer, segment(id, 2, true, 4, new byte[] {3}));
        Apdu.SegmentAck nak = (Apdu.SegmentAck) apdu(sent.get(2));
        assertThat(nak.negative()).isTrue();
        assertThat(nak.sequenceNumber()).isZero();

        tm.onResponse(peer, segment(id, 1, true, 4, new byte[] {2}));
        assertThat(sent).hasSize(3);
        tm.onResponse(peer, segment(id, 2, true, 4, new byte[] {3}));
        assertThat(sent).hasSize(4);
        // A SimpleACK during reassembly does not end it.
        tm.onResponse(peer, new Apdu.SimpleAck(id, READ_PROPERTY));
        assertThat(f).isNotDone();
        tm.onResponse(peer, segment(id, 3, false, 4, new byte[] {4}));
        assertThat(f.get().parameters()).containsExactly(1, 2, 3, 4);
    }

    @Test
    @Requirement("REQ-SEG-010")
    void duplicateSegmentsOfTheWindowAreDiscardedWithoutAnAnswer() throws Exception {
        TransactionManager tm = manager(limits(64, 1476, 4, 8, 64, 512, 5, LONG), LONG, 0);
        CompletableFuture<TransactionManager.Ack> f = tm.submit(peer, READ_PROPERTY, new byte[0], 1476);
        int id = request(0).invokeId();
        for (int seq = 0; seq <= 3; seq++) {
            tm.onResponse(peer, segment(id, seq, true, 4, new byte[] {(byte) seq}));
        }
        assertThat(sent).hasSize(2); // the request and the ACK of segment 0

        // Segment 4, the last one of the window, did not arrive, and the server sends the window again.
        // Segments 1, 2 and 3 are duplicates: no answer. Then segment 4 completes the window.
        for (int seq = 1; seq <= 3; seq++) {
            tm.onResponse(peer, segment(id, seq, true, 4, new byte[] {99}));
        }
        assertThat(sent).hasSize(2);
        tm.onResponse(peer, segment(id, 4, true, 4, new byte[] {4}));
        assertThat(segmentAck(2).negative()).isFalse();
        assertThat(segmentAck(2).sequenceNumber()).isEqualTo(4);

        // A segment of a window that is already acknowledged: the server did not get the ACK. A negative ACK says
        // where the answer is.
        tm.onResponse(peer, segment(id, 1, true, 4, new byte[] {99}));
        assertThat(segmentAck(3).negative()).isTrue();
        assertThat(segmentAck(3).sequenceNumber()).isEqualTo(4);

        // As many duplicates as the window size get no answer; the next one gets one negative ACK.
        tm.onResponse(peer, segment(id, 5, true, 4, new byte[] {5}));
        tm.onResponse(peer, segment(id, 6, true, 4, new byte[] {6}));
        for (int i = 0; i < 4; i++) {
            tm.onResponse(peer, segment(id, 5 + i % 2, true, 4, new byte[] {99}));
        }
        assertThat(sent).hasSize(4);
        tm.onResponse(peer, segment(id, 5, true, 4, new byte[] {99}));
        assertThat(segmentAck(4).negative()).isTrue();
        assertThat(segmentAck(4).sequenceNumber()).isEqualTo(6);

        // A gap gets a negative ACK at once.
        tm.onResponse(peer, segment(id, 8, true, 4, new byte[] {99}));
        assertThat(segmentAck(5).negative()).isTrue();
        assertThat(segmentAck(5).sequenceNumber()).isEqualTo(6);

        // After a negative ACK the server starts a new window after segment 6: the next ACK is due at segment 10.
        for (int seq = 7; seq <= 9; seq++) {
            tm.onResponse(peer, segment(id, seq, true, 4, new byte[] {(byte) seq}));
        }
        assertThat(sent).hasSize(6);
        tm.onResponse(peer, segment(id, 10, true, 4, new byte[] {10}));
        assertThat(segmentAck(6).negative()).isFalse();
        assertThat(segmentAck(6).sequenceNumber()).isEqualTo(10);
        tm.onResponse(peer, segment(id, 11, false, 4, new byte[] {11}));
        assertThat(f.get().parameters()).containsExactly(0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11);
    }

    private Apdu.SegmentAck segmentAck(int index) throws DecodeException {
        return (Apdu.SegmentAck) apdu(sent.get(index));
    }

    @Test
    void segmentationErrorsAbortToThePeer() throws Exception {
        TransactionManager tm = manager(limits(2, 50, 16, 8, 64, 512, 5, LONG), LONG, 0);
        List<CompletableFuture<TransactionManager.Ack>> fs = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            fs.add(tm.submit(peer, READ_PROPERTY, new byte[0], 1476));
        }
        int[] ids = new int[4];
        for (int i = 0; i < 4; i++) {
            ids[i] = request(i).invokeId();
        }
        // Not starting with segment 0.
        tm.onResponse(peer, segment(ids[0], 1, true, 4, new byte[] {1}));
        // Proposed window out of range.
        tm.onResponse(peer, segment(ids[1], 0, true, 0, new byte[] {1}));
        // More segments than accepted (2).
        tm.onResponse(peer, segment(ids[2], 0, true, 4, new byte[] {1}));
        tm.onResponse(peer, segment(ids[2], 1, true, 4, new byte[] {1}));
        tm.onResponse(peer, segment(ids[2], 2, true, 4, new byte[] {1}));
        // More octets than the reassembly bound (2 × 50).
        tm.onResponse(peer, segment(ids[3], 0, true, 4, new byte[60]));
        tm.onResponse(peer, segment(ids[3], 1, true, 4, new byte[60]));

        assertThat(cause(fs.get(0))).isInstanceOf(BACnetProtocolException.class);
        assertThat(cause(fs.get(1))).isInstanceOf(BACnetProtocolException.class);
        assertThat(cause(fs.get(2))).isInstanceOfSatisfying(BACnetAbortException.class,
                e -> assertThat(e.reason()).isEqualTo(AbortReason.BUFFER_OVERFLOW));
        assertThat(cause(fs.get(3))).isInstanceOfSatisfying(BACnetAbortException.class,
                e -> assertThat(e.reason()).isEqualTo(AbortReason.BUFFER_OVERFLOW));
        List<Long> aborts = new ArrayList<>();
        for (byte[] d : sent) {
            if (apdu(d) instanceof Apdu.Abort a) {
                assertThat(a.fromServer()).isFalse();
                aborts.add((long) a.reason());
            }
        }
        assertThat(aborts).containsExactly(AbortReason.INVALID_APDU_IN_THIS_STATE.value(),
                AbortReason.WINDOW_SIZE_OUT_OF_RANGE.value(), AbortReason.BUFFER_OVERFLOW.value(),
                AbortReason.BUFFER_OVERFLOW.value());
        assertThat(events).filteredOn(e -> e.startsWith("segmentation")).hasSize(4);
    }

    @Test
    @Requirement("REQ-SEG-009")
    void theNextSegmentOfAnAnswerIsAwaitedForFourSegmentTimeouts() throws Exception {
        List<Long> delays = Collections.synchronizedList(new ArrayList<>());
        ScheduledThreadPoolExecutor recording = new ScheduledThreadPoolExecutor(1) {
            @Override
            public ScheduledFuture<?> schedule(Runnable command, long delay, TimeUnit unit) {
                delays.add(unit.toMillis(delay));
                return super.schedule(command, delay, unit);
            }
        };
        try {
            TransactionManager tm = new TransactionManager(TsmLimits.defaults(), Duration.ofSeconds(7),
                    Duration.ofSeconds(2), 0, recording, Runnable::run, recorder);
            tm.setSender((datagram, destination) -> sent.add(datagram));
            CompletableFuture<TransactionManager.Ack> read = tm.submit(peer, READ_PROPERTY, new byte[0], 1476);
            assertThat(delays).containsExactly(7000L); // the answer is awaited for the APDU timeout
            int invokeId = request(0).invokeId();
            tm.onResponse(peer, segment(invokeId, 0, true, 4, new byte[] {1}));
            tm.onResponse(peer, segment(invokeId, 1, true, 4, new byte[] {2}));
            // The segment timeout is 2 s. Each segment in order starts the wait again.
            assertThat(delays).containsExactly(7000L, 8000L, 8000L);
            // A segment that is discarded does not: a gap, then a segment that the answer already has.
            tm.onResponse(peer, segment(invokeId, 3, true, 4, new byte[] {4}));
            tm.onResponse(peer, segment(invokeId, 1, true, 4, new byte[] {2}));
            assertThat(delays).hasSize(3);
            tm.onResponse(peer, segment(invokeId, 2, false, 4, new byte[] {3}));
            assertThat(read.get(1, TimeUnit.SECONDS).parameters()).containsExactly(1, 2, 3);
        } finally {
            recording.shutdownNow();
        }
    }

    @Test
    void aStalledSegmentedAnswerTimesOutAndACancelledOneIsAborted() throws Exception {
        TransactionManager tm = manager(TsmLimits.defaults(), Duration.ofMillis(30), 0);
        CompletableFuture<TransactionManager.Ack> stalled = tm.submit(peer, READ_PROPERTY, new byte[0], 1476);
        tm.onResponse(peer, segment(request(0).invokeId(), 0, true, 4, new byte[] {1}));
        await(stalled::isDone);
        assertThat(cause(stalled)).isInstanceOf(BACnetTimeoutException.class);
        assertThat(events).contains("segmentation segment timeout");
        assertThat(apdu(sent.get(sent.size() - 1))).isInstanceOfSatisfying(Apdu.Abort.class,
                a -> assertThat((long) a.reason()).isEqualTo(AbortReason.TSM_TIMEOUT.value()));

        TransactionManager slow = manager();
        CompletableFuture<TransactionManager.Ack> cancelled = slow.submit(peer, READ_PROPERTY, new byte[0], 1476);
        int id = apdu(sent.get(sent.size() - 1)).invokeId();
        slow.onResponse(peer, segment(id, 0, true, 4, new byte[] {1}));
        cancelled.cancel(false);
        assertThat(apdu(sent.get(sent.size() - 1))).isInstanceOfSatisfying(Apdu.Abort.class,
                a -> assertThat((long) a.reason()).isEqualTo(AbortReason.OTHER.value()));
        assertThat(slow.inFlight()).isZero();
    }

    @Test
    void invokeIdsWrapAndStayUniquePerPeer() throws Exception {
        TransactionManager tm = manager(limits(64, 1476, 16, 300, 64, 1000, 5, LONG), LONG, 0);
        List<CompletableFuture<TransactionManager.Ack>> fs = new ArrayList<>();
        for (int i = 0; i < 260; i++) {
            fs.add(tm.submit(peer, READ_PROPERTY, new byte[0], 1476));
        }
        // At most 255 in flight per peer, whatever the configured cap, so a free id always exists.
        assertThat(tm.inFlight()).isEqualTo(255);
        assertThat(tm.queued()).isEqualTo(5);
        java.util.Set<Integer> ids = new java.util.HashSet<>();
        for (int i = 0; i < 255; i++) {
            ids.add(request(i).invokeId());
        }
        assertThat(ids).hasSize(255);
        tm.onResponse(peer, new Apdu.SimpleAck(request(7).invokeId(), READ_PROPERTY));
        assertThat(tm.inFlight()).isEqualTo(255);
        assertThat(tm.queued()).isEqualTo(4);
    }

    @Test
    void completionsFallBackToTheCallingThreadWhenTheExecutorRefuses() throws Exception {
        TransactionManager tm = new TransactionManager(TsmLimits.defaults(), LONG, LONG, 0, scheduler, r -> {
            throw new RejectedExecutionException("shut down");
        }, recorder);
        tm.setSender((d, a) -> sent.add(d));
        CompletableFuture<TransactionManager.Ack> f = tm.submit(peer, READ_PROPERTY, new byte[0], 1476);
        tm.onResponse(peer, new Apdu.SimpleAck(request(0).invokeId(), READ_PROPERTY));
        assertThat(f).isCompleted();
    }

    @Test
    void aShutDownSchedulerDoesNotLoseTheRequest() throws Exception {
        scheduler.shutdownNow();
        TransactionManager tm = manager();
        CompletableFuture<TransactionManager.Ack> f = tm.submit(peer, READ_PROPERTY, new byte[0], 1476);
        assertThat(sent).hasSize(1);
        tm.failAll(new BACnetClosedException("closing"));
        assertThat(cause(f)).isInstanceOf(BACnetClosedException.class);
    }

    @Test
    void limitsAreChecked() {
        assertThat(TsmLimits.defaults().maxReassemblyLength()).isEqualTo(64 * 1476);
        assertThatThrownBy(() -> new TsmLimits(1476, 64, 16, 8, 64, 512, 32, 10_000, 5, null, 4096))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> limits(Integer.MAX_VALUE, 1476, 16, 8, 64, 512, 5, LONG).maxReassemblyLength())
                .isInstanceOf(ArithmeticException.class);
    }

    @Test
    void framesCarryTheApduToUnicastAndBroadcastDestinations() throws Exception {
        byte[] uni = Frames.unicast(peer, true, new Apdu.SimpleAck(3, 12));
        assertThat(BvlcCodec.decode(uni, uni.length).function()).isEqualTo(Bvlc.ORIGINAL_UNICAST_NPDU);
        assertThat(apdu(uni)).isEqualTo(new Apdu.SimpleAck(3, 12));
        BACnetAddress remote = BACnetAddress.remote(new InetSocketAddress(InetAddress.getLoopbackAddress(), 47808),
                5, new byte[] {7});
        byte[] routed = Frames.unicast(remote, false, new Apdu.SimpleAck(3, 12));
        Bvlc bvlc = BvlcCodec.decode(routed, routed.length);
        Npdu npdu = NpduCodec.decode(new ByteReader(routed, bvlc.npduOffset(), bvlc.npduLength()));
        assertThat(npdu.destinationNet()).isEqualTo(5);
        for (boolean global : new boolean[] {true, false}) {
            byte[] b = Frames.broadcast(global, new Apdu.UnconfirmedRequest(8, new byte[0]));
            Bvlc bb = BvlcCodec.decode(b, b.length);
            assertThat(bb.function()).isEqualTo(Bvlc.ORIGINAL_BROADCAST_NPDU);
            Npdu bn = NpduCodec.decode(new ByteReader(b, bb.npduOffset(), bb.npduLength()));
            assertThat(bn.destinationNet()).isEqualTo(global ? Npdu.GLOBAL_BROADCAST : -1);
        }
    }

    private static boolean zeroed(byte[] b) {
        for (byte x : b) {
            if (x != 0) {
                return false;
            }
        }
        return true;
    }

    /** SEC-SECRET-001: a request carrying a password is overwritten once finished, whatever the outcome. */
    @Test
    void sensitiveRequestsAreOverwrittenOnceFinished() throws Exception {
        TransactionManager tm = manager(limits(64, 1476, 1, 1, 4, 8, 10, Duration.ofSeconds(1)), LONG, 0);
        byte[] answered = {1, 2, 3};
        byte[] queued = {4, 5, 6};
        byte[] plain = {7, 8, 9};
        CompletableFuture<TransactionManager.Ack> a = tm.submit(peer, 17, answered, 1476, true);
        CompletableFuture<TransactionManager.Ack> q = tm.submit(peer, 20, queued, 1476, true);
        assertThat(sent).hasSize(1);
        byte[] datagram = sent.get(0);
        assertThat(zeroed(datagram)).isFalse();

        // Answered: the parameters and the datagram kept for retries are overwritten.
        tm.onResponse(peer, new Apdu.SimpleAck(request(0).invokeId(), 17));
        assertThat(a).isCompleted();
        assertThat(answered).containsOnly(0);
        assertThat(zeroed(datagram)).isTrue();

        // Started from the queue, then cancelled by the caller.
        await(() -> sent.size() == 2);
        byte[] second = sent.get(1);
        q.cancel(false);
        assertThat(queued).containsOnly(0);
        assertThat(zeroed(second)).isTrue();

        // Failed by a disconnect.
        byte[] failed = {1, 1};
        CompletableFuture<TransactionManager.Ack> f = tm.submit(peer, 17, failed, 1476, true);
        tm.failAll(new com.monindo.protocol.bacnet.BACnetClosedException("test"));
        assertThat(cause(f)).isInstanceOf(com.monindo.protocol.bacnet.BACnetClosedException.class);
        assertThat(failed).containsOnly(0);

        // Timed out.
        TransactionManager quick = manager(TsmLimits.defaults(), Duration.ofMillis(20), 0);
        byte[] timedOut = {2, 2};
        CompletableFuture<TransactionManager.Ack> t = quick.submit(peer, 17, timedOut, 1476, true);
        await(t::isDone);
        assertThat(timedOut).containsOnly(0);

        // Other requests are left alone.
        CompletableFuture<TransactionManager.Ack> p = tm.submit(peer, 12, plain, 1476);
        tm.onResponse(peer, new Apdu.SimpleAck(request(sent.size() - 1).invokeId(), 12));
        assertThat(p).isCompleted();
        assertThat(plain).containsExactly(7, 8, 9);
        assertThat(zeroed(sent.get(sent.size() - 1))).isFalse();
    }

    // ---- segmented requests ---------------------------------------------------------------------------------------

    private static final int WRITE_PROPERTY_MULTIPLE = 16;

    private static byte[] pattern(int length) {
        byte[] b = new byte[length];
        for (int i = 0; i < length; i++) {
            b[i] = (byte) (i * 7 + 1);
        }
        return b;
    }

    /** The segmented requests sent from index {@code from}, in order. */
    private List<Apdu.ConfirmedRequest> segmentsFrom(int from) throws DecodeException {
        List<Apdu.ConfirmedRequest> out = new ArrayList<>();
        for (int i = from; i < sent.size(); i++) {
            if (apdu(sent.get(i)) instanceof Apdu.ConfirmedRequest r) {
                out.add(r);
            }
        }
        return out;
    }

    private static Apdu.SegmentAck serverAck(int invokeId, int seq, int window) {
        return new Apdu.SegmentAck(false, true, invokeId, seq, window);
    }

    @Test
    void largeRequestsAreSentInTheWindowsTheServerGrants() throws Exception {
        TransactionManager tm = manager(limits(64, 1476, 4, 8, 64, 512, 5, LONG), LONG, 0);
        byte[] params = pattern(200);
        // 50-octet APDUs carry 44 octets of a segmented request: 5 segments.
        CompletableFuture<TransactionManager.Ack> f = tm.submit(peer, WRITE_PROPERTY_MULTIPLE, params, 50,
                Segmentation.BOTH, false);
        assertThat(sent).hasSize(1);
        Apdu.ConfirmedRequest first = request(0);
        int id = first.invokeId();
        assertThat(first.segmented()).isTrue();
        assertThat(first.moreFollows()).isTrue();
        assertThat(first.segmentedResponseAccepted()).isTrue();
        assertThat(first.sequenceNumber()).isZero();
        assertThat(first.proposedWindowSize()).isEqualTo(4);
        assertThat(first.parameters()).hasSize(44);
        assertThat(sent.get(0).length).isLessThanOrEqualTo(50 + 4 + 2);

        // Segment 0 goes alone; the server's first Segment-ACK grants a window of 2.
        tm.onResponse(peer, serverAck(id, 0, 2));
        assertThat(sent).hasSize(3);
        tm.onResponse(peer, serverAck(id, 2, 2));
        assertThat(sent).hasSize(5);
        tm.onResponse(peer, serverAck(id, 4, 2));
        assertThat(sent).hasSize(5);
        assertThat(f).isNotDone();

        List<Apdu.ConfirmedRequest> segments = segmentsFrom(0);
        assertThat(segments).extracting(Apdu.ConfirmedRequest::sequenceNumber).containsExactly(0, 1, 2, 3, 4);
        assertThat(segments).extracting(Apdu.ConfirmedRequest::moreFollows)
                .containsExactly(true, true, true, true, false);
        assertThat(segments).allSatisfy(r -> {
            assertThat(r.invokeId()).isEqualTo(id);
            assertThat(r.serviceChoice()).isEqualTo(WRITE_PROPERTY_MULTIPLE);
        });
        java.io.ByteArrayOutputStream joined = new java.io.ByteArrayOutputStream();
        for (Apdu.ConfirmedRequest r : segments) {
            joined.writeBytes(r.parameters());
        }
        assertThat(joined.toByteArray()).isEqualTo(params);

        tm.onResponse(peer, new Apdu.SimpleAck(id, WRITE_PROPERTY_MULTIPLE));
        assertThat(f.get().parameters()).isNull();
        assertThat(tm.inFlight()).isZero();
    }

    @Test
    @Requirement("REQ-SEG-011")
    void aSegmentAckThatAcknowledgesNothingNewSendsNothing() throws Exception {
        TransactionManager tm = manager(limits(64, 1476, 4, 8, 64, 512, 5, LONG), LONG, 1);
        CompletableFuture<TransactionManager.Ack> f = tm.submit(peer, WRITE_PROPERTY_MULTIPLE, pattern(200), 50,
                Segmentation.RECEIVE, false);
        int id = request(0).invokeId();
        tm.onResponse(peer, serverAck(id, 0, 4));
        assertThat(segmentsFrom(1)).extracting(Apdu.ConfirmedRequest::sequenceNumber).containsExactly(1, 2, 3, 4);

        // The same positive ACK again, then the negative ACKs of a server that did not get segment 1 and answers
        // segments 2, 3 and 4. Each one names segment 0 and acknowledges nothing new: nothing is sent.
        int mark = sent.size();
        tm.onResponse(peer, serverAck(id, 0, 4));
        for (int i = 0; i < 3; i++) {
            tm.onResponse(peer, new Apdu.SegmentAck(true, true, id, 0, 4));
        }
        assertThat(sent).hasSize(mark);
        assertThat(events).noneMatch(e -> e.startsWith("retry"));
        assertThat(f).isNotDone();

        // Segment 3 did not arrive: a negative ACK that names segment 2 resends segments 3 and 4, and is no retry.
        // The negative ACK that the server sent for segment 4 follows: it sends nothing.
        tm.onResponse(peer, new Apdu.SegmentAck(true, true, id, 2, 4));
        tm.onResponse(peer, new Apdu.SegmentAck(true, true, id, 2, 4));
        assertThat(segmentsFrom(mark)).extracting(Apdu.ConfirmedRequest::sequenceNumber).containsExactly(3, 4);
        assertThat(events).noneMatch(e -> e.startsWith("retry"));
        assertThat(f).isNotDone();

        tm.onResponse(peer, serverAck(id, 4, 4));
        tm.onResponse(peer, new Apdu.SimpleAck(id, WRITE_PROPERTY_MULTIPLE));
        assertThat(f.get().parameters()).isNull();
        assertThat(events).noneMatch(e -> e.startsWith("segmentation"));
    }

    @Test
    @Requirement("REQ-SEG-011")
    void duplicateSegmentAcksGiveNoRetryAndTheSegmentTimeoutResendsThenAborts() throws Exception {
        TransactionManager tm = manager(limits(64, 1476, 4, 8, 64, 512, 5, LONG), Duration.ofMillis(300), 1);
        CompletableFuture<TransactionManager.Ack> f = tm.submit(peer, WRITE_PROPERTY_MULTIPLE, pattern(200), 50,
                Segmentation.RECEIVE, false);
        int id = request(0).invokeId();
        tm.onResponse(peer, serverAck(id, 0, 4));
        for (int i = 0; i < 6; i++) {
            tm.onResponse(peer, new Apdu.SegmentAck(true, true, id, 0, 4));
        }
        assertThat(segmentsFrom(0)).extracting(Apdu.ConfirmedRequest::sequenceNumber).containsExactly(0, 1, 2, 3, 4);
        assertThat(f).isNotDone();
        // The segment timer sends the window again, which is the one retry, then ends the request.
        await(f::isDone);
        assertThat(cause(f)).isInstanceOf(BACnetTimeoutException.class);
        assertThat(segmentsFrom(0)).extracting(Apdu.ConfirmedRequest::sequenceNumber)
                .containsExactly(0, 1, 2, 3, 4, 1, 2, 3, 4);
        assertThat(apdu(sent.get(sent.size() - 1))).isInstanceOfSatisfying(Apdu.Abort.class, a -> {
            assertThat(a.fromServer()).isFalse();
            assertThat((long) a.reason()).isEqualTo(AbortReason.TSM_TIMEOUT.value());
        });
        assertThat(events).anyMatch(e -> e.startsWith("segmentation segmented request stalled"));
    }

    @Test
    void segmentTimeoutsResendThenAbort() throws Exception {
        TransactionManager tm = manager(TsmLimits.defaults(), Duration.ofMillis(30), 1);
        CompletableFuture<TransactionManager.Ack> f = tm.submit(peer, WRITE_PROPERTY_MULTIPLE, pattern(80), 50,
                Segmentation.BOTH, false);
        await(f::isDone);
        assertThat(cause(f)).isInstanceOf(BACnetTimeoutException.class);
        List<Apdu.ConfirmedRequest> segments = segmentsFrom(0);
        assertThat(segments).extracting(Apdu.ConfirmedRequest::sequenceNumber).containsExactly(0, 0);
        assertThat(apdu(sent.get(sent.size() - 1))).isInstanceOfSatisfying(Apdu.Abort.class,
                a -> assertThat((long) a.reason()).isEqualTo(AbortReason.TSM_TIMEOUT.value()));
    }

    @Test
    void aFullyAcknowledgedRequestWaitsOneApduTimeoutWithoutResending() throws Exception {
        TransactionManager tm = manager(TsmLimits.defaults(), Duration.ofMillis(60), 3);
        CompletableFuture<TransactionManager.Ack> f = tm.submit(peer, WRITE_PROPERTY_MULTIPLE, pattern(80), 50,
                Segmentation.BOTH, false);
        int id = request(0).invokeId();
        tm.onResponse(peer, serverAck(id, 0, 16));
        tm.onResponse(peer, serverAck(id, 1, 16));
        await(f::isDone);
        assertThat(cause(f)).isInstanceOf(BACnetTimeoutException.class);
        assertThat(segmentsFrom(0)).extracting(Apdu.ConfirmedRequest::sequenceNumber).containsExactly(0, 1);
        assertThat(events).contains("timeout");
    }

    @Test
    void strayAcksAreIgnoredAndAServerAbortFailsTheRequest() throws Exception {
        TransactionManager tm = manager(limits(64, 1476, 4, 8, 64, 512, 5, LONG), LONG, 0);
        CompletableFuture<TransactionManager.Ack> f = tm.submit(peer, WRITE_PROPERTY_MULTIPLE, pattern(200), 50,
                Segmentation.BOTH, false);
        int id = request(0).invokeId();
        // Not from a server, outside the window, and a window of 0.
        tm.onResponse(peer, new Apdu.SegmentAck(false, false, id, 0, 4));
        tm.onResponse(peer, serverAck(id, 9, 4));
        assertThat(sent).hasSize(1);
        assertThat(events).filteredOn(e -> e.equals("unsolicited Segment-ACK")).hasSize(2);
        tm.onResponse(peer, serverAck(id, 0, 2));
        tm.onResponse(peer, new Apdu.Abort(true, id, (int) AbortReason.SEGMENTATION_NOT_SUPPORTED.value()));
        assertThat(cause(f)).isInstanceOfSatisfying(BACnetAbortException.class,
                e -> assertThat(e.reason()).isEqualTo(AbortReason.SEGMENTATION_NOT_SUPPORTED));

        CompletableFuture<TransactionManager.Ack> g = tm.submit(peer, WRITE_PROPERTY_MULTIPLE, pattern(200), 50,
                Segmentation.BOTH, false);
        int id2 = apdu(sent.get(sent.size() - 1)).invokeId();
        tm.onResponse(peer, serverAck(id2, 0, 0));
        assertThat(cause(g)).isInstanceOf(BACnetProtocolException.class);
        assertThat(apdu(sent.get(sent.size() - 1))).isInstanceOfSatisfying(Apdu.Abort.class,
                a -> assertThat((long) a.reason()).isEqualTo(AbortReason.WINDOW_SIZE_OUT_OF_RANGE.value()));

        // A cancelled request being sent is aborted toward the server.
        CompletableFuture<TransactionManager.Ack> h = tm.submit(peer, WRITE_PROPERTY_MULTIPLE, pattern(200), 50,
                Segmentation.BOTH, false);
        h.cancel(false);
        assertThat(apdu(sent.get(sent.size() - 1))).isInstanceOfSatisfying(Apdu.Abort.class,
                a -> assertThat((long) a.reason()).isEqualTo(AbortReason.OTHER.value()));
        assertThat(tm.inFlight()).isZero();
    }

    @Test
    void segmentedRequestsNeedAPeerThatReceivesThemAndRespectTheSegmentBound() {
        TransactionManager tm = manager(limits(4, 1476, 4, 8, 64, 512, 5, LONG), LONG, 0);
        for (Segmentation s : List.of(Segmentation.NONE, Segmentation.TRANSMIT, Segmentation.UNKNOWN)) {
            assertThat(cause(tm.submit(peer, WRITE_PROPERTY_MULTIPLE, pattern(200), 50, s, false)))
                    .isInstanceOf(BACnetProtocolException.class);
        }
        // 5 segments needed, 4 allowed.
        assertThat(cause(tm.submit(peer, WRITE_PROPERTY_MULTIPLE, pattern(200), 50, Segmentation.BOTH, false)))
                .isInstanceOf(BACnetProtocolException.class).hasMessageContaining("segments");
        assertThat(sent).isEmpty();
        // 4 segments fit.
        assertThat(tm.submit(peer, WRITE_PROPERTY_MULTIPLE, pattern(176), 50, Segmentation.BOTH, false)).isNotDone();
        assertThat(sent).hasSize(1);
        assertThat(Segmentation.BOTH.canReceive()).isTrue();
        assertThat(Segmentation.RECEIVE.canReceive()).isTrue();
        assertThat(Segmentation.TRANSMIT.canReceive()).isFalse();
    }

    /** The largest request: 64 segments (the most max-segments-accepted can say), so sequence numbers never wrap. */
    @Test
    void theLargestSegmentedRequestGoesThroughInWindows() throws Exception {
        TransactionManager tm = manager(limits(64, 1476, 16, 8, 64, 512, 5, LONG), LONG, 0);
        byte[] params = pattern(64 * 44);
        CompletableFuture<TransactionManager.Ack> f = tm.submit(peer, WRITE_PROPERTY_MULTIPLE, params, 50,
                Segmentation.BOTH, false);
        int id = request(0).invokeId();
        int read = 0;
        List<Apdu.ConfirmedRequest> all = new ArrayList<>();
        while (all.size() < 64) {
            List<Apdu.ConfirmedRequest> batch = segmentsFrom(read);
            read = sent.size();
            assertThat(batch).isNotEmpty();
            all.addAll(batch);
            // The server offers 127; the window stays at ours (16).
            assertThat(batch.size()).isLessThanOrEqualTo(16);
            tm.onResponse(peer, serverAck(id, batch.get(batch.size() - 1).sequenceNumber(), 127));
        }
        for (int i = 0; i < all.size(); i++) {
            assertThat(all.get(i).sequenceNumber()).isEqualTo(i);
        }
        java.io.ByteArrayOutputStream joined = new java.io.ByteArrayOutputStream();
        all.forEach(r -> joined.writeBytes(r.parameters()));
        assertThat(joined.toByteArray()).isEqualTo(params);
        tm.onResponse(peer, new Apdu.SimpleAck(id, WRITE_PROPERTY_MULTIPLE));
        assertThat(f).isCompleted();
    }

    @Test
    void sensitiveSegmentedRequestsAreOverwritten() throws Exception {
        TransactionManager tm = new TransactionManager(TsmLimits.defaults(), LONG, LONG, 0, scheduler, Runnable::run,
                recorder);
        List<byte[]> originals = Collections.synchronizedList(new ArrayList<>());
        tm.setSender((datagram, destination) -> {
            sent.add(datagram.clone());
            originals.add(datagram);
        });
        byte[] params = pattern(80);
        CompletableFuture<TransactionManager.Ack> f = tm.submit(peer, 17, params, 50, Segmentation.BOTH, true);
        int id = request(0).invokeId();
        tm.onResponse(peer, serverAck(id, 0, 4));
        tm.onResponse(peer, serverAck(id, 1, 4));
        tm.onResponse(peer, new Apdu.SimpleAck(id, 17));
        assertThat(f).isCompleted();
        assertThat(params).containsOnly(0);
        assertThat(originals).hasSize(2).allSatisfy(d -> assertThat(zeroed(d)).isTrue());
    }

    @Test
    void theNextRequestToAnIdlePeerNeverReusesTheInvokeId() throws Exception {
        TransactionManager tm = manager();
        java.util.Set<Integer> ids = new java.util.HashSet<>();
        for (int i = 0; i < 256; i++) {
            tm.submit(peer, READ_PROPERTY, new byte[0], 1476);
            int id = request(i).invokeId();
            ids.add(id);
            tm.onResponse(peer, new Apdu.SimpleAck(id, READ_PROPERTY));
        }
        assertThat(ids).hasSize(256);
    }

    @Test
    void failingOneOwnersRequestsLeavesTheOthers() throws Exception {
        TransactionManager tm = manager();
        List<String> others = Collections.synchronizedList(new ArrayList<>());
        TsmEvents other = new TsmEvents() {
            @Override
            public void retry(BACnetAddress p, int attempt) {
            }

            @Override
            public void timeout(BACnetAddress p) {
            }

            @Override
            public void unsolicitedResponse(BACnetAddress p, String what) {
            }

            @Override
            public void serviceMismatch(BACnetAddress p, int expected, int received) {
                others.add("mismatch");
            }

            @Override
            public void segmentationFailure(BACnetAddress p, String what) {
            }

            @Override
            public void breaker(BACnetAddress p, boolean open) {
            }

            @Override
            public void overload(BACnetAddress p, String what) {
            }

            @Override
            public void sent() {
                others.add("sent");
            }

            @Override
            public void sendFailed(BACnetAddress p, Exception e) {
            }
        };
        CompletableFuture<TransactionManager.Ack> mine = tm.submit(peer, READ_PROPERTY, new byte[0], 1476);
        CompletableFuture<TransactionManager.Ack> theirs = tm.submit(peer, READ_PROPERTY, new byte[0], 1476,
                com.monindo.protocol.bacnet.Segmentation.UNKNOWN, false, other);
        assertThat(tm.inFlight(recorder)).isEqualTo(1);
        assertThat(tm.inFlight(other)).isEqualTo(1);
        assertThat(tm.queued(other)).isZero();
        tm.onResponse(peer, new Apdu.SimpleAck(request(1).invokeId(), 15));
        assertThat(others).contains("sent", "mismatch");

        tm.failAll(new BACnetClosedException("one role closed"), other);
        assertThat(theirs).isCompletedExceptionally();
        assertThat(mine).isNotDone();
        tm.failAll(new BACnetClosedException("all"));
        assertThat(mine).isCompletedExceptionally();
    }

    /** Records each timer; the test fires it, also when it was cancelled, as a timer that already waits for the lock. */
    private static final class Timers extends ScheduledThreadPoolExecutor {
        final List<Runnable> tasks = new ArrayList<>();
        final List<ScheduledFuture<?>> futures = new ArrayList<>();

        Timers() {
            super(1);
        }

        @Override
        public ScheduledFuture<?> schedule(Runnable command, long delay, TimeUnit unit) {
            tasks.add(command);
            ScheduledFuture<?> f = super.schedule(() -> { }, 1, TimeUnit.DAYS);
            futures.add(f);
            return f;
        }

        long armed() {
            return futures.stream().filter(f -> !f.isDone()).count();
        }
    }

    @Test
    void aTimerThatWasReplacedDoesNotEndASegmentedAnswer() throws Exception {
        Timers timers = new Timers();
        try {
            TransactionManager tm = new TransactionManager(TsmLimits.defaults(), LONG, LONG, 0, timers, Runnable::run,
                    recorder);
            tm.setSender((datagram, destination) -> sent.add(datagram));
            CompletableFuture<TransactionManager.Ack> f = tm.submit(peer, READ_PROPERTY, new byte[0], 1476);
            int id = request(0).invokeId();
            tm.onResponse(peer, segment(id, 0, true, 4, new byte[] {1}));
            timers.tasks.get(0).run(); // the APDU timer had fired just before the segment came
            assertThat(f).isNotDone();
            tm.onResponse(peer, segment(id, 1, false, 4, new byte[] {2}));
            assertThat(f.get().parameters()).containsExactly(1, 2);
            assertThat(timers.armed()).isZero();
        } finally {
            timers.shutdownNow();
        }
    }

    @Test
    void anAnswerThatBeginsDuringARetryStopsTheRetryAndKeepsOneTimer() throws Exception {
        Timers timers = new Timers();
        try {
            TransactionManager[] tm = new TransactionManager[1];
            TsmEvents answersOnRetry = (TsmEvents) java.lang.reflect.Proxy.newProxyInstance(
                    TsmEvents.class.getClassLoader(), new Class<?>[] {TsmEvents.class}, (proxy, method, args) -> {
                        if (method.getName().equals("retry")) {
                            tm[0].onResponse(peer, segment(request(0).invokeId(), 0, true, 4, new byte[] {1}));
                        }
                        return null;
                    });
            tm[0] = new TransactionManager(TsmLimits.defaults(), LONG, LONG, 1, timers, Runnable::run, answersOnRetry);
            tm[0].setSender((datagram, destination) -> sent.add(datagram));
            CompletableFuture<TransactionManager.Ack> f = tm[0].submit(peer, READ_PROPERTY, new byte[0], 1476);
            int id = request(0).invokeId();
            timers.tasks.get(0).run();
            assertThat(sent).as("the request and the Segment-ACK, no second request").hasSize(2);
            assertThat(timers.futures.subList(1, timers.futures.size())).filteredOn(t -> !t.isDone()).hasSize(1);
            tm[0].onResponse(peer, segment(id, 1, false, 4, new byte[] {2}));
            assertThat(f.get().parameters()).containsExactly(1, 2);
        } finally {
            timers.shutdownNow();
        }
    }

    @Test
    void theFailuresOfDevicesThatNeverAnswerAreRememberedUpToALimit() {
        Timers timers = new Timers();
        try {
            TransactionManager tm = new TransactionManager(TsmLimits.defaults(), LONG, LONG, 0, timers, Runnable::run,
                    recorder);
            tm.setSender((datagram, destination) -> { });
            for (int i = 0; i < TransactionManager.MAX_IDLE_PEERS + 10; i++) {
                CompletableFuture<TransactionManager.Ack> f = tm.submit(address(1 + i), READ_PROPERTY, new byte[0],
                        1476);
                timers.tasks.remove(0).run();
                assertThat(f).isCompletedExceptionally();
            }
            assertThat(tm.peers()).isEqualTo(TransactionManager.MAX_IDLE_PEERS);
        } finally {
            timers.shutdownNow();
        }
    }
}
