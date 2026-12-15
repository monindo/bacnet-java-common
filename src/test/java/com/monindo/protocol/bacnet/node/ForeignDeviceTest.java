package com.monindo.protocol.bacnet.node;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.monindo.protocol.bacnet.apdu.Apdu;
import com.monindo.protocol.bacnet.apdu.DiscoveryCodec;
import com.monindo.protocol.bacnet.apdu.ServiceChoice;
import com.monindo.protocol.bacnet.diagnostics.DiagnosticEvent;
import com.monindo.protocol.bacnet.kb.Requirement;
import com.monindo.protocol.bacnet.link.InMemoryNetwork;
import com.monindo.protocol.bacnet.transport.Bvlc;
import com.monindo.protocol.bacnet.transport.BvlcCodec;
import com.monindo.protocol.bacnet.tsm.Frames;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.SocketTimeoutException;
import java.time.Duration;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** A node that is a foreign device, against a scripted BBMD on the loopback. */
class ForeignDeviceTest {

    private static final int INSTANCE = 77;

    private final List<DiagnosticEvent> events = new CopyOnWriteArrayList<>();
    private DatagramSocket bbmd;
    private DatagramSocket other;
    private BACnetNode node;

    @BeforeEach
    void open() throws Exception {
        bbmd = socket();
        other = socket();
    }

    @AfterEach
    void close() {
        if (node != null) {
            node.close();
        }
        bbmd.close();
        other.close();
    }

    private static DatagramSocket socket() throws Exception {
        DatagramSocket s = new DatagramSocket(0, InetAddress.getLoopbackAddress());
        s.setSoTimeout(3_000);
        return s;
    }

    private InetSocketAddress bbmdAddress() {
        return new InetSocketAddress(bbmd.getLocalAddress(), bbmd.getLocalPort());
    }

    private BACnetNode.Builder builder(ForeignDevice registration) {
        return BACnetNode.builder()
                .bindAddress(InetAddress.getLoopbackAddress())
                .port(0)
                .broadcastAddress(InetAddress.getLoopbackAddress())
                .broadcastPort(other.getLocalPort())
                .apduTimeout(Duration.ofMillis(150))
                .retries(1)
                .diagnosticListener(events::add)
                .device(INSTANCE, "foreign")
                .vendor(260, "test")
                .foreignDevice(registration);
    }

    private void start() throws Exception {
        node = builder(new ForeignDevice(bbmdAddress(), Duration.ofSeconds(30))).build();
        node.start();
    }

    private static byte[] receive(DatagramSocket socket) throws Exception {
        DatagramPacket p = new DatagramPacket(new byte[1600], 1600);
        socket.receive(p);
        return Arrays.copyOf(p.getData(), p.getLength());
    }

    private void send(DatagramSocket from, byte[] datagram) throws Exception {
        from.send(new DatagramPacket(datagram, datagram.length, node.localAddress().orElseThrow()));
    }

    private void await(ForeignDeviceStatus.State state) throws InterruptedException {
        long deadline = System.nanoTime() + 3_000_000_000L;
        while (node.foreignDeviceStatus().orElseThrow().state() != state) {
            assertThat(System.nanoTime()).as("state %s, not %s", node.foreignDeviceStatus(), state)
                    .isLessThan(deadline);
            Thread.sleep(10);
        }
    }

    private void register() throws Exception {
        start();
        assertThat(HexFormat.of().formatHex(receive(bbmd))).isEqualTo("81050006001e");
        send(bbmd, BvlcCodec.result(0));
        await(ForeignDeviceStatus.State.REGISTERED);
    }

    private static byte[] whoIs() {
        return Frames.broadcast(true,
                new Apdu.UnconfirmedRequest(ServiceChoice.WHO_IS, DiscoveryCodec.encodeWhoIs(-1, -1)));
    }

    /** A Forwarded-NPDU of {@code datagram}, as originated by {@code origin}. */
    private static byte[] forwarded(byte[] datagram, DatagramSocket origin) {
        byte[] npdu = Arrays.copyOfRange(datagram, 4, datagram.length);
        byte[] payload = new byte[6 + npdu.length];
        System.arraycopy(origin.getLocalAddress().getAddress(), 0, payload, 0, 4);
        payload[4] = (byte) (origin.getLocalPort() >> 8);
        payload[5] = (byte) origin.getLocalPort();
        System.arraycopy(npdu, 0, payload, 6, npdu.length);
        return BvlcCodec.wrap(Bvlc.FORWARDED_NPDU, payload);
    }

    @Test
    @Requirement("REQ-BIP-004")
    void registersOnStartAndReportsIt() throws Exception {
        register();
        assertThat(node.foreignDeviceStatus().orElseThrow().resultCode()).isEmpty();
    }

    @Test
    @Requirement({"REQ-BIP-003", "REQ-BIP-010"})
    void answersAForwardedWhoIsThroughTheBbmd() throws Exception {
        register();
        send(bbmd, forwarded(whoIs(), other));

        // Who-Is from another network: the I-Am goes to the originator or, as a broadcast, to the BBMD.
        byte[] reply;
        try {
            reply = receive(bbmd);
        } catch (SocketTimeoutException e) {
            reply = receive(other);
        }
        assertThat(reply[1] & 0xFF).isIn(Bvlc.DISTRIBUTE_BROADCAST_TO_NETWORK, Bvlc.ORIGINAL_UNICAST_NPDU);
        other.setSoTimeout(300);
        assertThatThrownBy(() -> {
            byte[] local;
            do {
                local = receive(other);
            } while (local[1] != Bvlc.ORIGINAL_BROADCAST_NPDU);
        }).as("nothing is broadcast on the local subnet").isInstanceOf(SocketTimeoutException.class);
    }

    @Test
    @Requirement("REQ-BIP-011")
    void dropsAForwardedNpduFromAnyoneElse() throws Exception {
        register();
        send(other, forwarded(whoIs(), other));
        long deadline = System.nanoTime() + 3_000_000_000L;
        while (events.stream().noneMatch(e -> e.kind() == DiagnosticEvent.Kind.UNTRUSTED_FORWARD)) {
            assertThat(System.nanoTime()).isLessThan(deadline);
            Thread.sleep(10);
        }
        other.setSoTimeout(300);
        assertThatThrownBy(() -> receive(other)).isInstanceOf(SocketTimeoutException.class);
    }

    @Test
    @Requirement("REQ-BIP-011")
    void ignoresAResultFromAnyoneElse() throws Exception {
        start();
        receive(bbmd);
        send(other, BvlcCodec.result(0));
        await(ForeignDeviceStatus.State.NO_ANSWER);
    }

    @Test
    @Requirement("REQ-BIP-012")
    void sendsAgainThenReportsNoAnswerAndTriesLater() throws Exception {
        start();
        byte[] first = receive(bbmd);
        assertThat(receive(bbmd)).isEqualTo(first);
        await(ForeignDeviceStatus.State.NO_ANSWER);
        assertThat(receive(bbmd)).as("tried again after the backoff").isEqualTo(first);
    }

    @Test
    @Requirement("REQ-BIP-012")
    void reportsARefusalWithItsCode() throws Exception {
        start();
        receive(bbmd);
        send(bbmd, BvlcCodec.result(Bvlc.NAK_REGISTER_FOREIGN_DEVICE));
        await(ForeignDeviceStatus.State.REFUSED);
        assertThat(node.foreignDeviceStatus().orElseThrow().resultCode()).hasValue(0x30);
    }

    @Test
    void registersAgainWhenTheBbmdForgotIt() throws Exception {
        register();
        send(bbmd, BvlcCodec.result(Bvlc.NAK_DISTRIBUTE_BROADCAST));
        assertThat(receive(bbmd)[1] & 0xFF).isEqualTo(Bvlc.REGISTER_FOREIGN_DEVICE);
    }

    @Test
    void refusesSettingsThatCannotWork() {
        assertThatThrownBy(() -> new ForeignDevice(bbmdAddress(), Duration.ofSeconds(29)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ForeignDevice(bbmdAddress(), Duration.ofSeconds(65_536)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ForeignDevice(InetSocketAddress.createUnresolved("x", 1), Duration.ofSeconds(60)))
                .isInstanceOf(IllegalArgumentException.class);
        ForeignDevice ok = new ForeignDevice(bbmdAddress(), Duration.ofSeconds(60));
        assertThatThrownBy(() -> BACnetNode.builder().dataLink(new InMemoryNetwork().link(new byte[] {1})).foreignDevice(ok)
                .build()).isInstanceOf(IllegalStateException.class);
    }
}
