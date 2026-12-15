package com.monindo.protocol.bacnet.node.internal;

import com.monindo.protocol.bacnet.BACnetClosedException;
import com.monindo.protocol.bacnet.BACnetException;
import com.monindo.protocol.bacnet.BACnetOverloadException;
import com.monindo.protocol.bacnet.BACnetProtocolException;
import com.monindo.protocol.bacnet.BACnetTimeoutException;
import com.monindo.protocol.bacnet.BACnetTransportException;
import com.monindo.protocol.bacnet.transport.Bvlc;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * The BBMD management requests this node sends. A BVLC message has no invoke id: an answer belongs to the request
 * that was sent to its source and that expects its function or result code, so only one request of each function can
 * be outstanding to one BBMD. At most {@value #MAX_PENDING} are outstanding.
 */
final class BvlcRequests {

    private static final int MAX_PENDING = 16;

    interface Output {
        void send(byte[] datagram, InetSocketAddress destination) throws IOException;
    }

    private static final class Pending {
        final InetSocketAddress bbmd;
        final byte[] datagram;
        final int ackFunction;
        final int nak;
        final CompletableFuture<byte[]> future = new CompletableFuture<>();
        int attempt;
        ScheduledFuture<?> timer;

        Pending(InetSocketAddress bbmd, byte[] datagram, int ackFunction, int nak) {
            this.bbmd = bbmd;
            this.datagram = datagram;
            this.ackFunction = ackFunction;
            this.nak = nak;
        }
    }

    private final Duration answerTimeout;
    private final int retries;
    private final ScheduledExecutorService scheduler;
    private final Executor callbacks;
    private final Output output;
    private final List<Pending> pending = new ArrayList<>(); // guarded by this

    BvlcRequests(Duration answerTimeout, int retries, ScheduledExecutorService scheduler, Executor callbacks,
                 Output output) {
        this.answerTimeout = answerTimeout;
        this.retries = retries;
        this.scheduler = scheduler;
        this.callbacks = callbacks;
        this.output = output;
    }

    /**
     * Sends {@code datagram} and completes with the payload of the answer.
     *
     * @param ackFunction the function of the answer, or {@link Bvlc#RESULT} when success is a BVLC-Result 0x0000
     * @param nak         the result code that refuses this request
     */
    synchronized CompletableFuture<byte[]> submit(InetSocketAddress bbmd, byte[] datagram, int ackFunction, int nak) {
        if (pending.size() >= MAX_PENDING
                || pending.stream().anyMatch(p -> p.bbmd.equals(bbmd) && p.nak == nak)) {
            return CompletableFuture.failedFuture(
                    new BACnetOverloadException("a BBMD management request of this kind is already outstanding"));
        }
        Pending p = new Pending(bbmd, datagram, ackFunction, nak);
        pending.add(p);
        transmit(p);
        return p.future;
    }

    /** A BVLC-Result from {@code source}; returns whether it answered a request. */
    synchronized boolean onResult(InetSocketAddress source, int code) {
        for (Pending p : pending) {
            if (p.bbmd.equals(source)) {
                if (code == p.nak) {
                    finish(p, null, new BACnetProtocolException("the BBMD refused (result " + code + ")"));
                    return true;
                }
                if (code == 0 && p.ackFunction == Bvlc.RESULT) {
                    finish(p, new byte[0], null);
                    return true;
                }
            }
        }
        return false;
    }

    /** A table Ack from {@code source}. */
    synchronized void onAck(InetSocketAddress source, int function, byte[] data, int length) {
        for (Pending p : pending) {
            if (p.bbmd.equals(source) && p.ackFunction == function) {
                finish(p, Arrays.copyOfRange(data, Bvlc.HEADER_LENGTH, length), null);
                return;
            }
        }
    }

    synchronized void failAll() {
        while (!pending.isEmpty()) {
            finish(pending.getFirst(), null, new BACnetClosedException("the node stopped"));
        }
    }

    private void transmit(Pending p) {
        try {
            output.send(p.datagram, p.bbmd);
            p.timer = scheduler.schedule(() -> unanswered(p), answerTimeout.toMillis(), TimeUnit.MILLISECONDS);
        } catch (IOException e) {
            finish(p, null, new BACnetTransportException("send failed", e));
        } catch (RejectedExecutionException e) {
            finish(p, null, new BACnetClosedException("the scheduler refused the timer"));
        }
    }

    private synchronized void unanswered(Pending p) {
        if (!pending.contains(p)) {
            return;
        }
        if (p.attempt++ < retries) {
            transmit(p);
        } else {
            finish(p, null, new BACnetTimeoutException("no answer from the BBMD", p.attempt));
        }
    }

    private void finish(Pending p, byte[] answer, BACnetException failure) {
        pending.remove(p);
        if (p.timer != null) {
            p.timer.cancel(false);
        }
        Runnable completion = () -> {
            if (failure == null) {
                p.future.complete(answer);
            } else {
                p.future.completeExceptionally(failure);
            }
        };
        try {
            callbacks.execute(completion);
        } catch (RejectedExecutionException e) {
            completion.run();
        }
    }
}
