package com.monindo.protocol.bacnet.apdu;

import com.monindo.protocol.bacnet.BACnetError;
import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.ObjectType;
import com.monindo.protocol.bacnet.PropertyReference;
import com.monindo.protocol.bacnet.PropertyValue;
import com.monindo.protocol.bacnet.RejectReason;
import com.monindo.protocol.bacnet.codec.ByteWriter;
import com.monindo.protocol.bacnet.codec.DecodeException;
import com.monindo.protocol.bacnet.codec.DecodeLimits;
import com.monindo.protocol.bacnet.codec.ParamReader;
import com.monindo.protocol.bacnet.codec.Tag;
import com.monindo.protocol.bacnet.codec.TagCodec;
import com.monindo.protocol.bacnet.codec.ValueCodec;
import java.util.ArrayList;
import java.util.List;

/** CreateObject and DeleteObject. Decoders are strict: a missing, misplaced or extra parameter fails. */
public final class ObjectManagementCodec {

    private ObjectManagementCodec() {
    }

    /**
     * One initial value of a CreateObject request. {@code priority} is the raw value received, or -1 when absent: the
     * responder range-checks it, because a value it cannot apply is a CreateObject-Error, not a Reject.
     */
    public record InitialValue(PropertyReference reference, BACnetValue value, long priority) {
    }

    /**
     * A CreateObject request: exactly one of {@code type} (the responder picks the instance) and {@code object} is
     * non-null. {@code initialValues} is in request order (element 1 first).
     */
    public record CreateObjectRequest(ObjectType type, ObjectIdentifier object, List<InitialValue> initialValues) {
        public CreateObjectRequest {
            if ((type == null) == (object == null)) {
                throw new IllegalArgumentException("exactly one of type and object identifier");
            }
            initialValues = List.copyOf(initialValues);
        }
    }

    /** CreateObject by object type: the device picks the instance. */
    public static byte[] encodeCreateObject(ObjectType type, List<PropertyValue> initialValues, int capacity) {
        ByteWriter w = new ByteWriter(capacity);
        TagCodec.writeOpening(w, 0);
        ValueCodec.writeContextUnsigned(w, 0, type.value());
        TagCodec.writeClosing(w, 0);
        writeInitialValues(w, initialValues);
        return w.toByteArray();
    }

    /** CreateObject of a given object identifier. */
    public static byte[] encodeCreateObject(ObjectIdentifier object, List<PropertyValue> initialValues,
                                            int capacity) {
        ByteWriter w = new ByteWriter(capacity);
        TagCodec.writeOpening(w, 0);
        ValueCodec.writeContextObjectId(w, 1, object);
        TagCodec.writeClosing(w, 0);
        writeInitialValues(w, initialValues);
        return w.toByteArray();
    }

    /** The optional {@code [1] list-of-initial-values}: absent when empty. */
    private static void writeInitialValues(ByteWriter w, List<PropertyValue> values) {
        if (values.isEmpty()) {
            return;
        }
        TagCodec.writeOpening(w, 1);
        for (PropertyValue pv : values) {
            ApduParams.writeReference(w, 0, 1, pv.reference());
            TagCodec.writeOpening(w, 2);
            ValueCodec.encode(w, pv.value());
            TagCodec.writeClosing(w, 2);
            if (pv.priority() != null) {
                ValueCodec.writeContextUnsigned(w, 3, pv.priority().level());
            }
        }
        TagCodec.writeClosing(w, 1);
    }

    /**
     * Decodes a CreateObject request: an object type ({@code [0]}, at most {@link ObjectType#MAX_VALUE}) or an
     * object identifier ({@code [1]}), then the optional list of initial values (capped by
     * {@link DecodeLimits#maxValues()}; the priorities stay raw, see {@link InitialValue}).
     */
    public static CreateObjectRequest decodeCreateObject(byte[] params, DecodeLimits limits) throws DecodeException {
        ParamReader p = new ParamReader(params, limits);
        p.opening(0, "object-specifier");
        ObjectType type = null;
        ObjectIdentifier object = null;
        if (p.nextIsContext(0)) {
            type = ObjectType.of(ApduParams.bounded(p.contextEnumerated(0, "object-type"), ObjectType.MAX_VALUE));
        } else if (p.nextIsContext(1)) {
            object = p.contextObjectId(1, "object-identifier");
        } else {
            throw new DecodeException(RejectReason.INVALID_TAG, "expected object-type or object-identifier");
        }
        p.closing(0, "object-specifier");
        List<InitialValue> values = new ArrayList<>();
        if (p.nextIsOpening(1)) {
            p.opening(1, "list-of-initial-values");
            while (!p.nextIsClosing(1)) {
                PropertyReference ref = ApduParams.readReference(p, 0, 1);
                BACnetValue value = ApduParams.toValue(p.constructed(2, "value"));
                long priority = p.nextIsContext(3) ? p.contextUnsigned(3, "priority") : -1;
                values.add(new InitialValue(ref, value, priority));
                ApduParams.checkCount(values.size(), limits, "initial values");
            }
            p.closing(1, "list-of-initial-values");
        }
        p.expectEnd();
        return new CreateObjectRequest(type, object, values);
    }

    public static ObjectIdentifier decodeCreateObjectAck(byte[] params, DecodeLimits limits) throws DecodeException {
        ParamReader p = new ParamReader(params, limits);
        ObjectIdentifier object = p.applicationObjectId("object-identifier");
        p.expectEnd();
        return object;
    }

    public static byte[] encodeCreateObjectAck(ObjectIdentifier object) {
        ByteWriter w = new ByteWriter(8);
        ApduParams.writeApplicationObjectId(w, object);
        return w.toByteArray();
    }

    /** CreateObject-Error: {@code [0]} error type and {@code [1]} first failed element number. */
    public static byte[] encodeCreateObjectError(BACnetError error, long firstFailedElement) {
        ByteWriter w = new ByteWriter(32);
        TagCodec.writeOpening(w, 0);
        ValueCodec.writeUnsigned(w, Tag.ENUMERATED, false, error.errorClass().value());
        ValueCodec.writeUnsigned(w, Tag.ENUMERATED, false, error.errorCode().value());
        TagCodec.writeClosing(w, 0);
        ValueCodec.writeContextUnsigned(w, 1, firstFailedElement);
        return w.toByteArray();
    }

    public static byte[] encodeDeleteObject(ObjectIdentifier object) {
        ByteWriter w = new ByteWriter(8);
        ApduParams.writeApplicationObjectId(w, object);
        return w.toByteArray();
    }

    /** Decodes a DeleteObject request: one application-tagged object identifier. */
    public static ObjectIdentifier decodeDeleteObject(byte[] params, DecodeLimits limits) throws DecodeException {
        ParamReader p = new ParamReader(params, limits);
        ObjectIdentifier object = p.applicationObjectId("object-identifier");
        p.expectEnd();
        return object;
    }
}
