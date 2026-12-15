package com.monindo.protocol.bacnet.node.internal;

import static org.assertj.core.api.Assertions.assertThat;

import com.monindo.protocol.bacnet.kb.Requirement;
import com.monindo.protocol.bacnet.node.ForeignDevice;
import com.monindo.protocol.bacnet.node.ForeignDeviceStatus.State;
import com.monindo.protocol.bacnet.transport.Bvlc;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** The timing of a foreign registration, with timers that the test fires itself. */
class ForeignRegistrationTest {

    private static final InetSocketAddress BBMD = new InetSocketAddress(InetAddress.getLoopbackAddress(), 47808);

    /** Records each timer instead of waiting for it. */
    private static final class Timers extends ScheduledThreadPoolExecutor {
        Runnable task;
        long millis;

        Timers() {
            super(1);
        }

        @Override
        public ScheduledFuture<?> schedule(Runnable command, long delay, TimeUnit unit) {
            task = command;
            millis = unit.toMillis(delay);
            return super.schedule(() -> { }, 1, TimeUnit.DAYS);
        }

        void fire() {
            task.run();
        }
    }

    private final Timers timers = new Timers();
    private final List<byte[]> sent = new ArrayList<>();
    private final List<String> reports = new ArrayList<>();
    private final ForeignRegistration registration = new ForeignRegistration(
            new ForeignDevice(BBMD, Duration.ofSeconds(300)), Duration.ofSeconds(3), 0, timers,
            new ForeignRegistration.Output() {
                @Override
                public void send(byte[] datagram, InetSocketAddress destination) {
                    sent.add(datagram);
                }

                @Override
                public void report(String detail) {
                    reports.add(detail);
                }
            });

    @AfterEach
    void shutDown() {
        timers.shutdownNow();
    }

    @Test
    @Requirement("REQ-BIP-004")
    void renewsAtHalfTheTimeToLiveAndReportsOnce() {
        registration.start();
        registration.onResult(BBMD, 0);
        assertThat(timers.millis).isEqualTo(150_000);

        timers.fire();
        assertThat(sent).hasSize(2);
        assertThat(registration.status().state()).isEqualTo(State.REGISTERED);
        registration.onResult(BBMD, 0);
        assertThat(timers.millis).isEqualTo(150_000);
        assertThat(reports).hasSize(1);
    }

    @Test
    @Requirement("REQ-BIP-012")
    void waitsLongerAfterEachFailureUpToOneMinute() {
        registration.start();
        List<Long> delays = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            registration.onResult(BBMD, Bvlc.NAK_REGISTER_FOREIGN_DEVICE);
            delays.add(timers.millis);
            timers.fire();
        }
        assertThat(delays).containsExactly(1_000L, 2_000L, 4_000L, 8_000L, 16_000L, 32_000L, 60_000L, 60_000L);
    }

    @Test
    @Requirement("REQ-BIP-012")
    void losingARenewalIsReportedAsNotRegistered() {
        registration.start();
        registration.onResult(BBMD, 0);
        timers.fire();
        timers.fire();
        assertThat(registration.status().state()).isEqualTo(State.NO_ANSWER);
    }

    @Test
    void aStoppedRegistrationDoesNothing() {
        registration.start();
        Runnable pending = timers.task;
        registration.stop();
        pending.run();
        registration.onResult(BBMD, 0);
        assertThat(sent).hasSize(1);
        assertThat(registration.status().state()).isEqualTo(State.PENDING);
    }
}
