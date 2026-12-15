package com.monindo.protocol.bacnet.network;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.monindo.protocol.bacnet.BACnetAddress;
import com.monindo.protocol.bacnet.apdu.Apdu;
import com.monindo.protocol.bacnet.apdu.ApduCodec;
import com.monindo.protocol.bacnet.codec.ByteReader;
import com.monindo.protocol.bacnet.codec.ByteWriter;
import com.monindo.protocol.bacnet.codec.DecodeException;
import com.monindo.protocol.bacnet.codec.DecodeLimits;
import com.monindo.protocol.bacnet.codec.Tag;
import com.monindo.protocol.bacnet.codec.TagCodec;
import com.monindo.protocol.bacnet.codec.ValueCodec;
import com.monindo.protocol.bacnet.kb.Hex;
import com.monindo.protocol.bacnet.kb.Requirement;
import com.monindo.protocol.bacnet.transport.Bvlc;
import com.monindo.protocol.bacnet.transport.BvlcCodec;
import com.monindo.protocol.bacnet.tsm.Frames;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.List;
import org.junit.jupiter.api.Test;

/** BVLC, NPDU, APDU and tag codecs on hand-built frames. */
class FrameCodecsTest {

    private static Npdu npdu(String hex) throws DecodeException {
        return NpduCodec.decode(new ByteReader(Hex.bytes(hex)));
    }

    @Test
    @Requirement("REQ-NPDU-001")
    void npduFields() throws DecodeException {
        Npdu local = npdu("0104");
        assertThat(local.expectingReply()).isTrue();
        assertThat(local.hasDestination()).isFalse();
        assertThat(local.hasSource()).isFalse();
        assertThat(local.isNetworkMessage()).isFalse();

        // DNET 5, DLEN 1, DADR 0x07, SNET 9, SLEN 2, SADR 0x0102, hop count 200
        Npdu routed = npdu("01280005010700090201 02c8".replace(" ", ""));
        assertThat(routed.destinationNet()).isEqualTo(5);
        assertThat(routed.destinationMac()).containsExactly(7);
        assertThat(routed.sourceNet()).isEqualTo(9);
        assertThat(routed.sourceMac()).containsExactly(1, 2);
        assertThat(routed.hopCount()).isEqualTo(200);

        Npdu message = npdu("018001"); // network message type 1
        assertThat(message.isNetworkMessage()).isTrue();
        assertThat(message.messageType()).isEqualTo(1);
        Npdu proprietary = npdu("018080 0102".replace(" ", ""));
        assertThat(proprietary.vendorId()).isEqualTo(0x0102);

        for (String bad : List.of("02", "0150", "0120000001ff", "01200009 09".replace(" ", ""), "010800000100",
                "0108ffff0100", "01080001 00".replace(" ", ""), "01")) {
            assertThatThrownBy(() -> npdu(bad)).as(bad).isInstanceOf(DecodeException.class);
        }
    }

    @Test
    @Requirement({"REQ-BIP-002", "REQ-NPDU-002", "REQ-NET-004"})
    void npduEncodesRemoteDestinations() throws DecodeException {
        BACnetAddress remote = BACnetAddress.remote(new InetSocketAddress(InetAddress.getLoopbackAddress(), 47808), 12,
                new byte[] {5});
        byte[] datagram = Frames.unicast(remote, true, new Apdu.SimpleAck(1, 15));
        Bvlc bvlc = BvlcCodec.decode(datagram, datagram.length);
        Npdu n = NpduCodec.decode(new ByteReader(datagram, bvlc.npduOffset(), bvlc.npduLength()));
        assertThat(n.destinationNet()).isEqualTo(12);
        assertThat(n.destinationMac()).containsExactly(5);
        assertThat(n.hopCount()).isEqualTo(255);
        byte[] global = Frames.broadcast(true, new Apdu.UnconfirmedRequest(8, new byte[0]));
        assertThat(Hex.hex(global)).isEqualTo("810b000c0120ffff00ff1008");
        byte[] local = Frames.broadcast(false, new Apdu.UnconfirmedRequest(8, new byte[0]));
        assertThat(Hex.hex(local)).isEqualTo("810b000801001008");
    }

    @Test
    @Requirement({"REQ-BVLL-001", "REQ-BVLL-002", "REQ-BVLL-003", "REQ-BVLL-004", "REQ-BIP-003"})
    void bvlcFunctions() throws DecodeException {
        byte[] forwarded = Hex.bytes("8104000e7f000001bac001001008");
        Bvlc f = BvlcCodec.decode(forwarded, forwarded.length);
        assertThat(f.function()).isEqualTo(Bvlc.FORWARDED_NPDU);
        assertThat(f.originator()).isEqualTo(new InetSocketAddress("127.0.0.1", 47808));
        assertThat(f.npduOffset()).isEqualTo(10);
        assertThat(f.carriesNpdu()).isTrue();

        byte[] result = BvlcCodec.result(0x0030);
        Bvlc r = BvlcCodec.decode(result, result.length);
        assertThat(r.function()).isEqualTo(Bvlc.RESULT);
        assertThat(r.resultCode()).isEqualTo(0x30);
        assertThat(r.carriesNpdu()).isFalse();
        assertThat(r.nakForNonBbmd()).isNegative();

        // Read-BDT, Register-Foreign-Device, Read-FDT, Delete-FDT-Entry, Distribute-Broadcast, Write-BDT: NAKs.
        assertThat(nak("81020004")).isEqualTo(0x20);
        assertThat(nak("81050006003c")).isEqualTo(0x30);
        assertThat(nak("81060004")).isEqualTo(0x40);
        assertThat(nak("8108000a7f000001bac0")).isEqualTo(0x50);
        assertThat(nak("810900060100")).isEqualTo(0x60);
        assertThat(nak("81010004")).isEqualTo(0x10);
        assertThat(nak("810a00060100")).isNegative();

        for (String bad : List.of("82000006", "810a0005", "81ff0004", "81", "8100000400",
                "8104000e7f0000010000 01001008".replace(" ", ""))) {
            byte[] b = Hex.bytes(bad);
            assertThatThrownBy(() -> BvlcCodec.decode(b, b.length)).as(bad).isInstanceOf(DecodeException.class);
        }
        // A Forwarded-NPDU with no NPDU passes the BVLC layer; the NPDU decoder then refuses it.
        byte[] empty = Hex.bytes("8104000a7f000001bac0");
        Bvlc e = BvlcCodec.decode(empty, empty.length);
        assertThat(e.npduLength()).isZero();
        assertThatThrownBy(() -> NpduCodec.decode(new ByteReader(empty, e.npduOffset(), e.npduLength())))
                .isInstanceOf(DecodeException.class);
        byte[] mismatch = Hex.bytes("810a00ff0100");
        assertThatThrownBy(() -> BvlcCodec.decode(mismatch, mismatch.length))
                .isInstanceOf(BvlcCodec.LengthMismatch.class);
        assertThat(BvlcCodec.wrap(Bvlc.ORIGINAL_UNICAST_NPDU, new byte[] {1, 0})).containsExactly(0x81, 0x0A, 0, 6, 1,
                0);
    }

    private static int nak(String hex) throws DecodeException {
        byte[] b = Hex.bytes(hex);
        return BvlcCodec.decode(b, b.length).nakForNonBbmd();
    }

    @Test
    @Requirement("REQ-APDU-013")
    void apduRoundTripsAndRejections() throws DecodeException {
        List<Apdu> all = List.of(
                new Apdu.ConfirmedRequest(true, true, true, 5, 5, 7, 3, 4, 12, new byte[] {1}),
                new Apdu.ConfirmedRequest(false, false, false, 0, 0, 255, 0, 0, 15, new byte[0]),
                new Apdu.UnconfirmedRequest(8, new byte[] {9}),
                new Apdu.SimpleAck(4, 15),
                new Apdu.ComplexAck(true, false, 4, 2, 16, 12, new byte[] {2, 3}),
                new Apdu.ComplexAck(false, false, 4, 0, 0, 12, new byte[] {2}),
                new Apdu.SegmentAck(true, true, 9, 1, 2),
                new Apdu.Error(1, 12, new byte[] {(byte) 0x91, 2, (byte) 0x91, 32}),
                new Apdu.Reject(1, 9),
                new Apdu.Abort(true, 1, 4));
        for (Apdu a : all) {
            ByteWriter w = new ByteWriter(64);
            ApduCodec.encode(w, a);
            Apdu back = ApduCodec.decode(new ByteReader(w.toByteArray()));
            assertThat(back).usingRecursiveComparison().isEqualTo(a);
        }
        for (String bad : List.of("80", "f0", "2001", "200100ff", "4001020304", "6001", "700102ff", "", "02", "0005")) {
            assertThatThrownBy(() -> ApduCodec.decode(new ByteReader(Hex.bytes(bad)))).as(bad)
                    .isInstanceOf(DecodeException.class);
        }
        assertThat(ApduCodec.maxApduOctets(5)).isEqualTo(1476);
        assertThat(ApduCodec.maxApduCode(480)).isEqualTo(3);
        assertThat(ApduCodec.maxSegments(0)).isEqualTo(0);
        assertThat(ApduCodec.maxSegmentsCode(64)).isEqualTo(6);
        assertThatThrownBy(() -> ApduCodec.maxSegmentsCode(1000)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ApduCodec.maxApduCode(100)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @Requirement({"REQ-ENC-004", "REQ-ENC-005", "REQ-SEC-001"})
    void tagsAndNesting() throws DecodeException {
        // Extended tag number 100, extended lengths 254 (u16) and 255 (u32): accepted on decode, minimal on encode.
        ByteWriter w = new ByteWriter(400);
        TagCodec.write(w, 100, true, 300);
        String header = Hex.hex(w.toByteArray());
        w.bytes(new byte[300]);
        Tag t = TagCodec.read(new ByteReader(w.toByteArray()));
        assertThat(t.number()).isEqualTo(100);
        assertThat(t.length()).isEqualTo(300);
        assertThat(header).isEqualTo("fd64fe012c");
        Tag nonMinimal = TagCodec.read(new ByteReader(Hex.bytes("2d01ff")));
        assertThat(nonMinimal.length()).isEqualTo(1);
        Tag u32 = TagCodec.read(new ByteReader(Hex.bytes("2dff00000001ff")));
        assertThat(u32.length()).isEqualTo(1);
        assertThat(TagCodec.read(new ByteReader(Hex.bytes("3e"))).isOpening(3)).isTrue();
        assertThat(TagCodec.read(new ByteReader(Hex.bytes("3f"))).isClosing(3)).isTrue();
        assertThatThrownBy(() -> TagCodec.read(new ByteReader(Hex.bytes("f8ff00"))))
                .isInstanceOf(DecodeException.class);
        assertThatThrownBy(() -> TagCodec.read(new ByteReader(Hex.bytes("d100"))))
                .isInstanceOf(DecodeException.class);

        // Depth limit: 3 nested levels with a limit of 2 fail; 2 levels pass.
        DecodeLimits two = new DecodeLimits(2, 100);
        assertThat(ValueCodec.decodeAll(new ByteReader(Hex.bytes("0e1e21011f0f")), two)).hasSize(1);
        assertThatThrownBy(() -> ValueCodec.decodeAll(new ByteReader(Hex.bytes("0e1e2e21012f1f0f")), two))
                .isInstanceOf(DecodeException.class);
        // Value count limit.
        assertThatThrownBy(() -> ValueCodec.decodeAll(new ByteReader(Hex.bytes("210121012101")),
                new DecodeLimits(4, 2))).isInstanceOf(DecodeException.class);
        // Context primitives are kept as raw content.
        assertThat(ValueCodec.decodeAll(new ByteReader(Hex.bytes("1a0102")), DecodeLimits.DEFAULT).get(0))
                .isEqualTo(new com.monindo.protocol.bacnet.BACnetValue.Context(1, new byte[] {1, 2}));
    }
}
