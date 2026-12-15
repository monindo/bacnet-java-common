package com.monindo.protocol.bacnet.apdu;

import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.PropertyIdentifier;
import com.monindo.protocol.bacnet.PropertyReference;
import com.monindo.protocol.bacnet.RejectReason;
import com.monindo.protocol.bacnet.codec.ByteWriter;
import com.monindo.protocol.bacnet.codec.DecodeException;
import com.monindo.protocol.bacnet.codec.DecodeLimits;
import com.monindo.protocol.bacnet.codec.ParamReader;
import com.monindo.protocol.bacnet.codec.ValueCodec;
import java.util.List;
import java.util.OptionalLong;

/** Parameter productions shared by the service codecs. Decoders are strict: a missing, misplaced or extra parameter fails. */
public final class ApduParams {

    private ApduParams() {
    }

    /** One value when the list holds exactly one, otherwise a {@link BACnetValue.ValueList}. */
    public static BACnetValue toValue(List<BACnetValue> values) {
        return values.size() == 1 ? values.get(0) : new BACnetValue.ValueList(values);
    }

    static void writeReference(ByteWriter w, int propTag, int indexTag, PropertyReference ref) {
        ValueCodec.writeContextUnsigned(w, propTag, ref.property().value());
        if (ref.arrayIndex().isPresent()) {
            ValueCodec.writeContextUnsigned(w, indexTag, ref.arrayIndex().getAsLong());
        }
    }

    static PropertyIdentifier property(long value) throws DecodeException {
        if (value > PropertyIdentifier.MAX_VALUE) {
            throw new DecodeException(RejectReason.PARAMETER_OUT_OF_RANGE, "property identifier out of range");
        }
        return PropertyIdentifier.of(value);
    }

    static PropertyReference reference(PropertyIdentifier p, OptionalLong index) throws DecodeException {
        if (index.isEmpty()) {
            return PropertyReference.of(p);
        }
        if (index.getAsLong() > PropertyReference.MAX_ARRAY_INDEX) {
            throw new DecodeException(RejectReason.PARAMETER_OUT_OF_RANGE, "array index out of range");
        }
        return PropertyReference.of(p, index.getAsLong());
    }

    static long bounded(long value, long max) throws DecodeException {
        if (value < 0 || value > max) {
            throw new DecodeException(RejectReason.PARAMETER_OUT_OF_RANGE, "enumeration out of range");
        }
        return value;
    }

    static PropertyReference readReference(ParamReader p, int propTag, int indexTag) throws DecodeException {
        PropertyIdentifier property = property(p.contextEnumerated(propTag, "property-identifier"));
        return reference(property, p.optionalContextUnsigned(indexTag, "property-array-index"));
    }

    static long unsigned32(long value, String what) throws DecodeException {
        if (value < 0 || value > UNSIGNED32_MAX) {
            throw new DecodeException(RejectReason.PARAMETER_OUT_OF_RANGE, what + " out of range");
        }
        return value;
    }

    static final long UNSIGNED32_MAX = 0xFFFF_FFFFL;

    static void writeApplicationObjectId(ByteWriter w, ObjectIdentifier object) {
        ValueCodec.encode(w, new BACnetValue.ObjectId(object));
    }

    static void checkCount(int size, DecodeLimits limits, String what) throws DecodeException {
        if (size > limits.maxValues()) {
            throw new DecodeException(RejectReason.BUFFER_OVERFLOW, "too many " + what);
        }
    }

    static boolean bit(BACnetValue.BitString bits, int index) {
        return index < bits.length() && bits.get(index);
    }
}
