package com.monindo.protocol.bacnet.link;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.monindo.protocol.bacnet.BACnetAddress;
import com.monindo.protocol.bacnet.BACnetTransportException;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.ObjectType;
import com.monindo.protocol.bacnet.PropertyIdentifier;
import com.monindo.protocol.bacnet.PropertyReference;
import com.monindo.protocol.bacnet.apdu.Apdu;
import com.monindo.protocol.bacnet.apdu.ApduCodec;
import com.monindo.protocol.bacnet.apdu.PropertyCodec;
import com.monindo.protocol.bacnet.apdu.ServiceChoice;
import com.monindo.protocol.bacnet.codec.ByteReader;
import com.monindo.protocol.bacnet.codec.DecodeLimits;
import com.monindo.protocol.bacnet.kb.Requirement;
import com.monindo.protocol.bacnet.network.NpduCodec;
import com.monindo.protocol.bacnet.node.BACnetNode;
import com.monindo.protocol.bacnet.node.VirtualNetwork;
import com.monindo.protocol.bacnet.node.internal.DefaultBACnetNode;
import com.monindo.protocol.bacnet.tsm.Frames;
import java.io.IOException;
import java.net.InetAddress;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** The public data link: the in-memory network, data-link addresses and a node on an application's link. */
class DataLinkTest {

    private static final int INSTANCE = 42;

    private final InMemoryNetwork network = new InMemoryNetwork();
    private BACnetNode node;

    @AfterEach
    void close() {
        if (node != null) {
            node.close();
        }
        network.close();
    }

    private record Received(byte[] npdu, BACnetAddress source) {
    }

    /** A link of the test's network with what it received. */
    private BlockingQueue<Received> listen(DataLink link) throws IOException {
        BlockingQueue<Received> in = new LinkedBlockingQueue<>();
        link.start((npdu, source) -> in.add(new Received(npdu.clone(), source)));
        return in;
    }

    private static BACnetAddress address(int mac) {
        return BACnetAddress.link(new byte[] {(byte) mac});
    }

    private static byte[] npdu(Apdu apdu) {
        byte[] datagram = Frames.unicast(address(1), apdu instanceof Apdu.ConfirmedRequest, apdu);
        return Arrays.copyOfRange(datagram, 4, datagram.length);
    }

    private static Apdu apdu(byte[] npdu) throws Exception {
        ByteReader r = new ByteReader(npdu, 0, npdu.length);
        NpduCodec.decode(r);
        return ApduCodec.decode(r);
    }

    private BACnetNode started(DataLink link) throws BACnetTransportException {
        node = BACnetNode.builder().dataLink(link).device(INSTANCE, "linked").vendor(999, "test").build();
        node.start();
        return node;
    }

    private static byte[] readName() {
        return npdu(new Apdu.ConfirmedRequest(false, false, false, 0, 5, 7, 0, 0, ServiceChoice.READ_PROPERTY,
                PropertyCodec.encodeReadProperty(ObjectIdentifier.of(ObjectType.DEVICE, INSTANCE),
                        PropertyReference.of(PropertyIdentifier.OBJECT_NAME), 480)));
    }

    @Test
    void unicastGoesToOneLinkAndBroadcastToEveryOther() throws Exception {
        DataLink a = network.link(new byte[] {1});
        DataLink b = network.link(new byte[] {2});
        DataLink c = network.link(new byte[] {3});
        BlockingQueue<Received> atA = listen(a);
        BlockingQueue<Received> atB = listen(b);
        BlockingQueue<Received> atC = listen(c);

        a.send(new byte[] {9}, address(2));
        a.broadcast(new byte[] {8});

        assertThat(atB.poll(2, TimeUnit.SECONDS).npdu()).containsExactly(9);
        Received broadcast = atB.poll(2, TimeUnit.SECONDS);
        assertThat(broadcast.npdu()).containsExactly(8);
        assertThat(broadcast.source()).isEqualTo(address(1));
        assertThat(atC.poll(2, TimeUnit.SECONDS).npdu()).containsExactly(8);
        assertThat(atA).isEmpty();
        assertThat(network.dropped()).isZero();
    }

    @Test
    @Requirement({"REQ-NET-015", "REQ-NET-005"})
    void aGatewayOnAnApplicationsLinkRoutesToItsVirtualDevices() throws Exception {
        HexFormat hex = HexFormat.of();
        DataLink client = network.link(new byte[] {2});
        BlockingQueue<Received> in = listen(client);
        try (VirtualNetwork virtual = VirtualNetwork.builder(2001).build();
             BACnetNode gateway = BACnetNode.builder().dataLink(network.link(new byte[] {1})).networkNumber(100)
                     .routeTo(virtual).device(4100, "gateway").vendor(999, "test").build();
             BACnetNode device = BACnetNode.builder().virtualNetwork(virtual).device(5001, "vd")
                     .vendor(999, "test").build()) {
            device.start();
            gateway.start();
            // ReadProperty Object_Name of device 5001, to DNET 2001 / DADR 001389 through the gateway (MAC 1)
            client.send(hex.parseHex("012407d103001389ff" + "0005010c0c02001389194d"), address(1));
            String answer = null;
            Received r = in.poll(2, TimeUnit.SECONDS);
            while (r != null && answer == null) {
                String h = hex.formatHex(r.npdu());
                if (h.startsWith("010807d103001389")) {
                    answer = h;
                    assertThat(r.source()).isEqualTo(address(1));
                } else {
                    r = in.poll(2, TimeUnit.SECONDS); // the gateway's start-up announcements come first
                }
            }
            // the answer comes back from the virtual network: SNET 2001, SADR = the device's MAC
            assertThat(answer).isNotNull().startsWith("010807d103001389" + "30010c");
        }
    }

    @Test
    void theNetworkDropsWhatItCannotDeliver() throws Exception {
        try (InMemoryNetwork small = new InMemoryNetwork(1)) {
            DataLink a = small.link(new byte[] {1});
            DataLink b = small.link(new byte[] {2});
            small.link(new byte[] {3}); // never started
            listen(a);
            CountDownLatch entered = new CountDownLatch(1);
            CountDownLatch release = new CountDownLatch(1);
            b.start((npdu, source) -> {
                entered.countDown();
                try {
                    release.await();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                throw new IllegalStateException("a receiver that fails does not stop its link");
            });
            a.send(new byte[1], address(2));
            assertThat(entered.await(2, TimeUnit.SECONDS)).isTrue();
            a.send(new byte[1], address(2)); // queued
            a.send(new byte[1], address(2)); // the queue of one is full
            a.send(new byte[1], address(9)); // nobody
            a.send(new byte[1], address(3)); // not started
            assertThat(small.dropped()).isEqualTo(3);
            release.countDown();
        }
    }

    @Test
    void theNetworkRefusesWhatCannotWork() throws Exception {
        assertThatThrownBy(() -> new InMemoryNetwork(0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new InMemoryNetwork(65_536)).isInstanceOf(IllegalArgumentException.class);
        DataLink a = network.link(new byte[] {1});
        assertThatThrownBy(() -> network.link(new byte[] {1})).isInstanceOf(IllegalArgumentException.class);
        listen(a);
        assertThatThrownBy(() -> listen(a)).isInstanceOf(IOException.class);
        assertThatThrownBy(() -> a.send(new byte[1], BACnetAddress.sc(new byte[6]))).isInstanceOf(IOException.class);
        a.close();
        assertThatThrownBy(() -> a.send(new byte[1], address(2))).isInstanceOf(IOException.class);
        assertThatThrownBy(() -> a.broadcast(new byte[1])).isInstanceOf(IOException.class);
        assertThatThrownBy(() -> listen(a)).isInstanceOf(IOException.class);
        network.link(new byte[] {1}); // the MAC is free again
        network.close();
        assertThatThrownBy(() -> network.link(new byte[] {4})).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void aDataLinkAddressHasOneToEightOctets() {
        assertThatThrownBy(() -> BACnetAddress.link(new byte[0])).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> BACnetAddress.link(new byte[9])).isInstanceOf(IllegalArgumentException.class);
        BACnetAddress a = address(0x0a);
        assertThat(a).isEqualTo(address(0x0a)).hasSameHashCodeAs(address(0x0a)).isNotEqualTo(address(0x0b));
        assertThat(a.linkMac()).containsExactly(0x0a);
        assertThat(a.socketAddress()).isNull();
        assertThat(a.vmac()).isNull();
        assertThat(a.isSecureConnect()).isFalse();
        assertThat(a).hasToString("link:0a");
        BACnetAddress remote = BACnetAddress.remote(a, 5, new byte[] {1});
        assertThat(remote.linkMac()).containsExactly(0x0a);
        assertThat(remote).hasToString("link:0a/net 5/mac 01").isNotEqualTo(a);
    }

    @Test
    void aDataLinkReplacesTheOtherLinks() {
        DataLink link = network.link(new byte[] {1});
        assertThatThrownBy(() -> BACnetNode.builder().dataLink(link).bindAllInterfaces().build())
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> BACnetNode.builder().dataLink(link)
                .bindAddress(InetAddress.getLoopbackAddress()).build()).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> BACnetNode.builder().dataLink(null)).isInstanceOf(NullPointerException.class);
    }

    @Test
    @Requirement({"REQ-LINK-001", "REQ-LINK-002"})
    void aNodeOnADataLinkExchangesBareNpdus() throws Exception {
        DataLink mine = network.link(new byte[] {2});
        BlockingQueue<Received> in = listen(mine);
        started(network.link(new byte[] {1}));
        assertThat(((DefaultBACnetNode) node).usesDataLink()).isTrue();
        assertThat(node.localAddress()).isEmpty();

        mine.send(readName(), address(1));

        Received answer = in.poll(2, TimeUnit.SECONDS);
        assertThat(answer.source()).isEqualTo(address(1));
        assertThat(answer.npdu()[0]).isEqualTo((byte) 1); // the NPDU version: no BVLC on a data link
        assertThat(apdu(answer.npdu())).isInstanceOf(Apdu.ComplexAck.class);
    }

    /** A data link does not say what was a broadcast: the node knows only the global broadcast of the NPDU. */
    @Test
    @Requirement("REQ-TSM-005")
    void aConfirmedRequestToTheGlobalBroadcastGetsNoAnswerOnADataLink() throws Exception {
        DataLink mine = network.link(new byte[] {2});
        BlockingQueue<Received> in = listen(mine);
        started(network.link(new byte[] {1}));
        Apdu read = new Apdu.ConfirmedRequest(false, false, false, 0, 5, 7, 0, 0, ServiceChoice.READ_PROPERTY,
                PropertyCodec.encodeReadProperty(ObjectIdentifier.of(ObjectType.DEVICE, INSTANCE),
                        PropertyReference.of(PropertyIdentifier.OBJECT_NAME), 480));
        byte[] global = Frames.broadcast(true, read); // DNET 65535
        byte[] local = Frames.broadcast(false, read);

        mine.broadcast(Arrays.copyOfRange(global, 4, global.length));
        assertThat(in.poll(300, TimeUnit.MILLISECONDS)).isNull();
        mine.broadcast(Arrays.copyOfRange(local, 4, local.length)); // the node cannot know that this was a broadcast
        assertThat(apdu(in.poll(2, TimeUnit.SECONDS).npdu())).isInstanceOf(Apdu.ComplexAck.class);
    }

    @Test
    @Requirement("REQ-LINK-002")
    void whatIsNotAnNpduOfALocalDataLinkDeviceIsDropped() throws Exception {
        List<String> events = new CopyOnWriteArrayList<>();
        Scripted link = new Scripted();
        node = BACnetNode.builder().dataLink(link).device(INSTANCE, "linked").vendor(999, "test")
                .diagnosticListener(e -> events.add(e.detail())).build();
        node.start();

        link.receiver.receive(readName(), address(2));
        assertThat(link.sent.poll(2, TimeUnit.SECONDS)).isNotNull();

        link.receiver.receive(new byte[DataLink.MAX_NPDU_LENGTH + 1], address(2));
        link.receiver.receive(readName(), BACnetAddress.sc(new byte[6]));
        link.receiver.receive(readName(), BACnetAddress.remote(address(2), 5, new byte[] {1}));
        link.receiver.receive(null, address(2));
        link.receiver.receive(new byte[] {1}, address(2)); // too short to be an NPDU
        assertThat(link.sent.poll(200, TimeUnit.MILLISECONDS)).isNull();
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
        while (!events.containsAll(List.of("oversized NPDU", "not an NPDU from a data-link address"))
                && System.nanoTime() < deadline) {
            Thread.sleep(10);
        }
        assertThat(events).contains("oversized NPDU", "not an NPDU from a data-link address");

        node.close();
        assertThat(link.closed).isTrue();
        link.receiver.receive(readName(), address(2)); // ignored after close
        assertThat(link.sent).isEmpty();
    }

    @Test
    void aLinkThatFailsDoesNotFailTheNode() throws Exception {
        Scripted broken = new Scripted();
        broken.startFailure = new IllegalStateException("no medium");
        node = BACnetNode.builder().dataLink(broken).device(INSTANCE, "linked").vendor(999, "test").build();
        assertThatThrownBy(node::start).isInstanceOf(BACnetTransportException.class);
        broken.startFailure = null;
        node.start();
        broken.sendFailure = new IllegalStateException("cable");
        broken.receiver.receive(readName(), address(2));
        broken.sendFailure = null;
        broken.receiver.receive(readName(), address(2));
        assertThat(broken.sent.poll(2, TimeUnit.SECONDS)).isNotNull();
    }

    /** A link the test drives by hand. */
    private static final class Scripted implements DataLink {
        final BlockingQueue<byte[]> sent = new LinkedBlockingQueue<>();
        volatile Receiver receiver;
        volatile RuntimeException startFailure;
        volatile RuntimeException sendFailure;
        volatile boolean closed;

        @Override
        public void start(Receiver r) {
            if (startFailure != null) {
                throw startFailure;
            }
            receiver = r;
        }

        @Override
        public void send(byte[] npdu, BACnetAddress destination) {
            if (sendFailure != null) {
                throw sendFailure;
            }
            sent.add(npdu.clone());
        }

        @Override
        public void broadcast(byte[] npdu) {
            sent.add(npdu.clone());
        }

        @Override
        public void close() {
            closed = true;
        }
    }
}
