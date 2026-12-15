package com.monindo.protocol.bacnet.node;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.monindo.protocol.bacnet.BroadcastDistributionEntry;
import com.monindo.protocol.bacnet.kb.Requirement;
import com.monindo.protocol.bacnet.node.internal.DefaultBACnetNode;
import com.monindo.protocol.bacnet.transport.Bvlc6;
import com.monindo.protocol.bacnet.transport.Bvlc6Codec;
import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.Arrays;
import java.util.HexFormat;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** A BACnet/IPv6 node on the real sockets of the loopback address. */
class Bip6NodeTest {

    private static final int DEVICE = 77;
    private static final int PEER_VMAC = 5;
    /** ReadProperty of Object_Name of device 77, invoke id 1. */
    private static final byte[] READ_NAME = HexFormat.of().parseHex("01040005010c0c0200004d194d");

    private static InetAddress loopback;
    private DatagramSocket peer;
    private BACnetNode node;

    @BeforeEach
    void openPeer() throws IOException {
        loopback = InetAddress.getByName("::1");
        try {
            peer = new DatagramSocket(0, loopback);
        } catch (IOException e) {
            assumeTrue(false, "no IPv6 loopback");
        }
        peer.setSoTimeout(3_000);
    }

    @AfterEach
    void close() {
        if (node != null) {
            node.close();
        }
        if (peer != null) {
            peer.close();
        }
    }

    private static BACnetNode.Builder builder() {
        return BACnetNode.builder().bindAddress(loopback).port(0).device(DEVICE, "six").vendor(999, "test");
    }

    private InetSocketAddress peerAddress() {
        return new InetSocketAddress(loopback, peer.getLocalPort());
    }

    private void send(byte[] message) throws IOException {
        peer.send(new DatagramPacket(message, message.length, node.localAddress().orElseThrow()));
    }

    private byte[] receive() throws IOException {
        DatagramPacket p = new DatagramPacket(new byte[1600], 1600);
        peer.receive(p);
        return Arrays.copyOf(p.getData(), p.getLength());
    }

    private Bvlc6 decoded() throws Exception {
        byte[] data = receive();
        return Bvlc6Codec.decode(data, data.length);
    }

    @Test
    @Requirement({"REQ-BIP6-006", "REQ-BIP6-004", "REQ-BIP6-010"})
    void answersOverUdp() throws Exception {
        node = builder().build();
        node.start();
        send(Bvlc6Codec.source(Bvlc6.VIRTUAL_ADDRESS_RESOLUTION, PEER_VMAC));
        Bvlc6 ack = decoded();
        assertThat(ack.function()).isEqualTo(Bvlc6.VIRTUAL_ADDRESS_RESOLUTION_ACK);
        assertThat(ack.source()).isEqualTo(DEVICE);

        send(Bvlc6Codec.unicast(PEER_VMAC, DEVICE, READ_NAME, 0, READ_NAME.length));
        Bvlc6 answer = decoded();
        assertThat(answer.function()).isEqualTo(Bvlc6.ORIGINAL_UNICAST_NPDU);
        assertThat(answer.destination()).isEqualTo(PEER_VMAC);

        send(Bvlc6Codec.value(Bvlc6.REGISTER_FOREIGN_DEVICE, PEER_VMAC, 60));
        assertThat(decoded().value()).isEqualTo(Bvlc6.NAK_REGISTER_FOREIGN_DEVICE);
    }

    @Test
    @Requirement("REQ-BIP6-012")
    void registersAsAForeignDevice() throws Exception {
        node = builder().foreignDevice(new ForeignDevice(peerAddress(), Duration.ofSeconds(60))).build();
        node.start();
        Bvlc6 register = decoded();
        assertThat(register.function()).isEqualTo(Bvlc6.REGISTER_FOREIGN_DEVICE);
        assertThat(register.value()).isEqualTo(60);
        send(Bvlc6Codec.value(Bvlc6.RESULT, PEER_VMAC, Bvlc6.NAK_REGISTER_FOREIGN_DEVICE));
        long deadline = System.nanoTime() + Duration.ofSeconds(3).toNanos();
        while (node.foreignDeviceStatus().orElseThrow().state() != ForeignDeviceStatus.State.REFUSED
                && System.nanoTime() < deadline) {
            Thread.sleep(10);
        }
        assertThat(node.foreignDeviceStatus().orElseThrow().resultCode()).hasValue(0x90);
    }

    @Test
    @Requirement("REQ-BIP6-016")
    void isABbmd() throws Exception {
        node = builder().bbmd(BbmdSettings.builder().acceptForeignDevices(2).build()).build();
        assertThat(node.foreignDeviceTable()).isEmpty();
        node.start();
        send(Bvlc6Codec.value(Bvlc6.REGISTER_FOREIGN_DEVICE, PEER_VMAC, 60));
        assertThat(decoded().value()).isZero();
        assertThat(node.foreignDeviceTable()).singleElement()
                .satisfies(e -> assertThat(e.address().getPort()).isEqualTo(peer.getLocalPort()));
        // B/IPv6 has no messages that read a table.
        DefaultBACnetNode impl = (DefaultBACnetNode) node;
        assertThatThrownBy(() -> impl.readDistributionTable(peerAddress())).isInstanceOf(IllegalArgumentException.class);
        assertThat(impl.readDistributionTable(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), 47808)))
                .isCompletedExceptionally();
    }

    @Test
    void refusesMixedFamilies() throws Exception {
        InetSocketAddress v4 = new InetSocketAddress(InetAddress.getByName("127.0.0.1"), 47808);
        ForeignDevice foreign = new ForeignDevice(v4, Duration.ofSeconds(60));
        assertThatThrownBy(() -> builder().foreignDevice(foreign).build()).isInstanceOf(IllegalStateException.class);
        BbmdSettings v4Table = BbmdSettings.builder().entry(BroadcastDistributionEntry.unicast(v4)).build();
        assertThatThrownBy(() -> builder().bbmd(v4Table).build()).isInstanceOf(IllegalStateException.class);
        BbmdSettings nat = BbmdSettings.builder().natAddress(v4).build();
        assertThatThrownBy(() -> builder().bbmd(nat).build()).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> builder().broadcastPort(47808).build()).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> builder().multicastGroup(InetAddress.getByName("fd00::1")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> BACnetNode.builder().bindAddress(InetAddress.getByName("127.0.0.1"))
                .multicastGroup(InetAddress.getByName("ff02::bac0")).build()).isInstanceOf(IllegalStateException.class);
        InetSocketAddress v6 = new InetSocketAddress(loopback, 47808);
        assertThatThrownBy(() -> new BroadcastDistributionEntry(v6, InetAddress.getByName("ffff:ffff::")))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
