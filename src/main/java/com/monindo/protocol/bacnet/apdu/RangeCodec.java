package com.monindo.protocol.bacnet.apdu;

import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.PropertyIdentifier;
import com.monindo.protocol.bacnet.PropertyReference;
import com.monindo.protocol.bacnet.RangeSpec;
import com.monindo.protocol.bacnet.ReadRangeResult;
import com.monindo.protocol.bacnet.RejectReason;
import com.monindo.protocol.bacnet.codec.ByteWriter;
import com.monindo.protocol.bacnet.codec.DecodeException;
import com.monindo.protocol.bacnet.codec.DecodeLimits;
import com.monindo.protocol.bacnet.codec.ParamReader;
import com.monindo.protocol.bacnet.codec.Tag;
import com.monindo.protocol.bacnet.codec.TagCodec;
import com.monindo.protocol.bacnet.codec.ValueCodec;
import java.util.List;
import java.util.OptionalLong;

/** ReadRange. Decoders are strict: a missing, misplaced or extra parameter fails. */
public final class RangeCodec {

    private RangeCodec() {
    }

    /** A ReadRange request; {@code range} is {@link RangeSpec.All} when the request names no range. */
    public record ReadRangeRequest(ObjectIdentifier object, PropertyReference property, RangeSpec range) {
    }

    /** A ReadRange count: a signed INTEGER16 other than zero. */
    private static int rangeCount(long value) throws DecodeException {
        if (value == 0 || value < Short.MIN_VALUE || value > Short.MAX_VALUE) {
            throw new DecodeException(RejectReason.PARAMETER_OUT_OF_RANGE, "count out of range");
        }
        return (int) value;
    }

    public static byte[] encodeReadRange(ObjectIdentifier object, PropertyReference ref, RangeSpec range,
                                         int capacity) {
        ByteWriter w = new ByteWriter(capacity);
        ValueCodec.writeContextObjectId(w, 0, object);
        ApduParams.writeReference(w, 1, 2, ref);
        switch (range) {
            case RangeSpec.All ignored -> {
                // no range: the whole list
            }
            case RangeSpec.ByPosition r -> {
                TagCodec.writeOpening(w, 3);
                ValueCodec.writeUnsigned(w, Tag.UNSIGNED, false, r.referenceIndex());
                ValueCodec.writeSigned(w, Tag.SIGNED, false, r.count());
                TagCodec.writeClosing(w, 3);
            }
            case RangeSpec.BySequenceNumber r -> {
                TagCodec.writeOpening(w, 6);
                ValueCodec.writeUnsigned(w, Tag.UNSIGNED, false, r.referenceSequenceNumber());
                ValueCodec.writeSigned(w, Tag.SIGNED, false, r.count());
                TagCodec.writeClosing(w, 6);
            }
            case RangeSpec.ByTime r -> {
                TagCodec.writeOpening(w, 7);
                ValueCodec.encode(w, r.date());
                ValueCodec.encode(w, r.time());
                ValueCodec.writeSigned(w, Tag.SIGNED, false, r.count());
                TagCodec.writeClosing(w, 7);
            }
        }
        return w.toByteArray();
    }

    /**
     * Decodes a ReadRange request. Ranges: {@code [3] by-position}, {@code [6] by-sequence-number}, {@code [7]
     * by-time}, or none; the counts are signed INTEGER16 other than zero, the references unsigned32. The deprecated
     * {@code [4]} and {@code [5]} choices are refused as an invalid tag.
     */
    public static ReadRangeRequest decodeReadRange(byte[] params, DecodeLimits limits) throws DecodeException {
        ParamReader p = new ParamReader(params, limits);
        ObjectIdentifier object = p.contextObjectId(0, "object-identifier");
        PropertyReference ref = ApduParams.readReference(p, 1, 2);
        RangeSpec range;
        if (p.atEnd()) {
            range = RangeSpec.all();
        } else if (p.nextIsOpening(3)) {
            p.opening(3, "by-position");
            long index = ApduParams.unsigned32(p.applicationUnsigned("reference-index"), "reference-index");
            int count = rangeCount(p.applicationSigned("count"));
            p.closing(3, "by-position");
            range = new RangeSpec.ByPosition(index, count);
        } else if (p.nextIsOpening(6)) {
            p.opening(6, "by-sequence-number");
            long sequence = ApduParams.unsigned32(p.applicationUnsigned("reference-sequence-number"),
                    "reference-sequence-number");
            int count = rangeCount(p.applicationSigned("count"));
            p.closing(6, "by-sequence-number");
            range = new RangeSpec.BySequenceNumber(sequence, count);
        } else if (p.nextIsOpening(7)) {
            p.opening(7, "by-time");
            BACnetValue.Date date = p.applicationDate("reference-date");
            BACnetValue.Time time = p.applicationTime("reference-time");
            int count = rangeCount(p.applicationSigned("count"));
            p.closing(7, "by-time");
            range = new RangeSpec.ByTime(date, time, count);
        } else {
            throw new DecodeException(RejectReason.INVALID_TAG, "expected a range");
        }
        p.expectEnd();
        return new ReadRangeRequest(object, ref, range);
    }

    /**
     * Decodes a ReadRange-ACK. The declared item count must be 0 with no item data, or at most the number of
     * top-level elements returned (an item is at least one element).
     */
    public static ReadRangeResult decodeReadRangeAck(byte[] params, DecodeLimits limits) throws DecodeException {
        ParamReader p = new ParamReader(params, limits);
        ObjectIdentifier object = p.contextObjectId(0, "object-identifier");
        PropertyIdentifier property = ApduParams.property(p.contextEnumerated(1, "property-identifier"));
        PropertyReference ref = ApduParams.reference(property, p.optionalContextUnsigned(2, "property-array-index"));
        BACnetValue.BitString flags = (BACnetValue.BitString) p.contextValue(3, Tag.BIT_STRING, "result-flags");
        long itemCount = ApduParams.unsigned32(p.contextUnsigned(4, "item-count"), "item-count");
        List<BACnetValue> items = p.constructed(5, "item-data");
        OptionalLong first = p.optionalContextUnsigned(6, "first-sequence-number");
        p.expectEnd();
        if (first.isPresent()) {
            ApduParams.unsigned32(first.getAsLong(), "first-sequence-number");
        }
        if (itemCount > items.size() || (itemCount == 0 && !items.isEmpty())) {
            throw new DecodeException(RejectReason.PARAMETER_OUT_OF_RANGE, "item-count does not match item-data");
        }
        return new ReadRangeResult(object, ref, ApduParams.bit(flags, 0), ApduParams.bit(flags, 1), ApduParams.bit(flags, 2), itemCount, items,
                first);
    }

    /** A ReadRange-ACK; {@code itemData} is written as given, inside {@code [5]}. */
    public static byte[] encodeReadRangeAck(ReadRangeResult r, int capacity) {
        ByteWriter w = new ByteWriter(capacity);
        ValueCodec.writeContextObjectId(w, 0, r.object());
        ApduParams.writeReference(w, 1, 2, r.property());
        ValueCodec.writeBitString(w, 3, true, new BACnetValue.BitString(r.firstItem(), r.lastItem(), r.moreItems()));
        ValueCodec.writeContextUnsigned(w, 4, r.itemCount());
        TagCodec.writeOpening(w, 5);
        for (BACnetValue v : r.itemData()) {
            ValueCodec.encode(w, v);
        }
        TagCodec.writeClosing(w, 5);
        if (r.firstSequenceNumber().isPresent()) {
            ValueCodec.writeContextUnsigned(w, 6, r.firstSequenceNumber().getAsLong());
        }
        return w.toByteArray();
    }
}
