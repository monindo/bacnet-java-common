package com.monindo.protocol.bacnet.apdu;

import static com.monindo.protocol.bacnet.apdu.DecodeChecks.onlyDecodeExceptions;
import static com.monindo.protocol.bacnet.apdu.DecodeChecks.reason;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.ObjectType;
import com.monindo.protocol.bacnet.PropertyIdentifier;
import com.monindo.protocol.bacnet.PropertyReference;
import com.monindo.protocol.bacnet.RangeSpec;
import com.monindo.protocol.bacnet.ReadRangeResult;
import com.monindo.protocol.bacnet.RejectReason;
import com.monindo.protocol.bacnet.codec.DecodeException;
import com.monindo.protocol.bacnet.codec.DecodeLimits;
import com.monindo.protocol.bacnet.kb.Hex;
import java.util.List;
import java.util.OptionalLong;
import org.junit.jupiter.api.Test;

/**
 * ReadRange codec: requests and acknowledgements: corpus and hand-built encodings, round trips, decoder strictness.
 */
class RangeCodecTest {

    private static final DecodeLimits LIMITS = new DecodeLimits(32, 10_000);
    private static final ObjectIdentifier TL0 = ObjectIdentifier.of(ObjectType.TREND_LOG, 0);
    private static final BACnetValue.Date DATE = new BACnetValue.Date(2026, 12, 5, 6);
    private static final BACnetValue.Time TIME = new BACnetValue.Time(10, 20, 30, 40);
    private static final PropertyReference LOG_BUFFER = PropertyReference.of(PropertyIdentifier.LOG_BUFFER);

    @Test
    void readRangeMatchesTheCorpus() throws DecodeException {
        // packet-corpus/OM-003 (bacnet-stack): by position, reference 1, count 2, on trend-log 0 log-buffer.
        byte[] request = RangeCodec.encodeReadRange(TL0, PropertyReference.of(PropertyIdentifier.LOG_BUFFER),
                new RangeSpec.ByPosition(1, 2), 1476);
        assertThat(Hex.hex(request)).isEqualTo("0c0500000019833e210131023f");
        byte[] ack = Hex.bytes("0c0500000019833a058049025e0ea46d010104b4000000000f1e2c000000001f2a04000ea46d0101"
                + "04b4000f00000f1e2c3f8000001f2a04005f");
        ReadRangeResult r = RangeCodec.decodeReadRangeAck(ack, LIMITS);
        assertThat(r.object()).isEqualTo(TL0);
        assertThat(r.property()).isEqualTo(PropertyReference.of(PropertyIdentifier.LOG_BUFFER));
        assertThat(r.firstItem()).isTrue();
        assertThat(r.lastItem()).isFalse();
        assertThat(r.moreItems()).isFalse();
        assertThat(r.itemCount()).isEqualTo(2);
        assertThat(r.itemData()).hasSize(6); // two log records of three elements
        assertThat(r.firstSequenceNumber()).isEmpty();
        assertThat(RangeCodec.encodeReadRangeAck(r, 1476)).isEqualTo(ack);
        onlyDecodeExceptions(ack, b -> RangeCodec.decodeReadRangeAck(b, LIMITS));
    }

    @Test
    void readRangeOtherRanges() {
        PropertyReference ref = PropertyReference.of(PropertyIdentifier.LOG_BUFFER);
        assertThat(Hex.hex(RangeCodec.encodeReadRange(TL0, ref, RangeSpec.all(), 64)))
                .isEqualTo("0c050000001983");
        assertThat(Hex.hex(RangeCodec.encodeReadRange(TL0, ref, new RangeSpec.BySequenceNumber(300, -5), 64)))
                .isEqualTo("0c0500000019836e22012c31fb6f");
        assertThat(Hex.hex(RangeCodec.encodeReadRange(TL0, PropertyReference.of(PropertyIdentifier.LOG_BUFFER, 3),
                new RangeSpec.ByTime(DATE, TIME, 10), 64)))
                .isEqualTo("0c05000000198329037ea47e0c0506b40a141e28310a7f");
        assertThatThrownBy(() -> new RangeSpec.ByPosition(1, 0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RangeSpec.ByPosition(1, 40_000)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void readRangeItemCountMustMatchTheData() {
        // item-count 3 with two elements; item-count 0 with data.
        assertThat(reason(b -> RangeCodec.decodeReadRangeAck(b, LIMITS),
                Hex.bytes("0c0500000019833a0580" + "4903" + "5e21012102" + "5f")))
                .isEqualTo(RejectReason.PARAMETER_OUT_OF_RANGE);
        assertThat(reason(b -> RangeCodec.decodeReadRangeAck(b, LIMITS),
                Hex.bytes("0c0500000019833a0580" + "4900" + "5e2101" + "5f")))
                .isEqualTo(RejectReason.PARAMETER_OUT_OF_RANGE);
        assertThat(reason(b -> RangeCodec.decodeReadRangeAck(b, LIMITS),
                Hex.bytes("0c0500000019833a0580" + "4901" + "5e2101" + "5f" + "00")))
                .isEqualTo(RejectReason.TOO_MANY_ARGUMENTS);
    }

    @Test
    void readRangeWithSequenceNumberRoundTrip() throws DecodeException {
        ReadRangeResult r = new ReadRangeResult(TL0, PropertyReference.of(PropertyIdentifier.LOG_BUFFER, 2), false,
                true, true, 1, List.of(new BACnetValue.Real(2.5f)), OptionalLong.of(4_000_000_000L));
        assertThat(RangeCodec.decodeReadRangeAck(RangeCodec.encodeReadRangeAck(r, 256), LIMITS))
                .isEqualTo(r);
    }

    @Test
    void readRangeDecodesTheCorpusAndEveryRange() throws DecodeException {
        // packet-corpus/OM-003 (bacnet-stack): by position, reference 1, count 2, on trend-log 0 log-buffer.
        byte[] corpus = Hex.bytes("0c0500000019833e210131023f");
        assertThat(RangeCodec.decodeReadRange(corpus, LIMITS)).isEqualTo(
                new RangeCodec.ReadRangeRequest(TL0, LOG_BUFFER, new RangeSpec.ByPosition(1, 2)));
        for (RangeSpec range : List.of(RangeSpec.all(), new RangeSpec.ByPosition(4_294_967_295L, -32768),
                new RangeSpec.BySequenceNumber(300, -5), new RangeSpec.ByTime(DATE, TIME, 32767))) {
            PropertyReference ref = PropertyReference.of(PropertyIdentifier.LOG_BUFFER, 3);
            byte[] request = RangeCodec.encodeReadRange(TL0, ref, range, 64);
            assertThat(RangeCodec.decodeReadRange(request, LIMITS))
                    .isEqualTo(new RangeCodec.ReadRangeRequest(TL0, ref, range));
            onlyDecodeExceptions(request, b -> RangeCodec.decodeReadRange(b, LIMITS));
        }
        onlyDecodeExceptions(corpus, b -> RangeCodec.decodeReadRange(b, LIMITS));
    }

    @Test
    void readRangeRefusesBadRanges() {
        // count 0, count 40000 (not INTEGER16), reference index above unsigned32.
        assertThat(reason(b -> RangeCodec.decodeReadRange(b, LIMITS),
                Hex.bytes("0c0500000019833e210131003f"))).isEqualTo(RejectReason.PARAMETER_OUT_OF_RANGE);
        assertThat(reason(b -> RangeCodec.decodeReadRange(b, LIMITS),
                Hex.bytes("0c0500000019833e210133009c403f"))).isEqualTo(RejectReason.PARAMETER_OUT_OF_RANGE);
        assertThat(reason(b -> RangeCodec.decodeReadRange(b, LIMITS),
                Hex.bytes("0c0500000019833e250501000000003101" + "3f")))
                .isEqualTo(RejectReason.PARAMETER_OUT_OF_RANGE);
        // The deprecated [4] by-time choice; trailing data; a missing property.
        assertThat(reason(b -> RangeCodec.decodeReadRange(b, LIMITS), Hex.bytes("0c0500000019834e4f")))
                .isEqualTo(RejectReason.INVALID_TAG);
        assertThat(reason(b -> RangeCodec.decodeReadRange(b, LIMITS),
                Hex.bytes("0c0500000019833e210131023f00"))).isEqualTo(RejectReason.TOO_MANY_ARGUMENTS);
        assertThat(reason(b -> RangeCodec.decodeReadRange(b, LIMITS), Hex.bytes("0c05000000")))
                .isEqualTo(RejectReason.MISSING_REQUIRED_PARAMETER);
    }
}
