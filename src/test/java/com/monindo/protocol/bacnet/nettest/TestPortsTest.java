package com.monindo.protocol.bacnet.nettest;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;

class TestPortsTest {

    @Test
    void thePortsAreBelowTheEphemeralPortsAndDifferent() {
        assertThat(TestPorts.LAST).isBetween(TestPorts.FIRST + 999, 32_767);
        Set<Integer> ports = new HashSet<>();
        for (int i = 0; i < 50; i++) {
            ports.add(TestPorts.udp());
            ports.add(TestPorts.tcp());
        }
        assertThat(ports).hasSize(100).allSatisfy(p -> assertThat(p).isBetween(TestPorts.FIRST, TestPorts.LAST));
    }

    @Test
    void thePortsCanBeBound() throws Exception {
        InetAddress loopback = InetAddress.getLoopbackAddress();
        int udp = TestPorts.udp();
        try (DatagramSocket s = new DatagramSocket(new InetSocketAddress(loopback, udp))) {
            assertThat(s.getLocalPort()).isEqualTo(udp);
        }
        int tcp = TestPorts.tcp();
        try (ServerSocket s = new ServerSocket(tcp, 1, loopback)) {
            assertThat(s.getLocalPort()).isEqualTo(tcp);
        }
    }

    @Test
    void aTakenPortIsSkipped() throws Exception {
        int first = TestPorts.udp();
        int following = first == TestPorts.LAST ? TestPorts.FIRST : first + 1;
        try (DatagramSocket taken = new DatagramSocket(
                new InetSocketAddress(InetAddress.getLoopbackAddress(), following))) {
            assertThat(TestPorts.udp()).isNotEqualTo(taken.getLocalPort());
        }
    }
}
