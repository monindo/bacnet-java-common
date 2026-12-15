package com.monindo.protocol.bacnet.node.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.monindo.protocol.bacnet.BACnetAddress;
import com.monindo.protocol.bacnet.BroadcastDistributionEntry;
import com.monindo.protocol.bacnet.codec.DecodeException;
import com.monindo.protocol.bacnet.diagnostics.DiagnosticEvent.Kind;
import com.monindo.protocol.bacnet.kb.Requirement;
import com.monindo.protocol.bacnet.node.BbmdSettings;
import com.monindo.protocol.bacnet.transport.Bvlc;
import com.monindo.protocol.bacnet.transport.Bvlc6;
import com.monindo.protocol.bacnet.transport.Bvlc6Codec;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** The BACnet/IPv6 link and its BBMD on a wire that only records what is sent. */
class Bip6LinkTest {

    private static final InetSocketAddress OWN = at("fd00::1");
    private static final InetSocketAddress A = at("fd00::a");
    private static final InetSocketAddress B = at("fd00::b");
    private static final InetSocketAddress PEER = at("fd00::99");
    private static final int DEVICE = 1001;
    private static final HexFormat HEX = HexFormat.of();
    /** A local Who-Is NPDU. */
    private static final byte[] NPDU = HEX.parseHex("01001008");

    private static InetSocketAddress at(String ip) {
        try {
            return new InetSocketAddress(InetAddress.getByName(ip), 47808);
        } catch (UnknownHostException e) {
            throw new AssertionError(e);
        }
    }

    /** One datagram on the wire; {@code to} is null for a multicast. */
    private record Sent(String hex, InetSocketAddress to) {
    }

    private record Delivered(String frame, InetSocketAddress from) {
    }

    private static final class Timers extends ScheduledThreadPoolExecutor {
        final List<Runnable> tasks = new ArrayList<>();

        Timers() {
            super(1);
        }

        @Override
        public ScheduledFuture<?> schedule(Runnable command, long delay, TimeUnit unit) {
            tasks.add(command);
            return super.schedule(() -> { }, 1, TimeUnit.DAYS);
        }
    }

    private final Timers timers = new Timers();
    private final List<Sent> sent = new ArrayList<>();
    private final List<Delivered> delivered = new ArrayList<>();
    private final List<Kind> reports = new ArrayList<>();
    private boolean answers = true;

    private final Bip6Link.Wire wire = new Bip6Link.Wire() {
        @Override
        public void send(byte[] datagram, InetSocketAddress destination) {
            sent.add(new Sent(HEX.formatHex(datagram), destination));
        }

        @Override
        public void multicast(byte[] datagram) {
            sent.add(new Sent(HEX.formatHex(datagram), null));
        }

        @Override
        public InetSocketAddress own() {
            return OWN;
        }

        @Override
        public void close() {
        }
    };

    private final Bip6Link.Host host = new Bip6Link.Host() {
        @Override
        public void deliver(byte[] frame, InetSocketAddress source) {
            delivered.add(new Delivered(HEX.formatHex(frame), source));
        }

        @Override
        public void report(Kind kind, InetSocketAddress peer, String detail) {
            reports.add(kind);
        }

        @Override
        public boolean answers() {
            return answers;
        }
    };

    @AfterEach
    void shutDown() {
        timers.shutdownNow();
    }

    private Bip6Link link() {
        return new Bip6Link(wire, host, DEVICE, null, timers, 1000);
    }

    private Bip6Link bbmd(BbmdSettings.Builder settings) {
        BbmdSettings s = settings.build();
        Bip6Link link = link();
        link.bbmd(new Bbmd6(s, new BbmdTables(s, (k, p, d) -> reports.add(k), System::nanoTime), wire,
                (k, p, d) -> reports.add(k)));
        return link;
    }

    private static void receive(Bip6Link link, byte[] message, InetSocketAddress from) {
        byte[] copy = message.clone();
        link.receive(copy, copy.length, from);
    }

    private static byte[] frame(int function) {
        byte[] out = new byte[4 + NPDU.length];
        out[0] = (byte) Bvlc.TYPE_BIP;
        out[1] = (byte) function;
        out[3] = (byte) out.length;
        System.arraycopy(NPDU, 0, out, 4, NPDU.length);
        return out;
    }

    private static String hex(byte[] b) {
        return HEX.formatHex(b);
    }

    private static byte[] unicast(int source, int destination) {
        return Bvlc6Codec.unicast(source, destination, NPDU, 0, NPDU.length);
    }

    private static byte[] broadcast(int function, int source) {
        return Bvlc6Codec.broadcast(function, source, NPDU, 0, NPDU.length);
    }

    private static byte[] result(int source, int code) {
        return Bvlc6Codec.value(Bvlc6.RESULT, source, code);
    }

    @Test
    @Requirement("REQ-BIP6-001")
    void codecReadsAndWritesEveryLayoutAndRefusesBrokenOnes() throws Exception {
        assertThat(hex(result(0x3e9, 0x90))).isEqualTo("820000090003e90090");
        assertThat(hex(unicast(0x3e9, 0x4a1b2c))).isEqualTo("8201000e0003e94a1b2c01001008");
        assertThat(hex(broadcast(2, 0x3e9))).isEqualTo("8202000b0003e901001008");
        assertThat(hex(Bvlc6Codec.pair(3, 0x3e9, 0x4a1b2c))).isEqualTo("8203000a0003e94a1b2c");
        assertThat(hex(Bvlc6Codec.source(6, 0x3e9))).isEqualTo("820600070003e9");
        Bvlc6 forwarded = Bvlc6Codec.decode(Bvlc6Codec.forwarded(7, A, NPDU, 0, 4), 29);
        assertThat(forwarded.address()).isEqualTo(A);
        assertThat(forwarded.npduOffset()).isEqualTo(25);
        assertThat(Bvlc6Codec.decode(Bvlc6Codec.forwardedResolution(7, 8, A), 28).address()).isEqualTo(A);
        assertThat(Bvlc6Codec.decode(Bvlc6Codec.delete(7, A), 25).address()).isEqualTo(A);

        for (String bad : new String[] {"8102000b0003e901001008", "8202000c0003e901001008", "8202000a0003e901001008",
                "820300090003e94a1b", "8203000b0003e94a1b2c00", "820d00070003e9", "820200",
                "820800180003e9fd00000000000000000000000000001" + "0ba",
                "820800190003e9fd000000000000000000000000000010" + "0000"}) {
            byte[] data = HEX.parseHex(bad);
            assertThatThrownBy(() -> Bvlc6Codec.decode(data, data.length)).as(bad).isInstanceOf(DecodeException.class);
        }
        Bip6Link link = link();
        receive(link, HEX.parseHex("820d00070003e9"), A);
        assertThat(reports).containsExactly(Kind.MALFORMED_DATAGRAM);
        assertThat(delivered).isEmpty();
    }

    @Test
    @Requirement({"REQ-BIP6-004", "REQ-BIP6-009"})
    void deliversItsUnicastsAndTheGroupsBroadcasts() throws IOException {
        Bip6Link link = link();
        receive(link, unicast(5, 999), A);
        assertThat(delivered).isEmpty();
        receive(link, unicast(5, DEVICE), A);
        receive(link, broadcast(2, 6), B);
        assertThat(delivered).extracting(Delivered::from).containsExactly(A, B);
        assertThat(delivered.get(0).frame()).isEqualTo(hex(frame(Bvlc.ORIGINAL_UNICAST_NPDU)));
        assertThat(delivered.get(1).frame()).isEqualTo(hex(frame(Bvlc.ORIGINAL_BROADCAST_NPDU)));

        link.broadcast(frame(Bvlc.ORIGINAL_BROADCAST_NPDU));
        link.send(frame(Bvlc.ORIGINAL_UNICAST_NPDU), BACnetAddress.ip(A));
        assertThat(sent).containsExactly(new Sent(hex(broadcast(2, DEVICE)), null),
                new Sent(hex(unicast(DEVICE, 5)), A));
    }

    @Test
    @Requirement("REQ-BIP6-007")
    void resolvesAnUnknownDestinationAndSendsWhatItHeld() throws IOException {
        Bip6Link link = link();
        link.send(frame(Bvlc.ORIGINAL_UNICAST_NPDU), BACnetAddress.ip(A));
        assertThat(sent).containsExactly(new Sent(hex(Bvlc6Codec.source(6, DEVICE)), A));
        receive(link, Bvlc6Codec.pair(7, 5, DEVICE), A);
        assertThat(sent).last().isEqualTo(new Sent(hex(unicast(DEVICE, 5)), A));
        assertThat(link.heldDestinations()).isZero();
    }

    @Test
    @Requirement({"REQ-BIP6-003", "REQ-BIP6-007"})
    void boundsWhatItHoldsAndWhatItRemembers() throws IOException {
        Bip6Link link = link();
        for (int i = 0; i <= Bip6Link.MAX_HELD; i++) {
            link.send(frame(Bvlc.ORIGINAL_UNICAST_NPDU), BACnetAddress.ip(A));
        }
        assertThat(reports).containsExactly(Kind.OVERLOAD);
        for (int i = 0; i < Bip6Link.MAX_RESOLVING; i++) {
            link.send(frame(Bvlc.ORIGINAL_UNICAST_NPDU), BACnetAddress.ip(at("fd00::1:" + Integer.toHexString(i))));
        }
        assertThat(link.heldDestinations()).isEqualTo(Bip6Link.MAX_RESOLVING);
        List.copyOf(timers.tasks).forEach(Runnable::run); // the time is up
        assertThat(link.heldDestinations()).isZero();
        sent.clear();
        receive(link, Bvlc6Codec.pair(7, 5, DEVICE), A);
        assertThat(sent).as("an expired datagram is not sent").isEmpty();

        for (int i = 0; i < Bip6Link.MAX_ADDRESSES + 10; i++) {
            receive(link, broadcast(2, 5), at("fd00::2:" + Integer.toHexString(i)));
        }
        assertThat(link.knownAddresses()).isEqualTo(Bip6Link.MAX_ADDRESSES);
    }

    @Test
    @Requirement({"REQ-BIP6-005", "REQ-BIP6-006"})
    void answersForItsOwnVirtualMac() {
        Bip6Link link = link();
        receive(link, Bvlc6Codec.pair(3, 5, DEVICE), A);
        receive(link, Bvlc6Codec.pair(3, 5, 999), A);
        receive(link, Bvlc6Codec.forwardedResolution(5, DEVICE, B), PEER);
        receive(link, Bvlc6Codec.source(6, 5), A);
        assertThat(sent).containsExactly(new Sent(hex(Bvlc6Codec.pair(5, DEVICE, 5)), A),
                new Sent(hex(Bvlc6Codec.pair(5, DEVICE, 5)), B),
                new Sent(hex(Bvlc6Codec.pair(7, DEVICE, 5)), A));
    }

    @Test
    @Requirement("REQ-BIP6-008")
    void limitsTheRateOfItsAnswers() {
        Bip6Link link = new Bip6Link(wire, host, DEVICE, null, timers, 2);
        for (int i = 0; i < 10; i++) {
            receive(link, Bvlc6Codec.source(6, 5), A);
        }
        assertThat(sent).hasSizeLessThan(4);
        assertThat(reports).contains(Kind.RATE_LIMITED);
    }

    @Test
    @Requirement("REQ-BIP6-002")
    void drawsAVirtualMacWithoutADeviceAndAnotherOneWhenItIsTaken() {
        Bip6Link link = new Bip6Link(wire, host, -1, null, timers, 1000);
        int first = link.vmac();
        assertThat(first).isBetween(0x400000, 0x7FFFFF);
        link.announce();
        assertThat(sent).containsExactly(new Sent(hex(Bvlc6Codec.pair(3, first, first)), null));
        receive(link, Bvlc6Codec.pair(5, first, first), A);
        assertThat(link.vmac()).isNotEqualTo(first).isBetween(0x400000, 0x7FFFFF);
        assertThat(reports).contains(Kind.NETWORK_ERROR);
        assertThat(link().vmac()).isEqualTo(DEVICE);
    }

    @Test
    @Requirement("REQ-BIP6-010")
    void refusesBbmdRequestsWhenItIsNoBbmd() {
        Bip6Link link = link();
        receive(link, Bvlc6Codec.value(Bvlc6.REGISTER_FOREIGN_DEVICE, 5, 60), A);
        receive(link, Bvlc6Codec.delete(5, B), A);
        receive(link, broadcast(Bvlc6.DISTRIBUTE_BROADCAST_TO_NETWORK, 5), A);
        assertThat(sent).containsExactly(new Sent(hex(result(DEVICE, 0x90)), A), new Sent(hex(result(DEVICE, 0xA0)), A),
                new Sent(hex(result(DEVICE, 0xC0)), A));
        assertThat(delivered).isEmpty();
        sent.clear();
        answers = false;
        receive(link, Bvlc6Codec.delete(5, B), A);
        assertThat(sent).isEmpty();
    }

    @Test
    @Requirement({"REQ-BIP6-011", "REQ-BIP6-012"})
    void asAForeignDeviceUsesAndTrustsOnlyItsBbmd() throws IOException {
        Bip6Link link = new Bip6Link(wire, host, DEVICE, PEER, timers, 1000);
        link.send(new byte[] {(byte) 0x81, Bvlc.REGISTER_FOREIGN_DEVICE, 0, 6, 1, 44}, BACnetAddress.ip(PEER));
        link.broadcast(frame(Bvlc.ORIGINAL_BROADCAST_NPDU));
        assertThat(sent).containsExactly(new Sent(hex(Bvlc6Codec.value(9, DEVICE, 300)), PEER),
                new Sent(hex(broadcast(Bvlc6.DISTRIBUTE_BROADCAST_TO_NETWORK, DEVICE)), PEER));

        receive(link, Bvlc6Codec.forwarded(5, A, NPDU, 0, 4), B);
        receive(link, result(5, 0), B);
        assertThat(delivered).isEmpty();
        assertThat(reports).containsExactly(Kind.UNTRUSTED_FORWARD);
        receive(link, Bvlc6Codec.forwarded(5, A, NPDU, 0, 4), PEER);
        receive(link, result(6, 0x90), PEER);
        assertThat(delivered).containsExactly(new Delivered(hex(frame(Bvlc.ORIGINAL_BROADCAST_NPDU)), A),
                new Delivered("810000060090", PEER));
    }

    @Test
    @Requirement({"REQ-BIP6-013", "REQ-BIP6-014"})
    void asABbmdDistributesForItsPeersAndForeignDevicesOnly() throws IOException {
        Bip6Link link = bbmd(BbmdSettings.builder().entry(BroadcastDistributionEntry.unicast(OWN))
                .entry(BroadcastDistributionEntry.unicast(PEER)).acceptForeignDevices(2));
        receive(link, Bvlc6Codec.value(9, 8, 60), B);
        sent.clear();

        receive(link, broadcast(2, 5), A);
        String fromA = hex(Bvlc6Codec.forwarded(5, A, NPDU, 0, 4));
        assertThat(sent).containsExactly(new Sent(fromA, PEER), new Sent(fromA, B));
        sent.clear();

        receive(link, Bvlc6Codec.forwarded(6, A, NPDU, 0, 4), at("fd00::bad"));
        assertThat(sent).isEmpty();
        assertThat(reports).containsExactly(Kind.UNTRUSTED_FORWARD);
        receive(link, Bvlc6Codec.forwarded(6, A, NPDU, 0, 4), PEER);
        String relayed = hex(Bvlc6Codec.forwarded(6, A, NPDU, 0, 4));
        assertThat(sent).containsExactly(new Sent(relayed, null), new Sent(relayed, B));
        sent.clear();

        receive(link, broadcast(Bvlc6.DISTRIBUTE_BROADCAST_TO_NETWORK, 7), A);
        assertThat(sent).containsExactly(new Sent(hex(result(DEVICE, 0xC0)), A));
        sent.clear();
        receive(link, broadcast(Bvlc6.DISTRIBUTE_BROADCAST_TO_NETWORK, 8), B);
        String fromB = hex(Bvlc6Codec.forwarded(8, B, NPDU, 0, 4));
        assertThat(sent).containsExactly(new Sent(fromB, null), new Sent(fromB, PEER));
        sent.clear();

        link.broadcast(frame(Bvlc.ORIGINAL_BROADCAST_NPDU));
        String own = hex(Bvlc6Codec.forwarded(DEVICE, OWN, NPDU, 0, 4));
        assertThat(sent).containsExactly(new Sent(hex(broadcast(2, DEVICE)), null), new Sent(own, PEER),
                new Sent(own, B));
    }

    @Test
    @Requirement({"REQ-BIP6-015", "REQ-BIP6-014"})
    void asABbmdForwardsAddressResolution() {
        Bip6Link link = bbmd(BbmdSettings.builder().entry(BroadcastDistributionEntry.unicast(PEER)));
        receive(link, Bvlc6Codec.pair(3, 5, 999), A);
        String forwarded = hex(Bvlc6Codec.forwardedResolution(5, 999, A));
        assertThat(sent).containsExactly(new Sent(forwarded, null), new Sent(forwarded, PEER));
        sent.clear();
        receive(link, Bvlc6Codec.forwardedResolution(5, 999, B), at("fd00::bad"));
        assertThat(sent).isEmpty();
        receive(link, Bvlc6Codec.forwardedResolution(5, 999, B), PEER);
        assertThat(sent).containsExactly(new Sent(hex(Bvlc6Codec.forwardedResolution(5, 999, B)), null));
    }

    @Test
    @Requirement("REQ-BIP6-016")
    void asABbmdRegistersAndDeletesOnlyWhenAllowed() {
        Bip6Link none = bbmd(BbmdSettings.builder());
        receive(none, Bvlc6Codec.value(9, 8, 60), B);
        assertThat(sent).containsExactly(new Sent(hex(result(DEVICE, 0x90)), B));
        sent.clear();

        Bip6Link one = bbmd(BbmdSettings.builder().acceptForeignDevices(1));
        receive(one, Bvlc6Codec.value(9, 8, 60), B);
        receive(one, Bvlc6Codec.value(9, 9, 60), A);
        receive(one, Bvlc6Codec.delete(8, B), B);
        assertThat(sent).extracting(Sent::hex).containsExactly(hex(result(DEVICE, 0)), hex(result(DEVICE, 0x90)),
                hex(result(DEVICE, 0xA0)));
        sent.clear();

        Bip6Link deleting = bbmd(BbmdSettings.builder().acceptForeignDevices(1).allowRemoteDeletion());
        receive(deleting, Bvlc6Codec.value(9, 8, 60), B);
        receive(deleting, Bvlc6Codec.delete(8, B), B);
        assertThat(sent).extracting(Sent::hex).containsExactly(hex(result(DEVICE, 0)), hex(result(DEVICE, 0)));
    }
}
