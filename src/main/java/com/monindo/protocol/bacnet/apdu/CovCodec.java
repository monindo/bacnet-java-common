package com.monindo.protocol.bacnet.apdu;

import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.ObjectType;
import com.monindo.protocol.bacnet.Priority;
import com.monindo.protocol.bacnet.PropertyIdentifier;
import com.monindo.protocol.bacnet.PropertyReference;
import com.monindo.protocol.bacnet.PropertyValue;
import com.monindo.protocol.bacnet.RejectReason;
import com.monindo.protocol.bacnet.codec.ByteWriter;
import com.monindo.protocol.bacnet.codec.DecodeException;
import com.monindo.protocol.bacnet.codec.DecodeLimits;
import com.monindo.protocol.bacnet.codec.ParamReader;
import com.monindo.protocol.bacnet.codec.TagCodec;
import com.monindo.protocol.bacnet.codec.ValueCodec;
import java.util.ArrayList;
import java.util.List;

/** SubscribeCOV, SubscribeCOVProperty and the COV notifications. Decoders are strict: a missing, misplaced or extra parameter fails. */
public final class CovCodec {

    private CovCodec() {
    }

    public record CovNotificationData(long subscriberProcessId, ObjectIdentifier initiatingDevice,
                                      ObjectIdentifier monitoredObject, long timeRemaining,
                                      List<PropertyValue> values) {
        public CovNotificationData {
            values = List.copyOf(values);
        }
    }

    /** SubscribeCOV; {@code lifetimeSeconds} &lt; 0 encodes a cancellation (no confirmed flag, no lifetime). */
    public static byte[] encodeSubscribeCov(long processId, ObjectIdentifier object, boolean confirmed,
                                            long lifetimeSeconds) {
        ByteWriter w = new ByteWriter(32);
        ValueCodec.writeContextUnsigned(w, 0, processId);
        ValueCodec.writeContextObjectId(w, 1, object);
        if (lifetimeSeconds >= 0) {
            ValueCodec.writeContextBoolean(w, 2, confirmed);
            ValueCodec.writeContextUnsigned(w, 3, lifetimeSeconds);
        }
        return w.toByteArray();
    }

    /** SubscribeCOVProperty; {@code lifetimeSeconds} &lt; 0 encodes a cancellation. */
    public static byte[] encodeSubscribeCovProperty(long processId, ObjectIdentifier object, boolean confirmed,
                                                    long lifetimeSeconds, PropertyReference property,
                                                    Float covIncrement) {
        ByteWriter w = new ByteWriter(48);
        ValueCodec.writeContextUnsigned(w, 0, processId);
        ValueCodec.writeContextObjectId(w, 1, object);
        if (lifetimeSeconds >= 0) {
            ValueCodec.writeContextBoolean(w, 2, confirmed);
            ValueCodec.writeContextUnsigned(w, 3, lifetimeSeconds);
        }
        TagCodec.writeOpening(w, 4);
        ApduParams.writeReference(w, 0, 1, property);
        TagCodec.writeClosing(w, 4);
        if (covIncrement != null && lifetimeSeconds >= 0) {
            ValueCodec.writeContextReal(w, 5, covIncrement);
        }
        return w.toByteArray();
    }

    public static CovNotificationData decodeCovNotification(byte[] params, DecodeLimits limits)
            throws DecodeException {
        ParamReader p = new ParamReader(params, limits);
        long pid = p.contextUnsigned(0, "subscriber-process-identifier");
        ObjectIdentifier device = p.contextObjectId(1, "initiating-device-identifier");
        ObjectIdentifier object = p.contextObjectId(2, "monitored-object-identifier");
        long remaining = p.contextUnsigned(3, "time-remaining");
        p.opening(4, "list-of-values");
        List<PropertyValue> values = new ArrayList<>();
        while (!p.nextIsClosing(4)) {
            PropertyIdentifier property = ApduParams.property(p.contextEnumerated(0, "property-identifier"));
            PropertyReference ref = ApduParams.reference(property, p.optionalContextUnsigned(1, "property-array-index"));
            BACnetValue value = ApduParams.toValue(p.constructed(2, "value"));
            Priority priority = null;
            if (p.nextIsContext(3)) {
                long prio = p.contextUnsigned(3, "priority");
                if (prio < 1 || prio > 16) {
                    throw new DecodeException(RejectReason.PARAMETER_OUT_OF_RANGE, "priority out of range");
                }
                priority = Priority.of((int) prio);
            }
            values.add(new PropertyValue(ref, value, priority));
            if (values.size() > limits.maxValues()) {
                throw new DecodeException(RejectReason.BUFFER_OVERFLOW, "too many values");
            }
        }
        p.closing(4, "list-of-values");
        p.expectEnd();
        if (pid > 0xFFFF_FFFFL || remaining < 0 || remaining > 0xFFFF_FFFFL
                || !device.type().equals(com.monindo.protocol.bacnet.ObjectType.DEVICE)) {
            throw new DecodeException(RejectReason.PARAMETER_OUT_OF_RANGE, "notification parameter out of range");
        }
        return new CovNotificationData(pid, device, object, remaining, values);
    }

    /** Encodes COV notification parameters (used by tests and by the future server role). */
    public static byte[] encodeCovNotification(long processId, ObjectIdentifier device, ObjectIdentifier object,
                                               long timeRemaining, List<PropertyValue> values, int capacity) {
        ByteWriter w = new ByteWriter(capacity);
        ValueCodec.writeContextUnsigned(w, 0, processId);
        ValueCodec.writeContextObjectId(w, 1, device);
        ValueCodec.writeContextObjectId(w, 2, object);
        ValueCodec.writeContextUnsigned(w, 3, timeRemaining);
        TagCodec.writeOpening(w, 4);
        for (PropertyValue pv : values) {
            ApduParams.writeReference(w, 0, 1, pv.reference());
            TagCodec.writeOpening(w, 2);
            ValueCodec.encode(w, pv.value());
            TagCodec.writeClosing(w, 2);
            if (pv.priority() != null) {
                ValueCodec.writeContextUnsigned(w, 3, pv.priority().level());
            }
        }
        TagCodec.writeClosing(w, 4);
        return w.toByteArray();
    }

    /**
     * SubscribeCOV or SubscribeCOVProperty. A cancellation has neither {@code confirmed} nor {@code lifetime}
     * ({@code cancellation()}). {@code lifetime} is -1 when absent; {@code property} is null for SubscribeCOV;
     * {@code covIncrement} is null when absent.
     */
    public record SubscribeRequest(long processId, ObjectIdentifier object, Boolean confirmed, long lifetime,
                                   PropertyReference property, Float covIncrement) {
        public boolean cancellation() {
            return confirmed == null && lifetime < 0;
        }
    }

    public static SubscribeRequest decodeSubscribeCov(byte[] params, DecodeLimits limits) throws DecodeException {
        ParamReader p = new ParamReader(params, limits);
        long pid = ApduParams.unsigned32(p.contextUnsigned(0, "subscriber-process-identifier"), "process identifier");
        ObjectIdentifier object = p.contextObjectId(1, "monitored-object-identifier");
        Boolean confirmed = p.nextIsContext(2) ? p.contextBoolean(2, "issue-confirmed-notifications") : null;
        long lifetime = p.nextIsContext(3) ? ApduParams.unsigned32(p.contextUnsigned(3, "lifetime"), "lifetime") : -1;
        p.expectEnd();
        if (confirmed == null && lifetime >= 0) {
            // Lifetime requires Issue Confirmed Notifications.
            throw new DecodeException(RejectReason.MISSING_REQUIRED_PARAMETER, "lifetime without issue-confirmed");
        }
        return new SubscribeRequest(pid, object, confirmed, lifetime, null, null);
    }

    public static SubscribeRequest decodeSubscribeCovProperty(byte[] params, DecodeLimits limits)
            throws DecodeException {
        ParamReader p = new ParamReader(params, limits);
        long pid = ApduParams.unsigned32(p.contextUnsigned(0, "subscriber-process-identifier"), "process identifier");
        ObjectIdentifier object = p.contextObjectId(1, "monitored-object-identifier");
        Boolean confirmed = p.nextIsContext(2) ? p.contextBoolean(2, "issue-confirmed-notifications") : null;
        long lifetime = p.nextIsContext(3) ? ApduParams.unsigned32(p.contextUnsigned(3, "lifetime"), "lifetime") : -1;
        p.opening(4, "monitored-property-identifier");
        PropertyReference ref = ApduParams.readReference(p, 0, 1);
        p.closing(4, "monitored-property-identifier");
        Float increment = p.nextIsContext(5) ? p.contextReal(5, "cov-increment") : null;
        p.expectEnd();
        if (confirmed == null && lifetime >= 0) {
            throw new DecodeException(RejectReason.MISSING_REQUIRED_PARAMETER, "lifetime without issue-confirmed");
        }
        return new SubscribeRequest(pid, object, confirmed, lifetime, ref, increment);
    }
}
