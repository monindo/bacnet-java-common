package com.monindo.protocol.bacnet.transport;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.monindo.protocol.bacnet.kb.Requirement;
import com.monindo.protocol.bacnet.nettest.TestPorts;
import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;

/** The UDP transport over the loopback interface, with ephemeral ports. */
class UdpTransportTest {

    private static final InetAddress LOOPBACK = InetAddress.getLoopbackAddress();

    private final List<byte[]> received = Collections.synchronizedList(new ArrayList<>());
    private final AtomicInteger own = new AtomicInteger();
    private final AtomicInteger oversize = new AtomicInteger();
    private final List<IOException> errors = Collections.synchronizedList(new ArrayList<>());

    private final UdpTransport.Events events = new UdpTransport.Events() {
        @Override
        public void onOwnDatagramDropped() {
            own.incrementAndGet();
        }

        @Override
        public void onOversizeDatagramDropped(InetSocketAddress source) {
            oversize.incrementAndGet();
        }

        @Override
        public void onReceiveError(IOException e) {
            errors.add(e);
        }
    };

    private static Thread daemon(Runnable r) {
        Thread t = new Thread(r, "udp-test");
        t.setDaemon(true);
        return t;
    }

    private static void await(BooleanSupplier condition) throws InterruptedException {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (!condition.getAsBoolean()) {
            assertThat(System.nanoTime() - end).as("condition reached in time").isNegative();
            TimeUnit.MILLISECONDS.sleep(5);
        }
    }

    @Test
    void aSocketThatKeepsFailingIsRetriedAtAGrowingBoundedPace() {
        assertThat(UdpTransport.retryDelayMillis(1)).isZero();
        assertThat(UdpTransport.retryDelayMillis(2)).isEqualTo(10);
        assertThat(UdpTransport.retryDelayMillis(3)).isEqualTo(20);
        assertThat(UdpTransport.retryDelayMillis(9)).isEqualTo(1_000);
        assertThat(UdpTransport.retryDelayMillis(Integer.MAX_VALUE)).isEqualTo(1_000);
    }

    @Test
    // SEC-SECRET-001 of bacnet-client and bacnet-server: no password left in a transport buffer.
    void bothBuffersAreOverwrittenAfterEachDatagram() throws Exception {
        byte[] secret = "pässwörd-in-a-datagram".getBytes(StandardCharsets.UTF_8);
        byte[] full = new byte[UdpTransport.MAX_DATAGRAM];
        Arrays.fill(full, (byte) 0x5A);
        try (UdpTransport a = UdpTransport.open(LOOPBACK, 0, (data, length, source) -> { }, events,
                UdpTransportTest::daemon);
             UdpTransport b = UdpTransport.open(LOOPBACK, 0, (data, length, source) -> received.add(data), events,
                     UdpTransportTest::daemon)) {
            a.send(secret, b.localAddress());
            await(() -> received.size() == 1);
            assertThat(received.get(0)).containsExactly(secret);
            a.send(full, b.localAddress()); // the largest datagram, on the same buffers
            await(() -> received.size() == 2);
            assertThat(received.get(1)).containsExactly(full);
            for (UdpTransport t : List.of(a, b)) {
                for (byte[] buffer : t.bufferContents()) {
                    assertThat(buffer).containsOnly((byte) 0);
                }
            }
            // The receiver owns its copy: overwriting it leaves the transport working.
            Arrays.fill(received.get(0), (byte) 0);
            a.send(secret, b.localAddress());
            await(() -> received.size() == 3);
            assertThat(received.get(2)).containsExactly(secret);
        }
        assertThat(errors).isEmpty();
    }

    @Test
    void datagramsAreDeliveredAsCopiesAndOwnOrOversizeOnesDropped() throws Exception {
        try (UdpTransport t = UdpTransport.open(LOOPBACK, 0,
                (data, length, source) -> received.add(data), events, UdpTransportTest::daemon);
             DatagramSocket peer = new DatagramSocket(new InetSocketAddress(LOOPBACK, 0))) {
            InetSocketAddress local = t.localAddress();
            assertThat(local.getPort()).isPositive();

            byte[] payload = {(byte) 0x81, 0x0A, 0x00, 0x06, 0x01, 0x00};
            peer.send(new DatagramPacket(payload, payload.length, local));
            await(() -> received.size() == 1);
            assertThat(received.get(0)).containsExactly(payload);

            // From our own address and port: dropped.
            t.send(payload, local);
            await(() -> own.get() == 1);

            // Larger than a BACnet/IP datagram: dropped on receive, refused on send.
            byte[] big = new byte[UdpTransport.MAX_DATAGRAM + 1];
            peer.send(new DatagramPacket(big, big.length, local));
            await(() -> oversize.get() == 1);
            assertThatThrownBy(() -> t.send(big, (InetSocketAddress) peer.getLocalSocketAddress()))
                    .isInstanceOf(IOException.class);

            // A datagram to the peer arrives.
            t.send(payload, (InetSocketAddress) peer.getLocalSocketAddress());
            DatagramPacket in = new DatagramPacket(new byte[64], 64);
            peer.setSoTimeout(5000);
            peer.receive(in);
            assertThat(in.getLength()).isEqualTo(payload.length);
            assertThat(received).hasSize(1);
        }
    }

    @Test
    void aFailingReceiverDoesNotStopTheLoop() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        try (UdpTransport t = UdpTransport.open(LOOPBACK, 0, (data, length, source) -> {
            if (calls.incrementAndGet() == 1) {
                throw new IllegalStateException("receiver bug");
            }
            received.add(data);
        }, events, UdpTransportTest::daemon);
             DatagramSocket peer = new DatagramSocket(new InetSocketAddress(LOOPBACK, 0))) {
            byte[] one = {1};
            peer.send(new DatagramPacket(one, 1, t.localAddress()));
            await(() -> errors.size() == 1);
            peer.send(new DatagramPacket(one, 1, t.localAddress()));
            await(() -> received.size() == 1);
        }
    }

    @Test
    // An application that cancels its task must not close the socket that every request shares.
    void anInterruptedSenderDoesNotCloseTheSocket() throws Exception {
        try (UdpTransport a = UdpTransport.open(LOOPBACK, 0, (data, length, source) -> received.add(data), events,
                UdpTransportTest::daemon);
             UdpTransport b = UdpTransport.open(LOOPBACK, 0, (data, length, source) -> received.add(data), events,
                     UdpTransportTest::daemon)) {
            Thread.currentThread().interrupt();
            boolean kept;
            try {
                a.send(new byte[] {1}, b.localAddress());
            } finally {
                kept = Thread.interrupted();
            }
            assertThat(kept).as("the interrupt status is kept for the caller").isTrue();
            await(() -> received.size() == 1);

            a.send(new byte[] {2}, b.localAddress());
            await(() -> received.size() == 2);
            b.send(new byte[] {3}, a.localAddress());
            await(() -> received.size() == 3);
            assertThat(errors).isEmpty();
        }
    }

    @Test
    void openingChecksItsArguments() throws Exception {
        assertThatThrownBy(() -> UdpTransport.open(LOOPBACK, 0, null, events, UdpTransportTest::daemon))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> UdpTransport.open(LOOPBACK, 0, (d, l, s) -> { }, null, UdpTransportTest::daemon))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> UdpTransport.open(LOOPBACK, 0, (d, l, s) -> { }, events, r -> null))
                .isInstanceOf(IllegalStateException.class);
        // A port already bound is refused, and the channel released.
        try (UdpTransport t = UdpTransport.open(LOOPBACK, 0, (d, l, s) -> { }, events, UdpTransportTest::daemon)) {
            int port = t.localAddress().getPort();
            assertThatThrownBy(() -> UdpTransport.open(LOOPBACK, port, (d, l, s) -> { }, events,
                    UdpTransportTest::daemon)).isInstanceOf(IOException.class);
        }
        // Bound to every interface: every local IPv4 address counts as our own.
        try (UdpTransport any = UdpTransport.open(null, 0, (d, l, s) -> { }, events, UdpTransportTest::daemon)) {
            any.send(new byte[] {1}, new InetSocketAddress(LOOPBACK, any.localAddress().getPort()));
            await(() -> own.get() == 1);
        }
    }

    @Test
    void closingTwiceIsHarmless() throws Exception {
        UdpTransport t = UdpTransport.open(LOOPBACK, 0, (d, l, s) -> { }, events, UdpTransportTest::daemon);
        t.close();
        t.close();
        assertThatThrownBy(() -> t.send(new byte[] {1}, new InetSocketAddress(LOOPBACK, 9)))
                .isInstanceOf(IOException.class);
        assertThat(errors).isEmpty();
    }

    @Test
    void theLoopbackInterfaceHasNoDirectedBroadcast() throws Exception {
        assertThat(UdpTransport.broadcastAddressOf(LOOPBACK)).isNull();
        assertThat(UdpTransport.broadcastAddressOf(InetAddress.getByName("192.0.2.1"))).isNull();
    }

    @Test
    @Requirement("REQ-BIP-009")
    void theSubnetFilterKeepsTheInterfaceSubnet() throws Exception {
        java.util.function.Predicate<InetAddress> in = UdpTransport.sameSubnet(
                InetAddress.getByName("192.168.10.5"), 24);
        assertThat(in.test(InetAddress.getByName("192.168.10.200"))).isTrue();
        assertThat(in.test(InetAddress.getByName("192.168.11.1"))).isFalse();
        assertThat(in.test(InetAddress.getByName("::1"))).isFalse();
        assertThat(UdpTransport.sameSubnet(LOOPBACK, 0).test(InetAddress.getByName("8.8.8.8"))).isTrue();
        assertThat(UdpTransport.sameSubnet(LOOPBACK, 32).test(InetAddress.getByName("127.0.0.2"))).isFalse();
    }

    @Test
    void aBroadcastAddressThatCannotBeBoundFailsOrIsReported() throws Exception {
        InetAddress notLocal = InetAddress.getByName("192.0.2.1");
        assertThatThrownBy(() -> UdpTransport.open(LOOPBACK, 0,
                List.of(new UdpTransport.BroadcastListener(notLocal, source -> true, true)),
                (data, length, source) -> { }, events, UdpTransportTest::daemon)).isInstanceOf(IOException.class);
        try (UdpTransport t = UdpTransport.open(LOOPBACK, 0,
                List.of(new UdpTransport.BroadcastListener(notLocal, source -> true, false)),
                (data, length, source) -> { }, events, UdpTransportTest::daemon)) {
            assertThat(t.localAddress().getPort()).isPositive();
            assertThat(errors).hasSize(1);
        }
    }

    @Test
    @Requirement("REQ-BIP-009")
    @EnabledOnOs(OS.LINUX) // 127.0.0.2 stands for the broadcast address; other systems do not configure it.
    void broadcastSocketsHandWhatTheirFilterKeepsToTheReceiver() throws Exception {
        InetAddress second = InetAddress.getByName("127.0.0.2");
        InetAddress third = InetAddress.getByName("127.0.0.3");
        int port = TestPorts.udp();
        List<UdpTransport.BroadcastListener> listeners = List.of(
                new UdpTransport.BroadcastListener(second, source -> true, true),
                new UdpTransport.BroadcastListener(third, source -> false, true));
        try (UdpTransport t = UdpTransport.open(LOOPBACK, port, listeners,
                (data, length, source) -> received.add(data), events, UdpTransportTest::daemon);
             DatagramSocket sender = new DatagramSocket(0, LOOPBACK)) {
            sender.send(new DatagramPacket(new byte[] {3}, 1, third, port));
            sender.send(new DatagramPacket(new byte[] {2}, 1, second, port));
            sender.send(new DatagramPacket(new byte[] {1}, 1, LOOPBACK, port));
            await(() -> received.size() == 2);
            TimeUnit.MILLISECONDS.sleep(100);
            assertThat(received).extracting(d -> d[0]).containsExactlyInAnyOrder((byte) 1, (byte) 2);
            t.send(new byte[] {4}, new InetSocketAddress(second, port)); // from our own address and port
            await(() -> own.get() == 1);
            assertThat(received).hasSize(2);
        }
        assertThat(errors).isEmpty();
    }

    private static List<UdpTransport.BroadcastListener> wildcard() throws IOException {
        return List.of(new UdpTransport.BroadcastListener(InetAddress.getByAddress(new byte[4]), source -> true, true));
    }

    @Test
    @Requirement("REQ-BIP-009")
    void aWildcardListenerLeavesTheUnicastAddressExclusive() throws Exception {
        int port = TestPorts.udp();
        try (UdpTransport t = UdpTransport.open(LOOPBACK, port, wildcard(), (data, length, source) -> received.add(data),
                events, UdpTransportTest::daemon);
             DatagramSocket sender = new DatagramSocket(0, LOOPBACK);
             DatagramSocket intruder = new DatagramSocket(null)) {
            sender.send(new DatagramPacket(new byte[] {1}, 1, LOOPBACK, port));
            await(() -> received.size() == 1); // once: the specific socket wins over the wildcard one
            TimeUnit.MILLISECONDS.sleep(100);
            assertThat(received).hasSize(1);
            intruder.setReuseAddress(true);
            assertThatThrownBy(() -> intruder.bind(new InetSocketAddress(LOOPBACK, port)))
                    .isInstanceOf(IOException.class);
        }
        assertThat(errors).isEmpty();
    }

    @Test
    @Requirement("REQ-BIP-009")
    @EnabledOnOs(OS.LINUX) // 127.0.0.x stand for a second interface and the two broadcast addresses.
    void aSecondInterfaceOfTheHostSharesThePortAndKeepsItsDirectedBroadcasts() throws Exception {
        int port = TestPorts.udp();
        InetAddress any = InetAddress.getByAddress(new byte[4]);
        List<UdpTransport.BroadcastListener> first = List.of(
                new UdpTransport.BroadcastListener(InetAddress.getByName("127.0.0.3"), source -> false, true),
                new UdpTransport.BroadcastListener(any, source -> true, false));
        InetAddress directed = InetAddress.getByName("127.0.0.4");
        List<UdpTransport.BroadcastListener> second = List.of(
                new UdpTransport.BroadcastListener(directed, source -> false, true),
                new UdpTransport.BroadcastListener(any, source -> true, false));
        try (UdpTransport a = UdpTransport.open(LOOPBACK, port, first, (data, length, source) -> { }, events,
                UdpTransportTest::daemon);
             UdpTransport b = UdpTransport.open(InetAddress.getByName("127.0.0.2"), port, second,
                     (data, length, source) -> received.add(data), events, UdpTransportTest::daemon)) {
            assertThat(errors).hasSize(1); // b has no wildcard socket
            a.send(new byte[] {5}, b.localAddress());
            await(() -> received.size() == 1);
            a.send(new byte[] {6}, new InetSocketAddress(directed, port));
            await(() -> received.size() == 2); // its directed socket now keeps every sender
        }
    }
}
