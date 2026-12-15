package com.monindo.protocol.bacnet.node;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.monindo.protocol.bacnet.BACnetProtocolException;
import com.monindo.protocol.bacnet.BACnetTimeoutException;
import com.monindo.protocol.bacnet.BroadcastDistributionEntry;
import com.monindo.protocol.bacnet.ForeignDeviceEntry;
import com.monindo.protocol.bacnet.kb.Requirement;
import com.monindo.protocol.bacnet.node.internal.DefaultBACnetNode;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** A BBMD node, a foreign device of it and a node that manages it, over the loopback. */
class BbmdNodeTest {

    private final java.util.ArrayList<BACnetNode> nodes = new java.util.ArrayList<>();

    @AfterEach
    void close() {
        nodes.forEach(BACnetNode::close);
    }

    private static int freePort() throws Exception {
        try (DatagramSocket s = new DatagramSocket(0, InetAddress.getLoopbackAddress())) {
            return s.getLocalPort();
        }
    }

    private static InetSocketAddress loopback(int port) {
        return new InetSocketAddress(InetAddress.getLoopbackAddress(), port);
    }

    private static BACnetNode.Builder builder() {
        return BACnetNode.builder()
                .bindAddress(InetAddress.getLoopbackAddress())
                .broadcastAddress(InetAddress.getLoopbackAddress())
                .apduTimeout(Duration.ofMillis(200))
                .retries(1);
    }

    private DefaultBACnetNode start(BACnetNode.Builder builder) throws Exception {
        BACnetNode node = builder.build();
        nodes.add(node);
        node.start();
        return (DefaultBACnetNode) node;
    }

    private DefaultBACnetNode bbmd(int port, BbmdSettings.Builder settings) throws Exception {
        return start(builder().port(port).broadcastPort(freePort())
                .bbmd(settings.entry(BroadcastDistributionEntry.unicast(loopback(port))).build()));
    }

    private static <T> T get(java.util.concurrent.CompletableFuture<T> future) throws Exception {
        return future.get(5, TimeUnit.SECONDS);
    }

    @Test
    @Requirement({"REQ-BIP-016", "REQ-BIP-017"})
    void isReadAndManagedByAnotherNode() throws Exception {
        int port = freePort();
        DefaultBACnetNode bbmd = bbmd(port, BbmdSettings.builder().acceptForeignDevices(2).allowRemoteDeletion());
        DefaultBACnetNode device = start(builder().port(0)
                .foreignDevice(new ForeignDevice(loopback(port), Duration.ofSeconds(60))));
        DefaultBACnetNode manager = start(builder().port(0));
        long deadline = System.nanoTime() + 3_000_000_000L;
        while (bbmd.foreignDeviceTable().isEmpty()) {
            assertThat(System.nanoTime()).isLessThan(deadline);
            Thread.sleep(10);
        }
        InetSocketAddress registered = device.localAddress().orElseThrow();

        assertThat(get(manager.readDistributionTable(loopback(port))))
                .isEqualTo(bbmd.broadcastDistributionTable());
        assertThat(get(manager.readForeignDevices(loopback(port))))
                .extracting(ForeignDeviceEntry::address).containsExactly(registered);
        get(manager.deleteForeignDevice(loopback(port), registered));
        assertThat(bbmd.foreignDeviceTable()).isEmpty();
        assertThatThrownBy(() -> get(manager.deleteForeignDevice(loopback(port), registered)))
                .hasCauseInstanceOf(BACnetProtocolException.class);
        assertThatThrownBy(() -> get(manager.writeDistributionTable(loopback(port), List.of())))
                .hasCauseInstanceOf(BACnetProtocolException.class);
    }

    @Test
    void managementOfNobodyTimesOut() throws Exception {
        DefaultBACnetNode manager = start(builder().port(0));
        assertThatThrownBy(() -> get(manager.readDistributionTable(loopback(freePort()))))
                .hasCauseInstanceOf(BACnetTimeoutException.class);
    }

    @Test
    void refusesSettingsThatCannotWork() throws Exception {
        BbmdSettings settings = BbmdSettings.builder().build();
        assertThatThrownBy(() -> BACnetNode.builder().bindAllInterfaces().bbmd(settings).build())
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> builder().bbmd(settings)
                .foreignDevice(new ForeignDevice(loopback(47808), Duration.ofSeconds(60))).build())
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> BbmdSettings.builder().acceptForeignDevices(129))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
