package com.monindo.protocol.bacnet.node.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.monindo.protocol.bacnet.BACnetAddress;
import com.monindo.protocol.bacnet.diagnostics.DiagnosticEvent;
import com.monindo.protocol.bacnet.kb.Requirement;
import com.monindo.protocol.bacnet.node.BACnetNode;
import com.monindo.protocol.bacnet.node.VirtualNetwork;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.SocketTimeoutException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The router of a gateway seen from both ports: a UDP socket plays real network 100, a raw station with MAC 001e61
 * plays a device on virtual network 2001 (0x07d1). The network has room for 3 devices and an I-Am budget of 20 per
 * second, so its I-Am queue holds 67 frames.
 */
class RouterTest {

    private static final HexFormat HEX = HexFormat.of();
    private static final InetAddress LOOPBACK = InetAddress.getLoopbackAddress();
    private static final byte[] STATION = {0x00, 0x1e, 0x61};
    private static final String APDU = "0005010c0c02001389194d";

    private DatagramSocket wire;
    private DefaultVirtualNetwork network;
    private BACnetNode gateway;
    private DefaultVirtualNetwork.Station station;
    private final LinkedBlockingQueue<String> atStation = new LinkedBlockingQueue<>();
    private final LinkedBlockingQueue<DiagnosticEvent> events = new LinkedBlockingQueue<>();
    private InetSocketAddress at;
    private String wireMac;

    @BeforeEach
    void setUp() throws Exception {
        wire = new DatagramSocket(0, LOOPBACK);
        wire.setReceiveBufferSize(1 << 20);
        network = (DefaultVirtualNetwork) VirtualNetwork.builder(2001).maxDevices(3).maxIAmPerSecond(20).build();
        gateway = BACnetNode.builder().bindAddress(LOOPBACK).port(0).broadcastAddress(LOOPBACK)
                .broadcastPort(wire.getLocalPort()).networkNumber(100).routeTo(network)
                .device(4100, "gateway").vendor(999, "test").diagnosticListener(events::add).build();
        gateway.start();
        station = network.attach(STATION, 7777, (npdu, source, broadcast) -> atStation.add(HEX.formatHex(npdu)));
        at = gateway.localAddress().orElseThrow();
        wireMac = HEX.formatHex(LOOPBACK.getAddress()) + String.format("%04x", wire.getLocalPort());
        receive(400); // the start-up announcements
        atStation.clear();
        events.clear();
    }

    @AfterEach
    void tearDown() {
        gateway.close();
        network.close();
        wire.close();
    }

    private void fromWire(String hex) throws Exception {
        byte[] b = HEX.parseHex(hex);
        wire.send(new DatagramPacket(b, b.length, at));
    }

    private static String bvlc(String function, String npdu) {
        return "81" + function + String.format("%04x", 4 + npdu.length() / 2) + npdu;
    }

    private void fromStation(String npdu) {
        byte[] b = HEX.parseHex(npdu);
        network.unicast(station, DefaultVirtualNetwork.ROUTER_ADDRESS, b, 0, b.length);
    }

    private List<String> receive(long millis) throws Exception {
        List<String> got = new ArrayList<>();
        long end = System.currentTimeMillis() + millis;
        while (System.currentTimeMillis() < end) {
            wire.setSoTimeout((int) Math.max(1, end - System.currentTimeMillis()));
            DatagramPacket p = new DatagramPacket(new byte[1600], 1600);
            try {
                wire.receive(p);
            } catch (SocketTimeoutException e) {
                break;
            }
            got.add(HEX.formatHex(Arrays.copyOf(p.getData(), p.getLength())));
        }
        return got;
    }

    private String nextAtStation() throws InterruptedException {
        String s = atStation.poll(2, TimeUnit.SECONDS);
        assertThat(s).as("frame at the station").isNotNull();
        return s;
    }

    @Test
    @Requirement("REQ-NET-015")
    void deliversAMessageFromTheVirtualNetworkOnTheRealNetworkWithItsSource() throws Exception {
        fromStation("01240064" + "06" + wireMac + "ff" + APDU);
        assertThat(receive(800)).anySatisfy(h -> assertThat(h).startsWith("810a")
                .contains("010c07d103001e61" + APDU));
    }

    @Test
    @Requirement({"REQ-NET-021", "REQ-NET-007"})
    void rejectsAnUnknownNetworkAndLooksForIt() throws Exception {
        fromStation("0124012c012aff" + APDU);
        assertThat(nextAtStation()).isEqualTo("01800301012c");
        assertThat(receive(800)).contains(bvlc("0b", "018000012c"));
    }

    @Test
    @Requirement({"REQ-NET-016", "REQ-NET-025"})
    void forwardsToALearnedNetworkThroughItsRouter() throws Exception {
        fromWire(bvlc("0b", "018001012c"));
        Thread.sleep(200);
        fromStation("0124012c012aff" + APDU);
        List<String> got = receive(800);
        assertThat(got).anySatisfy(h -> assertThat(h).startsWith("810a")
                .contains("012c012c012a07d103001e61fe" + APDU));
    }

    @Test
    @Requirement("REQ-NET-027")
    void honoursRouterBusyAndRouterAvailable() throws Exception {
        fromWire(bvlc("0b", "018001012c"));
        Thread.sleep(200);
        fromWire(bvlc("0b", "018004012c"));
        Thread.sleep(200);
        fromStation("0124012c012aff" + APDU);
        assertThat(nextAtStation()).isEqualTo("01800302012c");
        fromWire(bvlc("0b", "018005012c"));
        Thread.sleep(200);
        receive(200);
        fromStation("0124012c012aff" + APDU);
        assertThat(receive(800)).anySatisfy(h -> assertThat(h).contains("012c012c012a"));
    }

    @Test
    @Requirement("REQ-NET-023")
    void rejectsAMessageTooLongForTheVirtualNetwork() throws Exception {
        String head = "012407d103001e61ff";
        String fits = head + "10" + "0".repeat(2 * (1495 - head.length() / 2 - 1));
        fromWire(bvlc("0a", fits));
        assertThat(nextAtStation()).hasSize(2 * 1497);
        String tooLong = head + "10" + "0".repeat(2 * (1497 - head.length() / 2 - 1));
        fromWire(bvlc("0a", tooLong));
        assertThat(receive(800)).contains(bvlc("0a", "01800304" + "07d1"));
    }

    @Test
    @Requirement("REQ-NET-020")
    void discardsWhatComesFromTheVirtualNetworkWithASource() throws Exception {
        fromStation("012c0064" + "06" + wireMac + "012c012a" + "ff" + APDU);
        assertThat(receive(600)).isEmpty();
        fromStation("0120ffff00ff" + "1008");
        assertThat(receive(600)).anySatisfy(h -> assertThat(h).contains("1008"));
    }

    /** The next event of {@code kind}, within 2 seconds; others are skipped. */
    private DiagnosticEvent nextEvent(DiagnosticEvent.Kind kind) throws InterruptedException {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
        while (System.nanoTime() < end) {
            DiagnosticEvent e = events.poll(100, TimeUnit.MILLISECONDS);
            if (e != null && e.kind() == kind) {
                return e;
            }
        }
        throw new AssertionError("no " + kind + " event");
    }

    @Test
    @Requirement("REQ-NET-020")
    void reportsWhyItDiscardsALoopOncePerPeerAndMinute() throws Exception {
        // for the virtual network, but SNET is network 100, the one it arrives on: a router looped it back
        String looped = "012c07d103001e61" + "0064" + "06" + wireMac + "ff" + APDU;
        for (int i = 0; i < 3; i++) {
            fromWire(bvlc("0a", looped));
        }
        DiagnosticEvent e = nextEvent(DiagnosticEvent.Kind.ROUTING_DISCARD);
        assertThat(e.detail()).isEqualTo("SNET 100 is a network of this router: a loop, or a forged source");
        assertThat(e.peer()).isEqualTo(BACnetAddress.ip((InetSocketAddress) wire.getLocalSocketAddress()));
        assertThat(e.kind().securityRelevant()).isTrue();
        Thread.sleep(300);
        assertThat(events).noneMatch(x -> x.kind() == DiagnosticEvent.Kind.ROUTING_DISCARD);
        assertThat(atStation).isEmpty();
    }

    @Test
    void reportsAMacThatNoDeviceOfTheVirtualNetworkHas() throws Exception {
        fromWire(bvlc("0a", "012407d103" + "00abcd" + "ff" + APDU));
        assertThat(nextEvent(DiagnosticEvent.Kind.ROUTING_DISCARD).detail())
                .isEqualTo("no device with MAC 00abcd on virtual network 2001");
        fromStation("0124" + "0064" + "06" + "c0a80101bac0" + "00" + APDU);
        assertThat(nextEvent(DiagnosticEvent.Kind.ROUTING_DISCARD).detail())
                .isEqualTo("hop count reached 0 on the way to network 100");
    }

    @Test
    void refusesADeviceWithTheGatewaysInstance() {
        assertThatThrownBy(() -> network.attach(new byte[] {0x42}, 4100, (npdu, source, broadcast) -> { }))
                .hasMessage("device instance 4100 is the gateway's own");
    }

    @Test
    @Requirement("REQ-NET-028")
    void answersNetworkMessagesAtABoundedRate() throws Exception {
        for (int i = 0; i < 40; i++) {
            fromWire(bvlc("0a", "018000"));
        }
        long answers = receive(700).stream().filter(h -> h.contains("01800107d1")).count();
        assertThat(answers).isBetween(1L, (long) Router.ANSWERS_PER_SECOND + 1);
    }

    @Test
    @Requirement({"REQ-VDEV-011", "REQ-NET-028"})
    void pacesTheIAmsThatLeaveTheVirtualNetworkAndBoundsTheirQueue() throws Exception {
        byte[] iAm = HEX.parseHex("0120ffff00ff" + "1000c402001e612205c491032203e7");
        for (int i = 0; i < 150; i++) {
            network.broadcast(station, iAm, 0, iAm.length, instance -> true);
        }
        long start = System.nanoTime();
        List<String> got = receive(1000);
        long elapsedMs = (System.nanoTime() - start) / 1_000_000;
        long iAms = got.stream().filter(h -> h.contains("c402001e61")).count();
        assertThat(iAms).isPositive().isLessThanOrEqualTo(20L * (elapsedMs + 999) / 1000 + 2);
        assertThat(network.router().pacedDropped()).isPositive();
        assertThat(network.droppedFrames()).isGreaterThanOrEqualTo(network.router().pacedDropped());
        assertThat(nextEvent(DiagnosticEvent.Kind.ROUTING_DISCARD).detail())
                .isEqualTo("the I-Am queue of virtual network 2001 is full");
    }
}
