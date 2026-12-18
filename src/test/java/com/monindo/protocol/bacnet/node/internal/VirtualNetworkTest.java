package com.monindo.protocol.bacnet.node.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.monindo.protocol.bacnet.kb.Requirement;
import com.monindo.protocol.bacnet.node.VirtualNetwork;
import java.io.IOException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/** The bounds of a virtual network: devices, frames waiting for one station, frames waiting in the network. */
class VirtualNetworkTest {

    private static final byte[] NPDU = {0x01, 0x00, 0x10, 0x08};

    private static DefaultVirtualNetwork network(int maxDevices, int maxQueued) {
        return (DefaultVirtualNetwork) VirtualNetwork.builder(2001).maxDevices(maxDevices).maxQueuedFrames(maxQueued)
                .build();
    }

    private static byte[] mac(int i) {
        return new byte[] {(byte) (i >> 16), (byte) (i >> 8), (byte) i};
    }

    @Test
    @Requirement("REQ-NET-028")
    void refusesOneDeviceMoreThanTheBound() throws Exception {
        try (DefaultVirtualNetwork n = network(3, 16)) {
            for (int i = 1; i <= 3; i++) {
                n.attach(mac(i), i, (npdu, source, broadcast) -> { });
            }
            assertThatThrownBy(() -> n.attach(mac(4), 4, (npdu, source, broadcast) -> { }))
                    .isInstanceOf(IOException.class);
            assertThat(n.deviceCount()).isEqualTo(3);
        }
    }

    @Test
    void refusesADuplicateMacAndFreesItOnDetach() throws Exception {
        try (DefaultVirtualNetwork n = network(3, 16)) {
            DefaultVirtualNetwork.Station s = n.attach(mac(1), 1, (npdu, source, broadcast) -> { });
            assertThatThrownBy(() -> n.attach(mac(1), 2, (npdu, source, broadcast) -> { }))
                    .isInstanceOf(IOException.class);
            n.detach(s);
            n.attach(mac(1), 2, (npdu, source, broadcast) -> { });
        }
    }

    @Test
    @Requirement("REQ-NET-028")
    void dropsAndCountsWhatAStationCannotTakeYet() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger received = new AtomicInteger();
        try (DefaultVirtualNetwork n = network(3, 100_000)) {
            DefaultVirtualNetwork.Station from = n.attach(mac(1), 1, (npdu, source, broadcast) -> { });
            n.attach(mac(2), 2, (npdu, source, broadcast) -> {
                received.incrementAndGet();
                try {
                    release.await(5, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            });
            int sent = 0;
            for (int i = 0; i < DefaultVirtualNetwork.LANE_CAPACITY + 100; i++) {
                if (n.unicast(from, mac(2), NPDU, 0, NPDU.length)) {
                    sent++;
                }
            }
            assertThat(n.droppedFrames()).isPositive();
            assertThat(sent).isLessThanOrEqualTo(DefaultVirtualNetwork.LANE_CAPACITY + 1);
            release.countDown();
        }
    }

    @Test
    @Requirement("REQ-NET-028")
    void dropsAndCountsWhatTheNetworkCannotHold() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        try (DefaultVirtualNetwork n = network(100, 16)) {
            DefaultVirtualNetwork.Station from = n.attach(mac(1), 1, (npdu, source, broadcast) -> { });
            for (int i = 2; i <= 40; i++) {
                n.attach(mac(i), i, (npdu, source, broadcast) -> {
                    try {
                        release.await(5, TimeUnit.SECONDS);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                });
            }
            n.broadcast(from, NPDU, 0, NPDU.length, instance -> true);
            assertThat(n.droppedFrames()).isPositive();
            release.countDown();
        }
    }

    @Test
    void aClosedNetworkTakesNothing() throws Exception {
        DefaultVirtualNetwork n = network(3, 16);
        DefaultVirtualNetwork.Station from = n.attach(mac(1), 1, (npdu, source, broadcast) -> { });
        n.attach(mac(2), 2, (npdu, source, broadcast) -> { });
        n.close();
        assertThat(n.unicast(from, mac(2), NPDU, 0, NPDU.length)).isFalse();
        assertThatThrownBy(() -> n.attach(mac(3), 3, (npdu, source, broadcast) -> { }))
                .isInstanceOf(IOException.class);
    }

    @Test
    void checksItsBuilder() {
        assertThatThrownBy(() -> VirtualNetwork.builder(2001).maxDevices(0)).isInstanceOf(
                IllegalArgumentException.class);
        assertThatThrownBy(() -> VirtualNetwork.builder(2001).maxQueuedFrames(15)).isInstanceOf(
                IllegalArgumentException.class);
        assertThatThrownBy(() -> VirtualNetwork.builder(2001).deliveryThreads(0)).isInstanceOf(
                IllegalArgumentException.class);
        assertThatThrownBy(() -> VirtualNetwork.builder(2001).maxIAmPerSecond(0)).isInstanceOf(
                IllegalArgumentException.class);
        try (VirtualNetwork n = VirtualNetwork.builder(2001).build()) {
            assertThat(n.networkNumber()).isEqualTo(2001);
            assertThat(n.deviceCount()).isZero();
            assertThat(n.toString()).contains("2001");
        }
    }
}
