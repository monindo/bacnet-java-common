package com.monindo.protocol.bacnet.transport.sc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.monindo.protocol.bacnet.nettest.TestPorts;
import com.monindo.protocol.bacnet.sctest.TestPki;
import java.net.InetAddress;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLServerSocket;
import javax.net.ssl.SSLSocket;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/** A defect in a callback must not silently end the hub connector's thread or a session's periodic checks. */
@Timeout(value = 30, threadMode = Timeout.ThreadMode.SEPARATE_THREAD) // a blocked socket write ignores an interrupt
class ScThreadRobustnessTest {

    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();

    @AfterEach
    void stop() {
        scheduler.shutdownNow();
    }

    private static ScSettings settings(int hubPort) throws Exception {
        TestPki pki = TestPki.shared();
        SSLContext tls = ScTls.context(pki.valid("node").cert(), pki.valid("node").key(), List.of(pki.ca()), null,
                null);
        return new ScSettings(URI.create("wss://127.0.0.1:" + hubPort), null, UUID.randomUUID(), null, tls,
                Duration.ofMillis(200), Duration.ofMillis(800), Duration.ofSeconds(3), Duration.ofSeconds(3),
                Duration.ofSeconds(60), 1600, 1497, ScSettings.Direct.NONE);
    }

    @Test
    void aListenerThatThrowsDoesNotEndTheReconnectAttempts() throws Exception {
        CountDownLatch attempts = new CountDownLatch(3);
        HubConnector.Listener listener = new HubConnector.Listener() {
            @Override
            public void onMessage(ScMessage message) {
            }

            @Override
            public void onHubStatus(int status) {
            }

            @Override
            public void onFailure(int errorCode, String detail) {
                attempts.countDown();
                throw new IllegalStateException("broken listener");
            }
        };
        // Nothing listens on the port: every attempt fails.
        try (HubConnector hub = new HubConnector(settings(TestPorts.tcp()), listener, Thread::new, scheduler)) {
            hub.start();
            assertThat(attempts.await(10, TimeUnit.SECONDS)).isTrue();
        }
    }

    @Test
    void aPeriodicCheckThatThrowsAbortsTheConnection() throws Exception {
        List<String> failures = new CopyOnWriteArrayList<>();
        ScSession.Owner owner = new ScSession.Owner() {
            @Override
            public void onMessage(ScSession session, ScMessage message) {
            }

            @Override
            public void onClosed(ScSession session, String why) {
            }

            @Override
            public void onFailure(ScSession session, String detail) {
                failures.add(detail);
            }

            @Override
            public int nextMessageId() {
                throw new IllegalStateException("broken owner");
            }
        };
        ScSettings settings = settings(1);
        try (SSLSocket socket = (SSLSocket) settings.tls().getSocketFactory().createSocket()) {
            ScSession session = new ScSession(null, socket, null, 1600, 1497, null, null, owner, Thread::new,
                    scheduler, settings, true, null);
            session.lastReceivedNanos = System.nanoTime() - settings.heartbeat().toNanos(); // a heartbeat is due

            session.tick();

            assertThat(socket.isClosed()).isTrue();
            assertThat(failures).containsExactly("periodic check failed: IllegalStateException");
        }
    }

    /** Records how a session ends. */
    private static final class Ends implements ScSession.Owner {
        final List<String> failures = new CopyOnWriteArrayList<>();
        final CountDownLatch closed = new CountDownLatch(1);

        @Override
        public void onMessage(ScSession session, ScMessage message) {
        }

        @Override
        public void onClosed(ScSession session, String why) {
            closed.countDown();
        }

        @Override
        public void onFailure(ScSession session, String detail) {
            failures.add(detail);
        }

        @Override
        public int nextMessageId() {
            return 1;
        }
    }

    /** A TLS connection whose far end does the handshake, then runs {@code peer}. */
    private interface Peer {
        void run(SSLSocket socket) throws Exception;
    }

    private SSLSocket connected(Peer peer) throws Exception {
        SSLContext tls = settings(1).tls();
        try (SSLServerSocket server = (SSLServerSocket) tls.getServerSocketFactory().createServerSocket(0, 1,
                InetAddress.getLoopbackAddress())) {
            Thread t = new Thread(() -> {
                try (SSLSocket s = (SSLSocket) server.accept()) {
                    s.startHandshake();
                    peer.run(s);
                } catch (Exception e) {
                    // the test closed the connection
                }
            });
            t.setDaemon(true);
            t.start();
            SSLSocket client = (SSLSocket) tls.getSocketFactory().createSocket(InetAddress.getLoopbackAddress(),
                    server.getLocalPort());
            client.startHandshake();
            return client;
        }
    }

    private static ScSession session(SSLSocket socket, ScSession.Owner owner, ScheduledExecutorService scheduler)
            throws Exception {
        WsConnection ws = new WsConnection(socket.getInputStream(), socket.getOutputStream(), true, 65_535);
        return new ScSession(null, socket, ws, 65_535, 1497, null, null, owner, Thread::new, scheduler, settings(1),
                false, null);
    }

    @Test
    void aPeerThatDoesNotReadBlocksNeitherTheSendersNorTheScheduler() throws Exception {
        CountDownLatch end = new CountDownLatch(1);
        Ends ends = new Ends();
        try (SSLSocket socket = connected(s -> end.await())) {
            ScSession session = session(socket, ends, scheduler);
            session.startReading();
            ScMessage message = ScMessage.of(ScMessage.ENCAPSULATED_NPDU, 1, null, new byte[] {2, 0, 0, 0, 0, 1},
                    new byte[50_000]);
            long start = System.nanoTime();
            for (int i = 0; i < 200; i++) {
                session.send(message); // about 10 MB, more than the buffers of TCP hold
            }
            assertThat(System.nanoTime() - start).isLessThan(TimeUnit.SECONDS.toNanos(2));
            CountDownLatch other = new CountDownLatch(1);
            scheduler.schedule(other::countDown, 2, TimeUnit.SECONDS); // two periodic checks have run by then
            assertThat(other.await(3, TimeUnit.SECONDS)).isTrue();

            assertThat(ends.closed.await(10, TimeUnit.SECONDS)).isTrue(); // the connect wait is 3 s
            assertThat(ends.failures).containsExactly("the peer does not read");
            assertThat(socket.isClosed()).isTrue();
            assertThat(session.queued()).isZero();
            assertThatThrownBy(() -> session.send(message)).isInstanceOf(ScTransportException.class);
        } finally {
            end.countDown();
        }
    }

    @Test
    void aConnectionThatEndsAtOnceLeavesNoPeriodicCheck() throws Exception {
        Ends ends = new Ends();
        List<ScheduledFuture<?>> checks = new CopyOnWriteArrayList<>();
        ScheduledThreadPoolExecutor slow = new ScheduledThreadPoolExecutor(1) {
            @Override
            public ScheduledFuture<?> scheduleWithFixedDelay(Runnable task, long first, long delay, TimeUnit unit) {
                ScheduledFuture<?> f = super.scheduleWithFixedDelay(task, first, delay, unit);
                checks.add(f);
                try {
                    ends.closed.await(500, TimeUnit.MILLISECONDS); // a reader that runs now ends the connection
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                return f;
            }
        };
        try (SSLSocket socket = connected(s -> { })) {
            session(socket, ends, slow).startReading();
            assertThat(ends.closed.await(5, TimeUnit.SECONDS)).isTrue();
            assertThat(checks).singleElement().satisfies(f -> assertThat(f.isCancelled()).isTrue());
        } finally {
            slow.shutdownNow();
        }
    }

    @Test
    void aConnectionWithoutPeriodicChecksEndsAndItsOwnerIsTold() throws Exception {
        CountDownLatch end = new CountDownLatch(1);
        Ends ends = new Ends();
        scheduler.shutdownNow();
        try (SSLSocket socket = connected(s -> end.await())) {
            session(socket, ends, scheduler).readHere();
            assertThat(ends.closed.getCount()).isZero();
            assertThat(socket.isClosed()).isTrue();
        } finally {
            end.countDown();
        }
    }

    @Test
    void whatIsQueuedLeavesBeforeTheConnectionCloses() throws Exception {
        Ends ends = new Ends();
        CountDownLatch received = new CountDownLatch(3);
        try (SSLSocket socket = connected(s -> {
            WsConnection far = new WsConnection(s.getInputStream(), s.getOutputStream(), false, 65_535);
            far.receive();
            received.countDown();
            far.sendBinary(ScCodec.encode(ScMessage.of(ScMessage.DISCONNECT_REQUEST, 9, null, null, new byte[0])));
            if (ScCodec.decode(far.receive()).function() == ScMessage.DISCONNECT_ACK) {
                received.countDown();
            }
            try {
                far.receive();
            } catch (WsClosedException e) {
                if (e.status() == 1000) {
                    received.countDown();
                }
            }
        })) {
            ScSession session = session(socket, ends, scheduler);
            session.startReading();
            session.send(ScMessage.of(ScMessage.HEARTBEAT_REQUEST, 1, null, null, new byte[0]));
            assertThat(received.await(5, TimeUnit.SECONDS)).isTrue();
            assertThat(ends.closed.await(5, TimeUnit.SECONDS)).isTrue();
        }
    }
}
