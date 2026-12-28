package com.monindo.protocol.bacnet.apdu;

import com.monindo.protocol.bacnet.BACnetError;
import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.ErrorClass;
import com.monindo.protocol.bacnet.ErrorCode;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.Priority;
import com.monindo.protocol.bacnet.PropertyIdentifier;
import com.monindo.protocol.bacnet.PropertyReference;
import com.monindo.protocol.bacnet.PropertyResult;
import com.monindo.protocol.bacnet.PropertyValue;
import com.monindo.protocol.bacnet.ReadAccessSpecification;
import com.monindo.protocol.bacnet.RejectReason;
import com.monindo.protocol.bacnet.WriteAccessSpecification;
import com.monindo.protocol.bacnet.codec.ByteWriter;
import com.monindo.protocol.bacnet.codec.DecodeException;
import com.monindo.protocol.bacnet.codec.DecodeLimits;
import com.monindo.protocol.bacnet.codec.ParamReader;
import com.monindo.protocol.bacnet.codec.TagCodec;
import com.monindo.protocol.bacnet.codec.ValueCodec;
import java.util.ArrayList;
import java.util.List;
import java.util.OptionalLong;

/** ReadProperty, ReadPropertyMultiple, WriteProperty and WritePropertyMultiple. Decoders are strict: a missing, misplaced or extra parameter fails. */
public final class PropertyCodec {

    private PropertyCodec() {
    }

    public record ReadPropertyAck(ObjectIdentifier object, PropertyIdentifier property, OptionalLong arrayIndex,
                                  List<BACnetValue> values) {
        public ReadPropertyAck {
            values = List.copyOf(values);
        }
    }

    public static byte[] encodeReadProperty(ObjectIdentifier object, PropertyReference ref, int capacity) {
        ByteWriter w = new ByteWriter(capacity);
        ValueCodec.writeContextObjectId(w, 0, object);
        ApduParams.writeReference(w, 1, 2, ref);
        return w.toByteArray();
    }

    public static ReadPropertyAck decodeReadPropertyAck(byte[] params, DecodeLimits limits) throws DecodeException {
        ParamReader p = new ParamReader(params, limits);
        ObjectIdentifier object = p.contextObjectId(0, "object-identifier");
        PropertyIdentifier property = ApduParams.property(p.contextEnumerated(1, "property-identifier"));
        OptionalLong index = p.optionalContextUnsigned(2, "property-array-index");
        List<BACnetValue> values = p.constructed(3, "property-value");
        p.expectEnd();
        return new ReadPropertyAck(object, property, index, values);
    }

    public static byte[] encodeReadPropertyMultiple(List<ReadAccessSpecification> specs, int capacity) {
        ByteWriter w = new ByteWriter(capacity);
        for (ReadAccessSpecification spec : specs) {
            ValueCodec.writeContextObjectId(w, 0, spec.object());
            TagCodec.writeOpening(w, 1);
            for (PropertyReference ref : spec.properties()) {
                ApduParams.writeReference(w, 0, 1, ref);
            }
            TagCodec.writeClosing(w, 1);
        }
        return w.toByteArray();
    }

    /**
     * Flattens the ACK into results in the order the device sent them. The list of results of an object is optional:
     * an object without it gives no result.
     */
    public static List<PropertyResult> decodeReadPropertyMultipleAck(byte[] params, DecodeLimits limits)
            throws DecodeException {
        ParamReader p = new ParamReader(params, limits);
        List<PropertyResult> results = new ArrayList<>();
        if (p.atEnd()) {
            throw new DecodeException(RejectReason.MISSING_REQUIRED_PARAMETER, "empty ReadPropertyMultiple-ACK");
        }
        while (!p.atEnd()) {
            ObjectIdentifier object = p.contextObjectId(0, "object-identifier");
            if (!p.nextIsOpening(1)) {
                continue;
            }
            p.opening(1, "list-of-results");
            while (!p.nextIsClosing(1)) {
                PropertyIdentifier property = ApduParams.property(p.contextEnumerated(2, "property-identifier"));
                PropertyReference ref = ApduParams.reference(property, p.optionalContextUnsigned(3, "property-array-index"));
                if (p.nextIsOpening(4)) {
                    results.add(PropertyResult.success(object, ref, ApduParams.toValue(p.constructed(4, "property-value"))));
                } else {
                    p.opening(5, "property-access-error");
                    BACnetError error = new BACnetError(
                            ErrorClass.of(ApduParams.bounded(p.applicationEnumerated("error-class"), ErrorClass.MAX_VALUE)),
                            ErrorCode.of(ApduParams.bounded(p.applicationEnumerated("error-code"), ErrorCode.MAX_VALUE)));
                    p.closing(5, "property-access-error");
                    results.add(PropertyResult.failure(object, ref, error));
                }
                if (results.size() > limits.maxValues()) {
                    throw new DecodeException(RejectReason.BUFFER_OVERFLOW, "too many results");
                }
            }
            p.closing(1, "list-of-results");
        }
        return results;
    }

    public static byte[] encodeWriteProperty(ObjectIdentifier object, PropertyReference ref, BACnetValue value,
                                             Priority priority, int capacity) {
        ByteWriter w = new ByteWriter(capacity);
        ValueCodec.writeContextObjectId(w, 0, object);
        ApduParams.writeReference(w, 1, 2, ref);
        TagCodec.writeOpening(w, 3);
        ValueCodec.encode(w, value);
        TagCodec.writeClosing(w, 3);
        if (priority != null) {
            ValueCodec.writeContextUnsigned(w, 4, priority.level());
        }
        return w.toByteArray();
    }

    /** Values without a priority get {@code defaultPriority} (may be null: no priority sent). */
    public static byte[] encodeWritePropertyMultiple(List<WriteAccessSpecification> specs, Priority defaultPriority,
                                                     int capacity) {
        ByteWriter w = new ByteWriter(capacity);
        for (WriteAccessSpecification spec : specs) {
            ValueCodec.writeContextObjectId(w, 0, spec.object());
            TagCodec.writeOpening(w, 1);
            for (PropertyValue pv : spec.values()) {
                ApduParams.writeReference(w, 0, 1, pv.reference());
                TagCodec.writeOpening(w, 2);
                ValueCodec.encode(w, pv.value());
                TagCodec.writeClosing(w, 2);
                Priority prio = pv.priority() != null ? pv.priority() : defaultPriority;
                if (prio != null) {
                    ValueCodec.writeContextUnsigned(w, 3, prio.level());
                }
            }
            TagCodec.writeClosing(w, 1);
        }
        return w.toByteArray();
    }

    public record ReadRequest(ObjectIdentifier object, PropertyReference reference) {
    }

    public record ObjectReads(ObjectIdentifier object, List<PropertyReference> references) {
        public ObjectReads {
            references = List.copyOf(references);
        }
    }

    /**
     * The results for one ReadAccessSpecification of a ReadPropertyMultiple request: one ReadAccessResult in the ACK,
     * even when another specification names the same object. {@code results} may be empty (OPTIONAL on
     * an object without optional properties).
     */
    public record ObjectResults(ObjectIdentifier object, List<PropertyResult> results) {
        public ObjectResults {
            results = List.copyOf(results);
        }
    }

    /**
     * One write. {@code priority} is the raw value received (range checked by the server: an out-of-range priority is an
     * Error, not a Reject), or -1 when absent.
     */
    public record WriteRequest(ObjectIdentifier object, PropertyReference reference, BACnetValue value,
                               long priority) {
    }

    public static ReadRequest decodeReadProperty(byte[] params, DecodeLimits limits) throws DecodeException {
        ParamReader p = new ParamReader(params, limits);
        ObjectIdentifier object = p.contextObjectId(0, "object-identifier");
        PropertyReference ref = ApduParams.readReference(p, 1, 2);
        p.expectEnd();
        return new ReadRequest(object, ref);
    }

    /** ReadProperty-ACK: echoes object, property and array index. */
    public static byte[] encodeReadPropertyAck(ObjectIdentifier object, PropertyReference ref, BACnetValue value,
                                               int capacity) {
        ByteWriter w = new ByteWriter(capacity);
        ValueCodec.writeContextObjectId(w, 0, object);
        ApduParams.writeReference(w, 1, 2, ref);
        TagCodec.writeOpening(w, 3);
        ValueCodec.encode(w, value);
        TagCodec.writeClosing(w, 3);
        return w.toByteArray();
    }

    public static List<ObjectReads> decodeReadPropertyMultiple(byte[] params, DecodeLimits limits)
            throws DecodeException {
        ParamReader p = new ParamReader(params, limits);
        List<ObjectReads> out = new ArrayList<>();
        int count = 0;
        if (p.atEnd()) {
            throw new DecodeException(RejectReason.MISSING_REQUIRED_PARAMETER, "empty ReadPropertyMultiple");
        }
        while (!p.atEnd()) {
            ObjectIdentifier object = p.contextObjectId(0, "object-identifier");
            p.opening(1, "list-of-property-references");
            List<PropertyReference> refs = new ArrayList<>();
            while (!p.nextIsClosing(1)) {
                refs.add(ApduParams.readReference(p, 0, 1));
                if (++count > limits.maxValues()) {
                    throw new DecodeException(RejectReason.BUFFER_OVERFLOW, "too many property references");
                }
            }
            p.closing(1, "list-of-property-references");
            if (refs.isEmpty()) {
                throw new DecodeException(RejectReason.MISSING_REQUIRED_PARAMETER, "empty list of property references");
            }
            out.add(new ObjectReads(object, refs));
        }
        return out;
    }

    /**
     * ReadPropertyMultiple-ACK: one ReadAccessResult per entry of {@code results}, in that order, errors inline.
     * The entries mirror the request's ReadAccessSpecifications, so two specifications for the same
     * object give two ReadAccessResults.
     */
    public static byte[] encodeReadPropertyMultipleAck(List<ObjectResults> results, int capacity) {
        ByteWriter w = new ByteWriter(capacity);
        for (ObjectResults group : results) {
            ValueCodec.writeContextObjectId(w, 0, group.object());
            TagCodec.writeOpening(w, 1);
            for (PropertyResult r : group.results()) {
                writeResult(w, r);
            }
            TagCodec.writeClosing(w, 1);
        }
        return w.toByteArray();
    }

    private static void writeResult(ByteWriter w, PropertyResult r) {
        ApduParams.writeReference(w, 2, 3, r.reference());
        if (r.value().isPresent()) {
            TagCodec.writeOpening(w, 4);
            ValueCodec.encode(w, r.value().get());
            TagCodec.writeClosing(w, 4);
        } else {
            TagCodec.writeOpening(w, 5);
            ErrorCodec.writeErrorPair(w, r.error().orElseThrow());
            TagCodec.writeClosing(w, 5);
        }
    }

    public static WriteRequest decodeWriteProperty(byte[] params, DecodeLimits limits) throws DecodeException {
        ParamReader p = new ParamReader(params, limits);
        ObjectIdentifier object = p.contextObjectId(0, "object-identifier");
        PropertyReference ref = ApduParams.readReference(p, 1, 2);
        BACnetValue value = ApduParams.toValue(p.constructed(3, "property-value"));
        long priority = p.nextIsContext(4) ? p.contextUnsigned(4, "priority") : -1;
        p.expectEnd();
        return new WriteRequest(object, ref, value, priority);
    }

    public static List<WriteRequest> decodeWritePropertyMultiple(byte[] params, DecodeLimits limits)
            throws DecodeException {
        ParamReader p = new ParamReader(params, limits);
        List<WriteRequest> out = new ArrayList<>();
        if (p.atEnd()) {
            throw new DecodeException(RejectReason.MISSING_REQUIRED_PARAMETER, "empty WritePropertyMultiple");
        }
        while (!p.atEnd()) {
            ObjectIdentifier object = p.contextObjectId(0, "object-identifier");
            p.opening(1, "list-of-properties");
            int before = out.size();
            while (!p.nextIsClosing(1)) {
                PropertyReference ref = ApduParams.readReference(p, 0, 1);
                BACnetValue value = ApduParams.toValue(p.constructed(2, "value"));
                long priority = p.nextIsContext(3) ? p.contextUnsigned(3, "priority") : -1;
                out.add(new WriteRequest(object, ref, value, priority));
                if (out.size() > limits.maxValues()) {
                    throw new DecodeException(RejectReason.BUFFER_OVERFLOW, "too many writes");
                }
            }
            p.closing(1, "list-of-properties");
            if (out.size() == before) {
                throw new DecodeException(RejectReason.MISSING_REQUIRED_PARAMETER, "empty list of properties");
            }
        }
        return out;
    }

    /** WritePropertyMultiple-Error: the error and the first failed write. */
    public static byte[] encodeWritePropertyMultipleError(BACnetError error, ObjectIdentifier object,
                                                          PropertyReference ref) {
        ByteWriter w = new ByteWriter(64);
        TagCodec.writeOpening(w, 0);
        ErrorCodec.writeErrorPair(w, error);
        TagCodec.writeClosing(w, 0);
        TagCodec.writeOpening(w, 1);
        ValueCodec.writeContextObjectId(w, 0, object);
        ApduParams.writeReference(w, 1, 2, ref);
        TagCodec.writeClosing(w, 1);
        return w.toByteArray();
    }
}
