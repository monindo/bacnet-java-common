package com.monindo.protocol.bacnet.node.internal;

import static org.assertj.core.api.Assertions.assertThat;

import com.monindo.protocol.bacnet.BACnetAddress;
import com.monindo.protocol.bacnet.codec.ByteReader;
import com.monindo.protocol.bacnet.codec.DecodeException;
import com.monindo.protocol.bacnet.kb.Requirement;
import com.monindo.protocol.bacnet.network.Npdu;
import com.monindo.protocol.bacnet.network.NpduCodec;
import com.monindo.protocol.bacnet.node.VirtualNetwork;
import com.monindo.protocol.bacnet.transport.Link;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.UnknownHostException;
import java.util.Arrays;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.atomic.AtomicInteger;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.lifecycle.AfterContainer;

/**
 * Any NPDU, from either port, leaves the router in a sound state: no exception escapes, nothing longer than an NPDU
 * goes out, the table stays bounded. The NPDUs start from routed headers (DNET, SNET, DLEN 0..8, hop counts 0, 1 and
 * 255, network messages) and are then truncated or mutated.
 */
class RouterProperties {

    private static final ScheduledExecutorService SCHEDULER = Executors.newSingleThreadScheduledExecutor();
    private static final DefaultVirtualNetwork NETWORK = (DefaultVirtualNetwork) VirtualNetwork.builder(2001)
            .maxDevices(4).build();
    private static final AtomicInteger SENT = new AtomicInteger();
    private static final AtomicInteger TOO_LONG = new AtomicInteger();
    private static final Router ROUTER = start();

    private static Router start() {
        Link link = new Link() {
            @Override
            public void send(byte[] datagram, BACnetAddress destination) {
                count(datagram);
            }

            @Override
            public void broadcast(byte[] datagram) {
                count(datagram);
            }

            @Override
            public void close() {
            }
        };
        Router.Host host = new Router.Host() {
            @Override
            public Link realLink() {
                return link;
            }

            @Override
            public int realNetwork() {
                return 100;
            }

            @Override
            public byte[] realMac(BACnetAddress station) {
                InetSocketAddress s = station.socketAddress();
                if (s == null) {
                    return new byte[0];
                }
                byte[] ip = s.getAddress().getAddress();
                return new byte[] {ip[0], ip[1], ip[2], ip[3], (byte) (s.getPort() >> 8), (byte) s.getPort()};
            }

            @Override
            public BACnetAddress realAddress(byte[] mac) {
                if (mac.length != 6) {
                    return null;
                }
                try {
                    return BACnetAddress.ip(InetAddress.getByAddress(Arrays.copyOf(mac, 4)),
                            Math.max(1, ((mac[4] & 0xFF) << 8) | (mac[5] & 0xFF)));
                } catch (UnknownHostException e) {
                    return null;
                }
            }

            @Override
            public boolean realIsIpv4() {
                return true;
            }

            @Override
            public void deliverLocal(byte[] npdu, boolean broadcast) {
                assertThat(npdu.length).isLessThanOrEqualTo(Router.MAX_NPDU);
            }

            @Override
            public int deviceInstance() {
                return 4100;
            }

            @Override
            public void discarded(BACnetAddress peer, String detail) {
                assertThat(detail).isNotBlank();
            }

            @Override
            public void malformed(BACnetAddress peer, String detail) {
                assertThat(detail).isNotBlank();
            }

            @Override
            public void sendFailed(BACnetAddress peer, String detail) {
                assertThat(detail).isNotBlank();
            }

            @Override
            public ScheduledExecutorService scheduler() {
                return SCHEDULER;
            }
        };
        Router r = new Router(host, NETWORK);
        try {
            r.start();
            for (int i = 1; i <= 3; i++) {
                NETWORK.attach(new byte[] {0, 0x13, (byte) (0x88 + i)}, 5000 + i, (npdu, source, broadcast) -> {
                    if (npdu.length > Router.MAX_NPDU) {
                        TOO_LONG.incrementAndGet();
                    }
                });
            }
        } catch (java.io.IOException e) {
            throw new IllegalStateException(e);
        }
        return r;
    }

    private static void count(byte[] datagram) {
        SENT.incrementAndGet();
        if (datagram.length - 4 > Router.MAX_NPDU) {
            TOO_LONG.incrementAndGet();
        }
    }

    @AfterContainer
    static void stop() {
        ROUTER.stop();
        NETWORK.close();
        SCHEDULER.shutdownNow();
    }

    @Provide
    Arbitrary<byte[]> npdus() {
        Arbitrary<String> header = Arbitraries.of(
                "012407d103001389ff", "012407d103001389" + "01", "012407d103001389" + "00", "012007d100ff",
                "0120ffff00ff", "0100", "012c07d103001389012c012aff", "0128ffff00006401", "012c0064060a0000010001"
                        + "012c012a05", "0124012c012aff", "01240064" + "06c0a80105bac0ff", "01a007d103001389ff",
                "0180", "018000", "018000012c", "018001012c0064", "01800301012c", "018004012c", "018005012c",
                "01800600", "0180060101", "018012", "01801301", "01807f", "0180800001", "0124ffff08" + "0102030405060708ff",
                "01287d1308" + "0102030405060708ff", "0120" + "07d1" + "09" + "010203040506070809ff");
        Arbitrary<byte[]> tail = Arbitraries.bytes().array(byte[].class).ofMaxSize(64);
        return header.flatMap(h -> tail.map(t -> {
            byte[] head = java.util.HexFormat.of().parseHex(h);
            byte[] all = Arrays.copyOf(head, head.length + t.length);
            System.arraycopy(t, 0, all, head.length, t.length);
            return all;
        })).flatMap(b -> Arbitraries.integers().between(0, 2).flatMap(mode -> switch (mode) {
            case 0 -> Arbitraries.just(b);
            case 1 -> Arbitraries.integers().between(0, b.length).map(n -> Arrays.copyOf(b, n));
            default -> Arbitraries.integers().between(0, Math.max(0, b.length - 1)).flatMap(i ->
                    Arbitraries.bytes().map(v -> {
                        byte[] c = b.clone();
                        if (c.length > 0) {
                            c[i] = v;
                        }
                        return c;
                    }));
        }));
    }

    @Property(tries = 4000)
    @Requirement({"REQ-NET-017", "REQ-NET-020", "REQ-NET-025"})
    void anyNpduFromTheRealPortLeavesTheRouterSound(@ForAll("npdus") byte[] npdu, @ForAll boolean broadcast)
            throws Exception {
        byte[] datagram = new byte[4 + npdu.length];
        datagram[0] = (byte) 0x81;
        datagram[1] = (byte) (broadcast ? 0x0b : 0x0a);
        datagram[2] = (byte) (datagram.length >> 8);
        datagram[3] = (byte) datagram.length;
        System.arraycopy(npdu, 0, datagram, 4, npdu.length);
        Npdu n;
        try {
            n = NpduCodec.decode(new ByteReader(datagram, 4, npdu.length));
        } catch (DecodeException e) {
            return; // the node drops it before the router
        }
        BACnetAddress origin = BACnetAddress.ip(new InetSocketAddress(InetAddress.getByName("192.0.2.9"), 47808));
        if (ROUTER.fromReal(n, datagram, origin, broadcast) && n.isNetworkMessage()) {
            ROUTER.networkMessageFromReal(n, datagram, origin, broadcast);
        }
        assertThat(ROUTER.routes()).hasSizeLessThanOrEqualTo(Router.MAX_LEARNED);
        assertThat(TOO_LONG.get()).isZero();
    }

    @Property(tries = 4000)
    @Requirement({"REQ-NET-017", "REQ-NET-020"})
    void anyNpduFromTheVirtualPortLeavesTheRouterSound(@ForAll("npdus") byte[] npdu, @ForAll boolean broadcast) {
        ROUTER.fromVirtual(npdu, new byte[] {0, 0x13, (byte) 0x89}, broadcast);
        assertThat(TOO_LONG.get()).isZero();
        assertThat(ROUTER.routes()).hasSizeLessThanOrEqualTo(Router.MAX_LEARNED);
    }
}
