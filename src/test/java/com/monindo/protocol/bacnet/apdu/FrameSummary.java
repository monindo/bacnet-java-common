package com.monindo.protocol.bacnet.apdu;

import com.monindo.protocol.bacnet.codec.ByteReader;
import com.monindo.protocol.bacnet.codec.DecodeException;
import com.monindo.protocol.bacnet.codec.DecodeLimits;
import com.monindo.protocol.bacnet.network.Npdu;
import com.monindo.protocol.bacnet.network.NpduCodec;
import com.monindo.protocol.bacnet.transport.Bvlc;
import com.monindo.protocol.bacnet.transport.BvlcCodec;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Decodes a whole BACnet/IP datagram through the library's own codecs and summarises it in the KB's vocabulary
 * ({@code bvlc}, {@code pdu_type}, {@code service}, {@code npdu_message}). Service parameters the library can
 * decode are decoded too, so a summary also proves they parse.
 */
public final class FrameSummary {

    private static final String[] BVLC = {"bvlc-result", "write-bdt", "read-bdt", "read-bdt-ack",
        "forwarded-npdu", "register-foreign-device", "read-fdt", "read-fdt-ack", "delete-fdt-entry",
        "distribute-broadcast-to-network", "original-unicast-npdu", "original-broadcast-npdu", "secure-bvll"};
    private static final String[] PDU = {"confirmed-request", "unconfirmed-request", "simple-ack", "complex-ack",
        "segment-ack", "error", "reject", "abort"};

    private FrameSummary() {
    }

    public static Map<String, Object> summarize(byte[] datagram) throws DecodeException {
        Map<String, Object> s = new HashMap<>();
        s.put("bvlc", null);
        s.put("pdu_type", null);
        s.put("service", null);
        s.put("npdu_message", null);
        Bvlc bvlc = BvlcCodec.decode(datagram, datagram.length);
        s.put("bvlc", BVLC[bvlc.function()]);
        if (!bvlc.carriesNpdu()) {
            return s;
        }
        ByteReader r = new ByteReader(datagram, bvlc.npduOffset(), bvlc.npduLength());
        Npdu npdu = NpduCodec.decode(r);
        if (npdu.isNetworkMessage()) {
            int t = npdu.messageType();
            s.put("npdu_message", t >= 0x80 ? String.format(Locale.ROOT, "proprietary-0x%02x", t)
                    : t > 0x13 ? String.format(Locale.ROOT, "reserved-0x%02x", t) : "network-message-" + t);
            return s;
        }
        Apdu apdu = ApduCodec.decode(r);
        DecodeLimits limits = DecodeLimits.DEFAULT;
        switch (apdu) {
            case Apdu.ConfirmedRequest c -> {
                s.put("pdu_type", PDU[0]);
                s.put("service", ServiceChoice.confirmedName(c.serviceChoice()));
            }
            case Apdu.UnconfirmedRequest u -> {
                s.put("pdu_type", PDU[1]);
                s.put("service", ServiceChoice.unconfirmedName(u.serviceChoice()));
                byte[] p = u.parameters();
                switch (u.serviceChoice()) {
                    case ServiceChoice.I_AM -> DiscoveryCodec.decodeIAm(p, limits);
                    case ServiceChoice.I_HAVE -> DiscoveryCodec.decodeIHave(p, limits);
                    case ServiceChoice.WHO_IS -> DiscoveryCodec.decodeWhoIs(p, limits);
                    case ServiceChoice.UNCONFIRMED_COV_NOTIFICATION -> CovCodec.decodeCovNotification(p, limits);
                    default -> {
                        // no decoder in a client for the other unconfirmed services
                    }
                }
            }
            case Apdu.SimpleAck a -> {
                s.put("pdu_type", PDU[2]);
                s.put("service", ServiceChoice.confirmedName(a.serviceChoice()));
            }
            case Apdu.ComplexAck a -> {
                s.put("pdu_type", PDU[3]);
                s.put("service", ServiceChoice.confirmedName(a.serviceChoice()));
                if (!a.segmented()) {
                    switch (a.serviceChoice()) {
                        case ServiceChoice.READ_PROPERTY -> PropertyCodec.decodeReadPropertyAck(a.parameters(), limits);
                        case ServiceChoice.READ_PROPERTY_MULTIPLE ->
                                PropertyCodec.decodeReadPropertyMultipleAck(a.parameters(), limits);
                        default -> {
                            // services outside Tier 1
                        }
                    }
                }
            }
            case Apdu.SegmentAck a -> s.put("pdu_type", PDU[4]);
            case Apdu.Error e -> {
                s.put("pdu_type", PDU[5]);
                s.put("service", ServiceChoice.confirmedName(e.serviceChoice()));
                ErrorCodec.decodeError(e.serviceChoice(), e.parameters(), limits);
            }
            case Apdu.Reject j -> s.put("pdu_type", PDU[6]);
            case Apdu.Abort a -> s.put("pdu_type", PDU[7]);
        }
        return s;
    }
}
