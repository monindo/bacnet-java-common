package com.monindo.protocol.bacnet.node.internal;

import com.monindo.protocol.bacnet.node.ForeignDevice;
import com.monindo.protocol.bacnet.node.ForeignDeviceStatus;
import com.monindo.protocol.bacnet.node.ForeignDeviceStatus.State;
import com.monindo.protocol.bacnet.transport.Bvlc;
import com.monindo.protocol.bacnet.transport.Bvlc6;
import com.monindo.protocol.bacnet.transport.BvlcCodec;
import java.io.IOException;
import java.net.Inet6Address;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.OptionalInt;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * Keeps a foreign device registered (Annex J.5): one registration outstanding at a time, sent again when unanswered,
 * renewed at half the time-to-live, and tried again after a growing but bounded delay when it fails. Holds one timer.
 */
final class ForeignRegistration {

    /** The longest wait before a failed registration is tried again. */
    private static final long MAX_BACKOFF_MILLIS = 60_000;

    /** How the registration reaches the BBMD and the application. Neither call may block. */
    interface Output {
        void send(byte[] datagram, InetSocketAddress destination) throws IOException;

        void report(String detail);
    }

    private final ForeignDevice config;
    /** The result codes of a refused registration and of a BBMD that forgot us: they differ on BACnet/IPv6. */
    private final int registerNak;
    private final int distributeNak;
    private final Duration answerTimeout;
    private final int retries;
    private final ScheduledExecutorService scheduler;
    private final Output output;

    // Guarded by this.
    private State state = State.PENDING;
    private int resultCode = -1;
    private boolean running;
    private boolean awaiting;
    private int attempt;
    private int failures;
    /** Names the current timer: a task that was already running when it was replaced does nothing. */
    private long generation;
    private ScheduledFuture<?> timer;

    ForeignRegistration(ForeignDevice config, Duration answerTimeout, int retries, ScheduledExecutorService scheduler,
                        Output output) {
        this.config = config;
        boolean ipv6 = config.bbmd().getAddress() instanceof Inet6Address;
        this.registerNak = ipv6 ? Bvlc6.NAK_REGISTER_FOREIGN_DEVICE : Bvlc.NAK_REGISTER_FOREIGN_DEVICE;
        this.distributeNak = ipv6 ? Bvlc6.NAK_DISTRIBUTE_BROADCAST : Bvlc.NAK_DISTRIBUTE_BROADCAST;
        this.answerTimeout = answerTimeout;
        this.retries = retries;
        this.scheduler = scheduler;
        this.output = output;
    }

    boolean isBbmd(InetSocketAddress source) {
        return config.bbmd().equals(source);
    }

    InetSocketAddress bbmd() {
        return config.bbmd();
    }

    synchronized ForeignDeviceStatus status() {
        return new ForeignDeviceStatus(config, state,
                resultCode < 0 ? OptionalInt.empty() : OptionalInt.of(resultCode));
    }

    synchronized void start() {
        running = true;
        failures = 0;
        state = State.PENDING;
        resultCode = -1;
        register();
    }

    synchronized void stop() {
        running = false;
        awaiting = false;
        state = State.PENDING;
        resultCode = -1;
        cancel();
    }

    /** Whether {@code code} from {@code source} answers a registration that is outstanding. */
    synchronized boolean awaiting(InetSocketAddress source, int code) {
        return awaiting && isBbmd(source) && (code == 0 || code == registerNak);
    }

    /** A BVLC-Result. Only the BBMD's counts: the message has no invoke id. */
    synchronized void onResult(InetSocketAddress source, int code) {
        if (!running || !isBbmd(source)) {
            return;
        }
        if (awaiting && code == 0) {
            awaiting = false;
            failures = 0;
            change(State.REGISTERED, -1, "registered with " + name());
            schedule(config.timeToLive().toMillis() / 2, this::register);
        } else if (awaiting && code == registerNak) {
            failed(State.REFUSED, code, "registration refused by " + name() + " (result " + code + ")");
        } else if (!awaiting && code == distributeNak && state == State.REGISTERED) {
            // The BBMD forgot us (it restarted, or the entry was deleted).
            change(State.PENDING, -1, name() + " no longer knows this foreign device");
            register();
        }
    }

    private synchronized void register() {
        attempt = 0;
        transmit();
    }

    private void transmit() {
        awaiting = true;
        long ttl = config.timeToLive().toSeconds();
        byte[] datagram = BvlcCodec.wrap(Bvlc.REGISTER_FOREIGN_DEVICE, new byte[] {(byte) (ttl >> 8), (byte) ttl});
        try {
            output.send(datagram, config.bbmd());
        } catch (IOException e) {
            output.report("foreign device: cannot send to " + name() + ": " + e.getClass().getSimpleName());
        }
        schedule(answerTimeout.toMillis(), this::unanswered);
    }

    private void unanswered() {
        if (attempt++ < retries) {
            transmit();
        } else {
            failed(State.NO_ANSWER, -1, "no answer from " + name());
        }
    }

    private void failed(State failure, int code, String detail) {
        awaiting = false;
        change(failure, code, detail);
        long backoff = Math.min(1_000L << Math.min(failures++, 6), MAX_BACKOFF_MILLIS);
        schedule(Math.min(backoff, config.timeToLive().toMillis() / 2), this::register);
    }

    /** Reports a change of state once, not every repetition of it. */
    private void change(State next, int code, String detail) {
        boolean changed = state != next || resultCode != code;
        state = next;
        resultCode = code;
        if (changed) {
            output.report("foreign device: " + detail);
        }
    }

    private void schedule(long millis, Runnable task) {
        cancel();
        long mine = generation;
        try {
            timer = scheduler.schedule(() -> run(mine, task), millis, TimeUnit.MILLISECONDS);
        } catch (RejectedExecutionException e) {
            output.report("foreign device: the scheduler refused the renewal");
        }
    }

    private synchronized void run(long mine, Runnable task) {
        if (running && mine == generation) {
            task.run();
        }
    }

    private void cancel() {
        generation++;
        if (timer != null) {
            timer.cancel(false);
            timer = null;
        }
    }

    private String name() {
        return config.bbmd().getAddress().getHostAddress() + ":" + config.bbmd().getPort();
    }
}
