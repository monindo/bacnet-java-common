package com.monindo.protocol.bacnet.apdu;

import com.monindo.protocol.bacnet.codec.ByteReader;
import com.monindo.protocol.bacnet.codec.ByteWriter;
import com.monindo.protocol.bacnet.codec.DecodeException;

/** APDU header encoding and decoding (clause 20.1). Reserved PDU types 8..15 are rejected. */
public final class ApduCodec {

    private static final int[] MAX_APDU_OCTETS = {50, 128, 206, 480, 1024, 1476};
    private static final int[] MAX_SEGMENTS = {0, 2, 4, 8, 16, 32, 64, Integer.MAX_VALUE};

    private ApduCodec() {
    }

    /** Octets for a max-APDU-length-accepted code, or -1 for a reserved code. */
    public static int maxApduOctets(int code) {
        return code >= 0 && code < MAX_APDU_OCTETS.length ? MAX_APDU_OCTETS[code] : -1;
    }

    /** The code for a max APDU length (exact match required). */
    public static int maxApduCode(int octets) {
        for (int i = 0; i < MAX_APDU_OCTETS.length; i++) {
            if (MAX_APDU_OCTETS[i] == octets) {
                return i;
            }
        }
        throw new IllegalArgumentException("not a max APDU length: " + octets);
    }

    /** Segments for a max-segments-accepted code: 0 = unspecified, {@link Integer#MAX_VALUE} for "more than 64". */
    public static int maxSegments(int code) {
        return MAX_SEGMENTS[code & 7];
    }

    public static int maxSegmentsCode(int segments) {
        for (int i = 1; i < 7; i++) {
            if (MAX_SEGMENTS[i] == segments) {
                return i;
            }
        }
        throw new IllegalArgumentException("not a max segments value: " + segments);
    }

    public static Apdu decode(ByteReader r) throws DecodeException {
        int b0 = r.u8();
        int type = b0 >>> 4;
        return switch (type) {
            case Apdu.CONFIRMED_REQUEST -> {
                boolean seg = (b0 & 0x08) != 0;
                boolean more = (b0 & 0x04) != 0;
                boolean sa = (b0 & 0x02) != 0;
                int b1 = r.u8();
                int invokeId = r.u8();
                int seq = seg ? r.u8() : 0;
                int window = seg ? r.u8() : 0;
                int service = r.u8();
                yield new Apdu.ConfirmedRequest(seg, more, sa, (b1 >>> 4) & 7, b1 & 0x0F, invokeId, seq, window,
                        service, r.rest());
            }
            case Apdu.UNCONFIRMED_REQUEST -> {
                int service = r.u8();
                yield new Apdu.UnconfirmedRequest(service, r.rest());
            }
            case Apdu.SIMPLE_ACK -> {
                int invokeId = r.u8();
                int service = r.u8();
                expectEnd(r, "SimpleACK");
                yield new Apdu.SimpleAck(invokeId, service);
            }
            case Apdu.COMPLEX_ACK -> {
                boolean seg = (b0 & 0x08) != 0;
                boolean more = (b0 & 0x04) != 0;
                int invokeId = r.u8();
                int seq = seg ? r.u8() : 0;
                int window = seg ? r.u8() : 0;
                int service = r.u8();
                yield new Apdu.ComplexAck(seg, more, invokeId, seq, window, service, r.rest());
            }
            case Apdu.SEGMENT_ACK -> {
                int invokeId = r.u8();
                int seq = r.u8();
                int window = r.u8();
                expectEnd(r, "SegmentACK");
                yield new Apdu.SegmentAck((b0 & 0x02) != 0, (b0 & 0x01) != 0, invokeId, seq, window);
            }
            case Apdu.ERROR -> {
                int invokeId = r.u8();
                int service = r.u8();
                yield new Apdu.Error(invokeId, service, r.rest());
            }
            case Apdu.REJECT -> {
                int invokeId = r.u8();
                int reason = r.u8();
                expectEnd(r, "Reject");
                yield new Apdu.Reject(invokeId, reason);
            }
            case Apdu.ABORT -> {
                int invokeId = r.u8();
                int reason = r.u8();
                expectEnd(r, "Abort");
                yield new Apdu.Abort((b0 & 0x01) != 0, invokeId, reason);
            }
            default -> throw new DecodeException("reserved PDU type " + type);
        };
    }

    private static void expectEnd(ByteReader r, String what) throws DecodeException {
        if (r.hasRemaining()) {
            throw new DecodeException("trailing data after " + what);
        }
    }

    public static void encode(ByteWriter w, Apdu apdu) {
        switch (apdu) {
            case Apdu.ConfirmedRequest c -> {
                w.u8((Apdu.CONFIRMED_REQUEST << 4) | (c.segmented() ? 0x08 : 0) | (c.moreFollows() ? 0x04 : 0)
                        | (c.segmentedResponseAccepted() ? 0x02 : 0));
                w.u8(((c.maxSegmentsCode() & 7) << 4) | (c.maxApduCode() & 0x0F));
                w.u8(c.invokeId());
                if (c.segmented()) {
                    w.u8(c.sequenceNumber()).u8(c.proposedWindowSize());
                }
                w.u8(c.serviceChoice()).bytes(c.parameters());
            }
            case Apdu.UnconfirmedRequest u -> w.u8(Apdu.UNCONFIRMED_REQUEST << 4).u8(u.serviceChoice())
                    .bytes(u.parameters());
            case Apdu.SimpleAck s -> w.u8(Apdu.SIMPLE_ACK << 4).u8(s.invokeId()).u8(s.serviceChoice());
            case Apdu.ComplexAck c -> {
                w.u8((Apdu.COMPLEX_ACK << 4) | (c.segmented() ? 0x08 : 0) | (c.moreFollows() ? 0x04 : 0));
                w.u8(c.invokeId());
                if (c.segmented()) {
                    w.u8(c.sequenceNumber()).u8(c.proposedWindowSize());
                }
                w.u8(c.serviceChoice()).bytes(c.parameters());
            }
            case Apdu.SegmentAck s -> w.u8((Apdu.SEGMENT_ACK << 4) | (s.negative() ? 0x02 : 0)
                    | (s.fromServer() ? 0x01 : 0)).u8(s.invokeId()).u8(s.sequenceNumber()).u8(s.actualWindowSize());
            case Apdu.Error e -> w.u8(Apdu.ERROR << 4).u8(e.invokeId()).u8(e.serviceChoice()).bytes(e.parameters());
            case Apdu.Reject r -> w.u8(Apdu.REJECT << 4).u8(r.invokeId()).u8(r.reason());
            case Apdu.Abort a -> w.u8((Apdu.ABORT << 4) | (a.fromServer() ? 0x01 : 0)).u8(a.invokeId())
                    .u8(a.reason());
        }
    }
}
