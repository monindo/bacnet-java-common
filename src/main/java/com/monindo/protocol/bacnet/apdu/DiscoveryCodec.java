package com.monindo.protocol.bacnet.apdu;

import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.ObjectType;
import com.monindo.protocol.bacnet.RejectReason;
import com.monindo.protocol.bacnet.codec.ByteWriter;
import com.monindo.protocol.bacnet.codec.DecodeException;
import com.monindo.protocol.bacnet.codec.DecodeLimits;
import com.monindo.protocol.bacnet.codec.ParamReader;
import com.monindo.protocol.bacnet.codec.ValueCodec;
import java.util.OptionalLong;

/** Who-Is, I-Am, Who-Has and I-Have. Decoders are strict: a missing, misplaced or extra parameter fails. */
public final class DiscoveryCodec {

    private DiscoveryCodec() {
    }

    public record IAm(ObjectIdentifier device, long maxApduLength, long segmentation, long vendorId) {
    }

    public record IHave(ObjectIdentifier device, ObjectIdentifier object, BACnetValue.CharacterString name) {
    }

    public record WhoIs(OptionalLong low, OptionalLong high) {
    }

    public static byte[] encodeWhoIs(int low, int high) {
        ByteWriter w = new ByteWriter(16);
        if (low >= 0) {
            ValueCodec.writeContextUnsigned(w, 0, low);
            ValueCodec.writeContextUnsigned(w, 1, high);
        }
        return w.toByteArray();
    }

    /** Both limits or none (one limit only is malformed). */
    public static WhoIs decodeWhoIs(byte[] params, DecodeLimits limits) throws DecodeException {
        ParamReader p = new ParamReader(params, limits);
        if (p.atEnd()) {
            return new WhoIs(OptionalLong.empty(), OptionalLong.empty());
        }
        long low = p.contextUnsigned(0, "device-instance-range-low-limit");
        long high = p.contextUnsigned(1, "device-instance-range-high-limit");
        p.expectEnd();
        if (low > ObjectIdentifier.MAX_INSTANCE || high > ObjectIdentifier.MAX_INSTANCE) {
            throw new DecodeException(RejectReason.PARAMETER_OUT_OF_RANGE, "instance out of range");
        }
        return new WhoIs(OptionalLong.of(low), OptionalLong.of(high));
    }

    public static IAm decodeIAm(byte[] params, DecodeLimits limits) throws DecodeException {
        ParamReader p = new ParamReader(params, limits);
        ObjectIdentifier device = p.applicationObjectId("i-am-device-identifier");
        long maxApdu = p.applicationUnsigned("max-apdu-length-accepted");
        long segmentation = p.applicationEnumerated("segmentation-supported");
        long vendor = p.applicationUnsigned("vendor-id");
        p.expectEnd();
        if (!device.type().equals(com.monindo.protocol.bacnet.ObjectType.DEVICE)) {
            throw new DecodeException(RejectReason.PARAMETER_OUT_OF_RANGE, "I-Am for a non-device object");
        }
        if (maxApdu < 50 || maxApdu > 0xFFFF || vendor > 0xFFFF) {
            throw new DecodeException(RejectReason.PARAMETER_OUT_OF_RANGE, "I-Am parameter out of range");
        }
        return new IAm(device, maxApdu, segmentation, vendor);
    }

    public static byte[] encodeIAm(ObjectIdentifier device, int maxApdu, int segmentation, int vendorId) {
        ByteWriter w = new ByteWriter(32);
        ValueCodec.encode(w, new BACnetValue.ObjectId(device));
        ValueCodec.writeUnsigned(w, 2, false, maxApdu);
        ValueCodec.writeUnsigned(w, 9, false, segmentation);
        ValueCodec.writeUnsigned(w, 2, false, vendorId);
        return w.toByteArray();
    }

    public static byte[] encodeWhoHas(ObjectIdentifier object, BACnetValue.CharacterString name, int capacity) {
        ByteWriter w = new ByteWriter(capacity);
        if (object != null) {
            ValueCodec.writeContextObjectId(w, 2, object);
        } else {
            ValueCodec.writeCharacterString(w, 3, true, name);
        }
        return w.toByteArray();
    }

    public static IHave decodeIHave(byte[] params, DecodeLimits limits) throws DecodeException {
        ParamReader p = new ParamReader(params, limits);
        ObjectIdentifier device = p.applicationObjectId("device-identifier");
        ObjectIdentifier object = p.applicationObjectId("object-identifier");
        BACnetValue.CharacterString name = p.applicationCharacterString("object-name");
        p.expectEnd();
        if (!device.type().equals(com.monindo.protocol.bacnet.ObjectType.DEVICE)) {
            throw new DecodeException(RejectReason.PARAMETER_OUT_OF_RANGE, "I-Have from a non-device object");
        }
        return new IHave(device, object, name);
    }

    /** Who-Has: an instance range (or none) and either an object identifier or an object name. */
    public record WhoHas(OptionalLong low, OptionalLong high, ObjectIdentifier object, BACnetValue.CharacterString name) {
    }

    public static WhoHas decodeWhoHas(byte[] params, DecodeLimits limits) throws DecodeException {
        ParamReader p = new ParamReader(params, limits);
        OptionalLong low = OptionalLong.empty();
        OptionalLong high = OptionalLong.empty();
        if (p.nextIsContext(0)) {
            low = OptionalLong.of(p.contextUnsigned(0, "device-instance-range-low-limit"));
            high = OptionalLong.of(p.contextUnsigned(1, "device-instance-range-high-limit"));
            if (low.getAsLong() > ObjectIdentifier.MAX_INSTANCE || high.getAsLong() > ObjectIdentifier.MAX_INSTANCE) {
                throw new DecodeException(RejectReason.PARAMETER_OUT_OF_RANGE, "instance out of range");
            }
        }
        ObjectIdentifier object = null;
        BACnetValue.CharacterString name = null;
        if (p.nextIsContext(2)) {
            object = p.contextObjectId(2, "object-identifier");
        } else {
            name = p.contextCharacterString(3, "object-name");
        }
        p.expectEnd();
        return new WhoHas(low, high, object, name);
    }

    public static byte[] encodeIHave(ObjectIdentifier device, ObjectIdentifier object,
                                     BACnetValue.CharacterString name) {
        ByteWriter w = new ByteWriter(1400);
        ValueCodec.encode(w, new BACnetValue.ObjectId(device));
        ValueCodec.encode(w, new BACnetValue.ObjectId(object));
        ValueCodec.encode(w, name);
        return w.toByteArray();
    }
}
