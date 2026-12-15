package com.monindo.protocol.bacnet.node.internal;

import static org.assertj.core.api.Assertions.assertThat;

import com.monindo.protocol.bacnet.BroadcastDistributionEntry;
import com.monindo.protocol.bacnet.ForeignDeviceEntry;
import com.monindo.protocol.bacnet.codec.DecodeException;
import com.monindo.protocol.bacnet.diagnostics.DiagnosticEvent.Kind;
import com.monindo.protocol.bacnet.kb.Requirement;
import com.monindo.protocol.bacnet.node.BbmdSettings;
import com.monindo.protocol.bacnet.transport.BipTables;
import com.monindo.protocol.bacnet.transport.Bvlc;
import com.monindo.protocol.bacnet.transport.BvlcCodec;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

/** The forwarding and table rules of a BBMD, with a network that only records and a clock that the test moves. */
class BbmdTest {

    private static final InetSocketAddress OWN = at("10.0.0.1");
    private static final InetSocketAddress PEER = at("10.0.1.1");
    private static final InetSocketAddress LOCAL = at("10.0.0.20");
    private static final InetSocketAddress FOREIGN = at("10.0.2.30");
    private static final InetSocketAddress STRANGER = at("10.0.9.9");
    private static final byte[] NPDU = {1, 0x20, -1, -1, 0, -1, 0x10, 0x08};

    /** One sent datagram: the destination ({@code null}: local broadcast), the function and the originator. */
    private record Sent(InetSocketAddress to, byte[] datagram) {
        int function() {
            return datagram[1] & 0xFF;
        }
    }

    private final List<Sent> sent = new ArrayList<>();
    private final List<Kind> reports = new ArrayList<>();
    private final AtomicLong clock = new AtomicLong(1);

    private static InetSocketAddress at(String ip) {
        return new InetSocketAddress(ip, 47808);
    }

    private Bbmd bbmd(BbmdSettings.Builder settings) {
        return new Bbmd(settings.build(), new Bbmd.Output() {
            @Override
            public void send(byte[] datagram, InetSocketAddress destination) {
                sent.add(new Sent(destination, datagram.clone()));
            }

            @Override
            public void broadcast(byte[] datagram) {
                sent.add(new Sent(null, datagram.clone()));
            }

            @Override
            public InetSocketAddress own() {
                return OWN;
            }

            @Override
            public void report(Kind kind, InetSocketAddress peer, String detail) {
                reports.add(kind);
            }
        }, clock::get);
    }

    private static BbmdSettings.Builder pair() {
        return BbmdSettings.builder()
                .entry(BroadcastDistributionEntry.unicast(OWN))
                .entry(BroadcastDistributionEntry.unicast(PEER));
    }

    private static boolean receive(Bbmd bbmd, byte[] datagram, InetSocketAddress source) throws DecodeException {
        return bbmd.receive(BvlcCodec.decode(datagram, datagram.length), datagram, datagram.length, source);
    }

    private static byte[] broadcast(int function) {
        return BvlcCodec.wrap(function, NPDU);
    }

    private static byte[] forwarded(InetSocketAddress origin) {
        byte[] payload = new byte[6 + NPDU.length];
        System.arraycopy(BipTables.address(origin), 0, payload, 0, 6);
        System.arraycopy(NPDU, 0, payload, 6, NPDU.length);
        return BvlcCodec.wrap(Bvlc.FORWARDED_NPDU, payload);
    }

    private static byte[] register(int ttl) {
        return BvlcCodec.wrap(Bvlc.REGISTER_FOREIGN_DEVICE, new byte[] {(byte) (ttl >> 8), (byte) ttl});
    }

    private static String hex(Sent s) {
        return HexFormat.of().formatHex(s.datagram());
    }

    private Bbmd withForeignDevice() throws DecodeException {
        Bbmd bbmd = bbmd(pair().acceptForeignDevices(4));
        receive(bbmd, register(60), FOREIGN);
        sent.clear();
        return bbmd;
    }

    private List<InetSocketAddress> destinations() {
        return sent.stream().map(Sent::to).toList();
    }

    @Test
    @Requirement("REQ-BIP-005")
    void aLocalBroadcastGoesToPeersAndForeignDevicesWithItsOriginator() throws Exception {
        Bbmd bbmd = withForeignDevice();
        assertThat(receive(bbmd, broadcast(Bvlc.ORIGINAL_BROADCAST_NPDU), LOCAL)).isTrue();
        assertThat(destinations()).containsExactly(PEER, FOREIGN);
        assertThat(sent).allSatisfy(s -> assertThat(s.datagram()).isEqualTo(forwarded(LOCAL)));
    }

    @Test
    @Requirement("REQ-BIP-005")
    void aPeerWithAMaskGetsTheDirectedBroadcast() throws Exception {
        InetAddress mask = InetAddress.getByName("255.255.255.0");
        Bbmd bbmd = bbmd(BbmdSettings.builder().entry(BroadcastDistributionEntry.unicast(OWN))
                .entry(new BroadcastDistributionEntry(PEER, mask)));
        receive(bbmd, broadcast(Bvlc.ORIGINAL_BROADCAST_NPDU), LOCAL);
        assertThat(destinations()).containsExactly(at("10.0.1.255"));
    }

    @Test
    @Requirement("REQ-BIP-005")
    void itsOwnBroadcastIsDistributedToo() throws Exception {
        Bbmd bbmd = withForeignDevice();
        bbmd.originated(NPDU);
        assertThat(destinations()).containsExactly(PEER, FOREIGN);
        assertThat(sent.getFirst().datagram()).isEqualTo(forwarded(OWN));
    }

    @Test
    @Requirement("REQ-BIP-008")
    void aPeersBroadcastIsRebroadcastLocallyAndNotSentOnToPeers() throws Exception {
        Bbmd bbmd = withForeignDevice();
        assertThat(receive(bbmd, forwarded(at("10.0.1.40")), PEER)).isTrue();
        assertThat(destinations()).containsExactly(null, FOREIGN);
        assertThat(sent).allSatisfy(s -> assertThat(s.datagram()).isEqualTo(forwarded(at("10.0.1.40"))));
    }

    @Test
    @Requirement("REQ-BIP-008")
    void aPeersDirectedBroadcastIsAlreadyOnTheSubnet() throws Exception {
        InetAddress mask = InetAddress.getByName("255.255.255.0");
        Bbmd bbmd = bbmd(BbmdSettings.builder().entry(new BroadcastDistributionEntry(OWN, mask))
                .entry(BroadcastDistributionEntry.unicast(PEER)));
        receive(bbmd, forwarded(at("10.0.1.40")), PEER);
        assertThat(sent).isEmpty();
    }

    @Test
    @Requirement("REQ-BIP-013")
    void aForwardedNpduFromAStrangerIsDropped() throws Exception {
        Bbmd bbmd = withForeignDevice();
        assertThat(receive(bbmd, forwarded(at("10.0.1.40")), STRANGER)).isFalse();
        assertThat(sent).isEmpty();
        assertThat(reports).containsExactly(Kind.UNTRUSTED_FORWARD);
    }

    @Test
    void itsOwnBroadcastComingBackStops() throws Exception {
        Bbmd bbmd = withForeignDevice();
        assertThat(receive(bbmd, forwarded(OWN), PEER)).isFalse();
        assertThat(sent).isEmpty();
    }

    @Test
    @Requirement({"REQ-BIP-005", "REQ-BIP-007"})
    void aRegisteredForeignDeviceReachesEverybodyButItself() throws Exception {
        Bbmd bbmd = withForeignDevice();
        assertThat(receive(bbmd, broadcast(Bvlc.DISTRIBUTE_BROADCAST_TO_NETWORK), FOREIGN)).isTrue();
        assertThat(destinations()).containsExactly(null, PEER);
        assertThat(sent).allSatisfy(s -> assertThat(s.datagram()).isEqualTo(forwarded(FOREIGN)));
    }

    @Test
    @Requirement("REQ-BIP-007")
    void anUnregisteredSenderIsRefusedAndNothingIsDistributed() throws Exception {
        Bbmd bbmd = withForeignDevice();
        assertThat(receive(bbmd, broadcast(Bvlc.DISTRIBUTE_BROADCAST_TO_NETWORK), STRANGER)).isFalse();
        assertThat(sent).hasSize(1);
        assertThat(hex(sent.getFirst())).isEqualTo("810000060060");
    }

    @Test
    @Requirement("REQ-BIP-014")
    void registersNobodyUnlessToldTo() throws Exception {
        receive(bbmd(pair()), register(60), FOREIGN);
        assertThat(hex(sent.getFirst())).isEqualTo("810000060030");
    }

    @Test
    @Requirement("REQ-BIP-014")
    void boundsTheTableAndAsksTheFilter() throws Exception {
        Bbmd bbmd = bbmd(pair().acceptForeignDevices(1).foreignDeviceFilter(a -> !a.equals(STRANGER)));
        receive(bbmd, register(60), STRANGER);
        receive(bbmd, register(60), FOREIGN);
        receive(bbmd, register(60), LOCAL);
        receive(bbmd, register(60), FOREIGN); // a renewal of the entry that fills the table
        assertThat(sent).extracting(BbmdTest::hex).containsExactly("810000060030", "810000060000",
                "810000060030", "810000060000");
        assertThat(bbmd.foreignDevices()).extracting(ForeignDeviceEntry::address).containsExactly(FOREIGN);
    }

    @Test
    @Requirement({"REQ-BIP-004", "REQ-BIP-016"})
    void keepsARegistrationForItsTimeToLiveAndThirtySeconds() throws Exception {
        Bbmd bbmd = withForeignDevice();
        clock.addAndGet(Duration.ofSeconds(89).toNanos());
        assertThat(bbmd.foreignDevices()).singleElement().satisfies(e -> {
            assertThat(e.timeToLive()).isEqualTo(Duration.ofSeconds(60));
            assertThat(e.remaining()).isEqualTo(Duration.ofSeconds(1));
        });
        clock.addAndGet(Duration.ofSeconds(1).toNanos());
        assertThat(bbmd.foreignDevices()).isEmpty();
    }

    @Test
    @Requirement("REQ-BIP-016")
    void answersTableReads() throws Exception {
        Bbmd bbmd = withForeignDevice();
        receive(bbmd, BvlcCodec.wrap(Bvlc.READ_BDT, new byte[0]), STRANGER);
        receive(bbmd, BvlcCodec.wrap(Bvlc.READ_FDT, new byte[0]), STRANGER);
        assertThat(sent).extracting(BbmdTest::hex).containsExactly(
                "810300180a000001bac0ffffffff0a000101bac0ffffffff",
                "8107000e0a00021ebac0003c005a");
    }

    @Test
    @Requirement("REQ-BIP-015")
    void refusesToHaveItsTableWritten() throws Exception {
        receive(bbmd(pair()), BvlcCodec.wrap(Bvlc.WRITE_BDT, new byte[0]), PEER);
        assertThat(hex(sent.getFirst())).isEqualTo("810000060010");
    }

    @Test
    @Requirement("REQ-BIP-017")
    void deletesAnEntryOnlyWhenAllowed() throws Exception {
        byte[] delete = BvlcCodec.wrap(Bvlc.DELETE_FDT_ENTRY, BipTables.address(FOREIGN));
        Bbmd closed = withForeignDevice();
        receive(closed, delete, STRANGER);
        assertThat(hex(sent.getFirst())).isEqualTo("810000060050");
        assertThat(closed.foreignDevices()).hasSize(1);

        Bbmd open = bbmd(pair().acceptForeignDevices(4).allowRemoteDeletion());
        receive(open, register(60), FOREIGN);
        sent.clear();
        receive(open, delete, STRANGER);
        receive(open, delete, STRANGER);
        assertThat(sent).extracting(BbmdTest::hex).containsExactly("810000060000", "810000060050");
        assertThat(open.foreignDevices()).isEmpty();
    }

    private static final InetSocketAddress PUBLIC = at("192.0.2.1");

    private Bbmd behindNat() {
        return bbmd(BbmdSettings.builder().natAddress(PUBLIC).acceptForeignDevices(4)
                .entry(BroadcastDistributionEntry.unicast(PUBLIC)).entry(BroadcastDistributionEntry.unicast(PEER)));
    }

    @Test
    @Requirement({"REQ-BIP-019", "REQ-BIP-020"})
    void behindANatItsOwnBroadcastCarriesThePublicAddressAndIsNotSentToIt() {
        behindNat().originated(NPDU);
        assertThat(destinations()).containsExactly(PEER);
        assertThat(sent.getFirst().datagram()).isEqualTo(forwarded(PUBLIC));
    }

    @Test
    @Requirement("REQ-BIP-020")
    void behindANatWhatCarriesThePublicAddressStops() throws Exception {
        Bbmd bbmd = behindNat();
        assertThat(receive(bbmd, forwarded(PUBLIC), PEER)).isFalse();
        assertThat(receive(bbmd, forwarded(at("10.0.1.40")), PUBLIC)).isFalse();
        assertThat(sent).isEmpty();
    }

    @Test
    @Requirement("REQ-BIP-021")
    void behindANatTheOtherDevicesOfTheSubnetStayInside() throws Exception {
        Bbmd bbmd = behindNat();
        receive(bbmd, register(60), FOREIGN);
        sent.clear();
        assertThat(receive(bbmd, broadcast(Bvlc.ORIGINAL_BROADCAST_NPDU), LOCAL)).isTrue();
        assertThat(sent).isEmpty();
        receive(bbmd, forwarded(at("10.0.1.40")), PEER); // what comes from outside still comes in
        assertThat(destinations()).containsExactly(null, FOREIGN);
    }

    @Test
    void answersOnlySoManyTableReads() throws Exception {
        Bbmd bbmd = bbmd(pair());
        for (int i = 0; i < 40; i++) {
            receive(bbmd, BvlcCodec.wrap(Bvlc.READ_BDT, new byte[0]), STRANGER);
        }
        assertThat(sent).hasSizeBetween(1, Bbmd.TABLE_ANSWERS_PER_SECOND + 2);
        assertThat(reports).contains(Kind.RATE_LIMITED);
    }

    @Test
    @Requirement("REQ-BIP-018")
    void distributesOnlySoManyBroadcastsOfOneSender() throws Exception {
        Bbmd bbmd = bbmd(pair().maxBroadcastsPerSecond(8));
        for (int i = 0; i < 20; i++) {
            assertThat(receive(bbmd, broadcast(Bvlc.ORIGINAL_BROADCAST_NPDU), LOCAL)).isTrue();
        }
        assertThat(sent).hasSizeLessThanOrEqualTo(3); // two a second for one sender, and what refills meanwhile
        assertThat(reports).contains(Kind.RATE_LIMITED);
    }
}
