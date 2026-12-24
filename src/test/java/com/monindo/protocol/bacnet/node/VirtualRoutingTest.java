package com.monindo.protocol.bacnet.node;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.monindo.protocol.bacnet.BACnetAddress;
import com.monindo.protocol.bacnet.BACnetTransportException;
import com.monindo.protocol.bacnet.kb.Requirement;
import com.monindo.protocol.bacnet.node.internal.DefaultBACnetNode;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.SocketTimeoutException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * A gateway node on the loopback that routes from network 100 to virtual network 2001 (0x07d1), with virtual devices
 * 5001 (MAC 001389) and 5002 (MAC 00138a). A UDP socket plays the real network: it receives the gateway's broadcasts
 * and unicasts, and sends to the gateway.
 */
class VirtualRoutingTest {

    private static final HexFormat HEX = HexFormat.of();
    private static final InetAddress LOOPBACK = InetAddress.getLoopbackAddress();

    private DatagramSocket wire;
    private VirtualNetwork network;
    private BACnetNode gateway;
    private BACnetNode vd1;
    private BACnetNode vd2;
    private InetSocketAddress at;
    /** The wire's own address as a 6-octet BACnet/IP MAC. */
    private String wireMac;

    @BeforeEach
    void setUp() throws Exception {
        wire = new DatagramSocket(0, LOOPBACK);
        wire.setSoTimeout(1500);
        network = VirtualNetwork.builder(2001).build();
        gateway = BACnetNode.builder().bindAddress(LOOPBACK).port(0).broadcastAddress(LOOPBACK)
                .broadcastPort(wire.getLocalPort()).networkNumber(100).routeTo(network)
                .device(4100, "gateway").vendor(999, "test").build();
        vd1 = BACnetNode.builder().virtualNetwork(network).device(5001, "vd1").vendor(999, "test").build();
        vd2 = BACnetNode.builder().virtualNetwork(network).device(5002, "vd2").vendor(999, "test").build();
        vd1.start();
        vd2.start();
        gateway.start();
        at = gateway.localAddress().orElseThrow();
        wireMac = HEX.formatHex(LOOPBACK.getAddress()) + String.format("%04x", wire.getLocalPort());
    }

    @AfterEach
    void tearDown() {
        for (AutoCloseable c : new AutoCloseable[] {vd1, vd2, gateway, network}) {
            try {
                if (c != null) {
                    c.close();
                }
            } catch (Exception e) {
                // closing a test fixture
            }
        }
        wire.close();
    }

    private void send(String hex) throws Exception {
        byte[] b = HEX.parseHex(hex);
        wire.send(new DatagramPacket(b, b.length, at));
    }

    /** Everything the wire receives within {@code millis}. */
    private List<String> receive(long millis) throws Exception {
        List<String> got = new ArrayList<>();
        long end = System.currentTimeMillis() + millis;
        while (System.currentTimeMillis() < end) {
            wire.setSoTimeout((int) Math.max(1, end - System.currentTimeMillis()));
            DatagramPacket p = new DatagramPacket(new byte[1500], 1500);
            try {
                wire.receive(p);
            } catch (SocketTimeoutException e) {
                break;
            }
            got.add(HEX.formatHex(Arrays.copyOf(p.getData(), p.getLength())));
        }
        return got;
    }

    private void drain() throws Exception {
        receive(300);
    }

    /** ReadProperty Object_Name of device {@code instance} (hex, 6 digits), routed with {@code npdu} as NPDU. */
    private static String readName(String npdu, String instance, int invokeId) {
        String apdu = String.format("0005%02x0c0c02%s194d", invokeId, instance);
        int len = 4 + npdu.length() / 2 + apdu.length() / 2;
        return String.format("810a%04x", len) + npdu + apdu;
    }

    @Test
    @Requirement("REQ-NET-013")
    void announcesBothNetworksOnStart() throws Exception {
        List<String> got = receive(800);
        assertThat(got).contains("810b0009018001" + "07d1", "810b000a018013006401");
    }

    @Test
    @Requirement({"REQ-NET-015", "REQ-NET-005"})
    void routesARequestToAVirtualDeviceAndTheAnswerBack() throws Exception {
        drain();
        send(readName("012407d103001389ff", "001389", 1));
        List<String> got = receive(1000);
        assertThat(got).anySatisfy(h -> assertThat(h).startsWith("810a").contains("010807d103001389" + "3001"));
        // the answer of the second device carries its own MAC
        send(readName("012407d10300138aff", "00138a", 2));
        assertThat(receive(1000)).anySatisfy(h -> assertThat(h).contains("010807d10300138a" + "3002"));
    }

    @Test
    @Requirement({"REQ-NET-018", "REQ-NET-006"})
    void aGlobalWhoIsReachesEveryVirtualDeviceAndTheGateway() throws Exception {
        drain();
        send("810b000c0120ffff00ff1008");
        List<String> got = receive(1500);
        assertThat(got).anySatisfy(h -> assertThat(h).contains("010807d103001389").contains("c4020013" + "89"));
        assertThat(got).anySatisfy(h -> assertThat(h).contains("010807d10300138a").contains("c402001" + "38a"));
        assertThat(got).anySatisfy(h -> assertThat(h).contains("c4020010" + "04")); // the gateway's own I-Am
    }

    @Test
    @Requirement("REQ-NET-019")
    void aLocalWhoIsReachesOnlyTheGateway() throws Exception {
        drain();
        send("810b000801001008");
        List<String> got = receive(1200);
        assertThat(got).anySatisfy(h -> assertThat(h).contains("c402001004"));
        assertThat(got).noneSatisfy(h -> assertThat(h).contains("07d1"));
    }

    @Test
    @Requirement("REQ-NET-018")
    void aRemoteBroadcastToTheVirtualNetworkReachesItsDevicesOnly() throws Exception {
        drain();
        send("810b000c012007d100ff1008");
        List<String> got = receive(1500);
        assertThat(got).anySatisfy(h -> assertThat(h).contains("010807d103001389"));
        assertThat(got).anySatisfy(h -> assertThat(h).contains("010807d10300138a"));
        assertThat(got).noneSatisfy(h -> assertThat(h).contains("c402001004"));
    }

    @Test
    @Requirement("REQ-NET-018")
    void aWhoIsWithARangeReachesTheDevicesInIt() throws Exception {
        drain();
        // global Who-Is 5002..5002
        send("810b00120120ffff00ff10080a138a1a138a");
        List<String> got = receive(1200);
        assertThat(got).anySatisfy(h -> assertThat(h).contains("010807d10300138a"));
        assertThat(got).noneSatisfy(h -> assertThat(h).contains("010807d103001389"));
    }

    @Test
    @Requirement({"REQ-NET-014", "REQ-NET-005"})
    void answersWhoIsRouterToNetworkForTheVirtualNetworkOnly() throws Exception {
        drain();
        send("810a0007018000");
        assertThat(receive(800)).containsExactly("810b000901800107d1");
        send("810b0007018000"); // as a broadcast, the way most clients ask: still one answer
        assertThat(receive(800)).containsExactly("810b000901800107d1");
        send("810a000901800007d1");
        assertThat(receive(800)).contains("810b000901800107d1");
        send("810a0009018000e679");
        assertThat(receive(800)).noneSatisfy(h -> assertThat(h).contains("018001"));
        send("810a00090180000064");
        assertThat(receive(800)).noneSatisfy(h -> assertThat(h).contains("018001"));
    }

    @Test
    @Requirement("REQ-NET-024")
    void answersWhatIsNetworkNumberWithTheRealNetwork() throws Exception {
        drain();
        send("810a0007018012");
        assertThat(receive(800)).contains("810b000a018013006401");
    }

    @Test
    @Requirement({"REQ-NET-021", "REQ-NET-007"})
    void rejectsAnUnknownNetworkToAUnicastOnly() throws Exception {
        drain();
        send(readName("0124e67903001389ff", "001389", 3));
        assertThat(receive(800)).contains("810a000a01800301e679");
        byte[] b = HEX.parseHex(readName("0124e67903001389ff", "001389", 4));
        b[1] = 0x0b; // the same as a broadcast
        wire.send(new DatagramPacket(b, b.length, at));
        assertThat(receive(800)).isEmpty();
    }

    @Test
    @Requirement("REQ-NET-017")
    void discardsAMessageWhoseHopCountReachesZero() throws Exception {
        drain();
        send(readName("012407d10300138901", "001389", 5));
        assertThat(receive(800)).isEmpty();
        send(readName("012407d10300138902", "001389", 6));
        assertThat(receive(1000)).anySatisfy(h -> assertThat(h).contains("010807d103001389"));
    }

    @Test
    @Requirement("REQ-NET-022")
    void rejectsAnUnknownMessageTypeAddressedToIt() throws Exception {
        drain();
        send("810a000701807f");
        assertThat(receive(800)).anySatisfy(h -> assertThat(h).startsWith("810a000a01800303"));
    }

    @Test
    @Requirement("REQ-NET-020")
    void discardsAMessageWhoseSourceIsADirectlyConnectedNetwork() throws Exception {
        drain();
        send(readName("012c07d10300138900640101ff", "001389", 7));
        assertThat(receive(800)).isEmpty();
        send(readName("012c07d103001389" + "07d10101ff", "001389", 8));
        assertThat(receive(800)).isEmpty();
    }

    @Test
    @Requirement("REQ-NET-026")
    void answersAnInitializeRoutingTableQueryAndChangesNothing() throws Exception {
        drain();
        send("810a000801800600");
        assertThat(receive(800)).contains("810a0010018007" + "0200640100" + "07d10200");
        // with ports: the same answer, the table is not changed
        send("810a000c01800601" + "0bb8" + "0100");
        assertThat(receive(800)).contains("810a0010018007" + "0200640100" + "07d10200");
        assertThat(((DefaultBACnetNode) gateway).learnedRoutes()).isEmpty();
    }

    @Test
    @Requirement({"REQ-NET-016", "REQ-NET-025", "REQ-NET-006"})
    void sendsTheAnswerToARemoteRequesterThroughItsRouter() throws Exception {
        drain();
        // a request from device 0x2a on network 300 (0x012c), through the router that the wire plays
        send(readName("012c07d103001389" + "012c012a" + "ff", "001389", 9));
        List<String> got = receive(1000);
        assertThat(got).anySatisfy(h -> assertThat(h).startsWith("810a")
                .contains("0128" + "012c012a" + "07d103001389"));
        assertThat(((DefaultBACnetNode) gateway).learnedRoutes()).singleElement()
                .satisfies(e -> assertThat(e.network()).isEqualTo(300));
    }

    @Test
    @Requirement("REQ-NET-025")
    void learnsTheNetworksOfAnIAmRouterToNetworkBoundedAndNeverItsOwn() throws Exception {
        drain();
        for (int part = 0; part < 2; part++) {
            StringBuilder nets = new StringBuilder(part == 0 ? "006407d1" : "");
            for (int n = 0; n < 600; n++) {
                nets.append(String.format("%04x", 3000 + part * 600 + n));
            }
            String npdu = "018001" + nets;
            send(String.format("810b%04x", 4 + npdu.length() / 2) + npdu);
        }
        Thread.sleep(300);
        List<DefaultBACnetNode.LearnedRoute> routes = ((DefaultBACnetNode) gateway).learnedRoutes();
        assertThat(routes).hasSizeLessThanOrEqualTo(1024);
        assertThat(routes).noneMatch(e -> e.network() == 100 || e.network() == 2001);
    }

    @Test
    @Requirement("REQ-NET-029")
    void keepsRoutingWhenItsOwnDeviceIsDisabled() throws Exception {
        drain();
        ((DefaultBACnetNode) gateway).communication(com.monindo.protocol.bacnet.CommunicationState.DISABLED);
        send(readName("012407d103001389ff", "001389", 10));
        assertThat(receive(1000)).anySatisfy(h -> assertThat(h).contains("010807d103001389"));
        send("810a0007018000");
        assertThat(receive(800)).contains("810b000901800107d1");
    }

    @Test
    void theRequesterAddressIsTheOriginalOneOnlyBehindTheGatewaysIpv4Port() throws Exception {
        DefaultBACnetNode device = (DefaultBACnetNode) vd1;
        BACnetAddress router = BACnetAddress.link(DefaultBACnetNode.routerMac());
        byte[] ip = HEX.parseHex("c0a80105bac0");
        assertThat(device.requesterAddress(BACnetAddress.remote(router, 100, ip)))
                .isEqualTo(new InetSocketAddress(InetAddress.getByName("192.168.1.5"), 47808));
        assertThat(device.requesterAddress(BACnetAddress.remote(router, 300, ip))).isNull();
        assertThat(device.requesterAddress(BACnetAddress.remote(router, 100, HEX.parseHex("2a")))).isNull();
        assertThat(device.requesterAddress(router)).isNull();
        // a plain node: a routed peer has no requester address, a local one is its endpoint
        DefaultBACnetNode plain = (DefaultBACnetNode) gateway;
        InetSocketAddress local = new InetSocketAddress(LOOPBACK, 47808);
        assertThat(plain.requesterAddress(BACnetAddress.ip(local))).isEqualTo(local);
        assertThat(plain.requesterAddress(BACnetAddress.remote(local, 100, ip))).isNull();
        assertThat(wireMac).hasSize(12);
    }

    @Test
    void refusesADuplicateMacAndTheRoutersMac() throws Exception {
        BACnetNode same = BACnetNode.builder().virtualNetwork(network, new byte[] {0x00, 0x13, (byte) 0x89})
                .device(6000, "dup").vendor(999, "test").build();
        assertThatThrownBy(same::start).isInstanceOf(BACnetTransportException.class)
                .hasMessage("cannot join the virtual network: MAC 001389 is already used on virtual network 2001 by "
                        + "device instance 5001");
        same.close();
        BACnetNode router = BACnetNode.builder().virtualNetwork(network, DefaultBACnetNode.routerMac())
                .device(6001, "r").vendor(999, "test").build();
        assertThatThrownBy(router::start).isInstanceOf(BACnetTransportException.class)
                .hasMessage("cannot join the virtual network: MAC 400000 is the router's on virtual network 2001");
        router.close();
    }

    @Test
    void refusesADuplicateDeviceInstanceWhateverItsMac() throws Exception {
        BACnetNode twin = BACnetNode.builder().virtualNetwork(network, new byte[] {0x42})
                .device(5001, "twin").vendor(999, "test").build();
        assertThatThrownBy(twin::start).isInstanceOf(BACnetTransportException.class)
                .hasMessage("cannot join the virtual network: device instance 5001 is already on virtual network 2001");
        twin.close();
        BACnetNode gatewayTwin = BACnetNode.builder().virtualNetwork(network, new byte[] {0x43})
                .device(4100, "gateway twin").vendor(999, "test").build();
        assertThatThrownBy(gatewayTwin::start).isInstanceOf(BACnetTransportException.class)
                .hasMessage("cannot join the virtual network: device instance 4100 is the gateway's own");
        gatewayTwin.close();
    }

    @Test
    void aGatewayThatCannotStartLeavesTheVirtualNetworkFree() throws Exception {
        java.util.concurrent.atomic.AtomicBoolean broken = new java.util.concurrent.atomic.AtomicBoolean(true);
        java.util.concurrent.ScheduledThreadPoolExecutor scheduler =
                new java.util.concurrent.ScheduledThreadPoolExecutor(1) {
                    @Override
                    public java.util.concurrent.ScheduledFuture<?> scheduleAtFixedRate(Runnable task, long delay,
                            long period, java.util.concurrent.TimeUnit unit) {
                        if (broken.getAndSet(false)) {
                            throw new java.util.concurrent.RejectedExecutionException("busy");
                        }
                        return super.scheduleAtFixedRate(task, delay, period, unit);
                    }
                };
        try (VirtualNetwork other = VirtualNetwork.builder(2002).build();
             BACnetNode node = BACnetNode.builder().bindAddress(LOOPBACK).port(0).broadcastAddress(LOOPBACK)
                     .broadcastPort(wire.getLocalPort()).networkNumber(101).routeTo(other).scheduler(scheduler)
                     .device(4200, "second gateway").vendor(999, "test").build()) {
            assertThatThrownBy(node::start).isInstanceOf(BACnetTransportException.class);
            assertThat(node.isRunning()).isFalse();
            node.start();
            assertThat(node.isRunning()).isTrue();
        } finally {
            scheduler.shutdownNow();
        }
    }

    @Test
    void checksTheBuilderOptions() {
        assertThatThrownBy(() -> BACnetNode.builder().bindAddress(LOOPBACK).routeTo(network).device(1, "x")
                .vendor(1, "x").build()).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> BACnetNode.builder().virtualNetwork(network).build())
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> BACnetNode.builder().virtualNetwork(network).bindAddress(LOOPBACK).device(1, "x")
                .vendor(1, "x").build()).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> BACnetNode.builder().virtualNetwork(network, new byte[7]))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> VirtualNetwork.builder(0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> VirtualNetwork.builder(65535)).isInstanceOf(IllegalArgumentException.class);
    }
}
