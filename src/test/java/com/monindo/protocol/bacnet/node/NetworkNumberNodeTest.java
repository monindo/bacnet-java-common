package com.monindo.protocol.bacnet.node;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.monindo.protocol.bacnet.NetworkNumber;
import com.monindo.protocol.bacnet.kb.Requirement;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.Arrays;
import java.util.HexFormat;
import org.junit.jupiter.api.Test;

/** A node's network number over the loopback, with a socket that plays the network. */
class NetworkNumberNodeTest {

    @Test
    @Requirement({"REQ-NET-002", "REQ-NET-010"})
    void answersOnTheWire() throws Exception {
        try (DatagramSocket network = new DatagramSocket(0, InetAddress.getLoopbackAddress())) {
            network.setSoTimeout(3000);
            try (BACnetNode node = BACnetNode.builder().bindAddress(InetAddress.getLoopbackAddress()).port(0)
                    .broadcastAddress(InetAddress.getLoopbackAddress()).broadcastPort(network.getLocalPort())
                    .networkNumber(42).build()) {
                node.start();
                assertThat(node.networkNumber()).contains(new NetworkNumber(42, true));
                byte[] question = HexFormat.of().parseHex("810a0007018012");
                InetSocketAddress at = node.localAddress().orElseThrow();
                network.send(new DatagramPacket(question, question.length, at));
                DatagramPacket answer = new DatagramPacket(new byte[64], 64);
                network.receive(answer);
                assertThat(HexFormat.of().formatHex(Arrays.copyOf(answer.getData(), answer.getLength())))
                        .isEqualTo("810b000a018013002a01");
            }
        }
    }

    @Test
    void refusesANumberOutOfRange() {
        assertThatThrownBy(() -> BACnetNode.builder().networkNumber(0))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> BACnetNode.builder().networkNumber(0xFFFF))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
