package com.monindo.protocol.bacnet.apdu;

import com.monindo.protocol.bacnet.AlarmSummary;
import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.EnrollmentFilter;
import com.monindo.protocol.bacnet.EnrollmentSummary;
import com.monindo.protocol.bacnet.EventInformation;
import com.monindo.protocol.bacnet.EventState;
import com.monindo.protocol.bacnet.EventSummary;
import com.monindo.protocol.bacnet.EventTransitions;
import com.monindo.protocol.bacnet.EventType;
import com.monindo.protocol.bacnet.NotifyType;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.ObjectType;
import com.monindo.protocol.bacnet.RejectReason;
import com.monindo.protocol.bacnet.TimeStamp;
import com.monindo.protocol.bacnet.codec.ByteWriter;
import com.monindo.protocol.bacnet.codec.DecodeException;
import com.monindo.protocol.bacnet.codec.DecodeLimits;
import com.monindo.protocol.bacnet.codec.ParamReader;
import com.monindo.protocol.bacnet.codec.Tag;
import com.monindo.protocol.bacnet.codec.TagCodec;
import com.monindo.protocol.bacnet.codec.ValueCodec;
import java.util.ArrayList;
import java.util.List;
import java.util.OptionalLong;

/** Alarm and event services: summaries, enrollment, acknowledgement and notifications. Decoders are strict: a missing, misplaced or extra parameter fails. */
public final class AlarmEventCodec {

    private AlarmEventCodec() {
    }

    /** An AcknowledgeAlarm request. */
    public record AcknowledgeAlarmRequest(long processId, ObjectIdentifier object, EventState stateAcknowledged,
                                          TimeStamp timeStamp, BACnetValue.CharacterString source,
                                          TimeStamp timeOfAcknowledgment) {
    }

    /**
     * The parameters of a ConfirmedEventNotification or UnconfirmedEventNotification (same production). Optional
     * parameters absent from the request are {@code null}. {@code eventValues} holds the content of
     * {@code [12] event-values} decoded generically (the {@code BACnetNotificationParameters} choices are not laid out), or
     * is {@code null} when the parameter is absent.
     */
    public record EventNotificationData(long processId, ObjectIdentifier initiatingDevice,
                                        ObjectIdentifier eventObject, TimeStamp timeStamp, long notificationClass,
                                        int priority, EventType eventType, BACnetValue.CharacterString messageText,
                                        NotifyType notifyType, Boolean ackRequired, EventState fromState,
                                        EventState toState, List<BACnetValue> eventValues) {
        public EventNotificationData {
            if (priority < 0 || priority > 255) {
                throw new IllegalArgumentException("priority out of range");
            }
            eventValues = eventValues == null ? null : List.copyOf(eventValues);
        }
    }

    private static void writeTimeStamp(ByteWriter w, TimeStamp ts) {
        switch (ts) {
            case TimeStamp.OfTime t -> ValueCodec.writeContextTime(w, 0, t.time());
            case TimeStamp.OfSequenceNumber s -> ValueCodec.writeContextUnsigned(w, 1, s.sequenceNumber());
            case TimeStamp.OfDateTime dt -> {
                TagCodec.writeOpening(w, 2);
                ValueCodec.encode(w, dt.date());
                ValueCodec.encode(w, dt.time());
                TagCodec.writeClosing(w, 2);
            }
        }
    }

    private static TimeStamp readTimeStamp(ParamReader p) throws DecodeException {
        if (p.nextIsContext(0)) {
            return new TimeStamp.OfTime((BACnetValue.Time) p.contextValue(0, Tag.TIME, "time"));
        }
        if (p.nextIsContext(1)) {
            long n = p.contextUnsigned(1, "sequence-number");
            if (n < 0 || n > 0xFFFF) {
                throw new DecodeException(RejectReason.PARAMETER_OUT_OF_RANGE, "sequence-number out of range");
            }
            return new TimeStamp.OfSequenceNumber((int) n);
        }
        if (p.nextIsOpening(2)) {
            p.opening(2, "date-time");
            BACnetValue.Date date = p.applicationDate("date");
            BACnetValue.Time time = p.applicationTime("time");
            p.closing(2, "date-time");
            return new TimeStamp.OfDateTime(date, time);
        }
        throw new DecodeException(RejectReason.INVALID_TAG, "expected a time stamp");
    }

    private static EventState eventState(long value) throws DecodeException {
        return EventState.of(ApduParams.bounded(value, EventState.MAX_VALUE));
    }

    private static EventType eventType(long value) throws DecodeException {
        return EventType.of(ApduParams.bounded(value, EventType.MAX_VALUE));
    }

    private static EventTransitions transitions(BACnetValue bits) {
        return EventTransitions.of((BACnetValue.BitString) bits);
    }

    /** {@code lastReceived}: the last object of the previous page, or {@code null} for the first page. */
    public static byte[] encodeGetEventInformation(ObjectIdentifier lastReceived) {
        ByteWriter w = new ByteWriter(8);
        if (lastReceived != null) {
            ValueCodec.writeContextObjectId(w, 0, lastReceived);
        }
        return w.toByteArray();
    }

    /**
     * Decodes a GetEventInformation request: the optional {@code [0] last-received-object-identifier}, or
     * {@code null} for the first page.
     */
    public static ObjectIdentifier decodeGetEventInformation(byte[] params, DecodeLimits limits)
            throws DecodeException {
        ParamReader p = new ParamReader(params, limits);
        ObjectIdentifier last = p.nextIsContext(0) ? p.contextObjectId(0, "last-received-object-identifier") : null;
        p.expectEnd();
        return last;
    }

    /** Checks that a GetAlarmSummary request carries no parameters. */
    public static void decodeGetAlarmSummary(byte[] params, DecodeLimits limits) throws DecodeException {
        new ParamReader(params, limits).expectEnd();
    }

    public static EventInformation decodeGetEventInformationAck(byte[] params, DecodeLimits limits)
            throws DecodeException {
        ParamReader p = new ParamReader(params, limits);
        p.opening(0, "list-of-event-summaries");
        List<EventSummary> summaries = new ArrayList<>();
        while (!p.nextIsClosing(0)) {
            ObjectIdentifier object = p.contextObjectId(0, "object-identifier");
            EventState state = eventState(p.contextEnumerated(1, "event-state"));
            EventTransitions acked = transitions(p.contextValue(2, Tag.BIT_STRING, "acknowledged-transitions"));
            p.opening(3, "event-time-stamps");
            List<TimeStamp> stamps = List.of(readTimeStamp(p), readTimeStamp(p), readTimeStamp(p));
            p.closing(3, "event-time-stamps");
            long notify = p.contextEnumerated(4, "notify-type");
            if (notify < 0 || notify > 2) {
                throw new DecodeException(RejectReason.PARAMETER_OUT_OF_RANGE, "notify-type out of range");
            }
            EventTransitions enable = transitions(p.contextValue(5, Tag.BIT_STRING, "event-enable"));
            p.opening(6, "event-priorities");
            List<Long> priorities = List.of(p.applicationUnsigned("priority"), p.applicationUnsigned("priority"),
                    p.applicationUnsigned("priority"));
            p.closing(6, "event-priorities");
            for (long prio : priorities) {
                ApduParams.unsigned32(prio, "event priority");
            }
            summaries.add(new EventSummary(object, state, acked, stamps, NotifyType.of(notify), enable, priorities));
            ApduParams.checkCount(summaries.size(), limits, "event summaries");
        }
        p.closing(0, "list-of-event-summaries");
        boolean more = p.contextBoolean(1, "more-events");
        p.expectEnd();
        return new EventInformation(summaries, more);
    }

    public static byte[] encodeGetEventInformationAck(EventInformation info, int capacity) {
        ByteWriter w = new ByteWriter(capacity);
        TagCodec.writeOpening(w, 0);
        for (EventSummary s : info.summaries()) {
            ValueCodec.writeContextObjectId(w, 0, s.object());
            ValueCodec.writeContextUnsigned(w, 1, s.eventState().value());
            ValueCodec.writeBitString(w, 2, true, s.acknowledgedTransitions().toBitString());
            TagCodec.writeOpening(w, 3);
            for (TimeStamp ts : s.eventTimeStamps()) {
                writeTimeStamp(w, ts);
            }
            TagCodec.writeClosing(w, 3);
            ValueCodec.writeContextUnsigned(w, 4, s.notifyType().value());
            ValueCodec.writeBitString(w, 5, true, s.eventEnable().toBitString());
            TagCodec.writeOpening(w, 6);
            for (long prio : s.eventPriorities()) {
                ValueCodec.writeUnsigned(w, Tag.UNSIGNED, false, prio);
            }
            TagCodec.writeClosing(w, 6);
        }
        TagCodec.writeClosing(w, 0);
        ValueCodec.writeContextBoolean(w, 1, info.moreEvents());
        return w.toByteArray();
    }

    public static List<AlarmSummary> decodeGetAlarmSummaryAck(byte[] params, DecodeLimits limits)
            throws DecodeException {
        ParamReader p = new ParamReader(params, limits);
        List<AlarmSummary> out = new ArrayList<>();
        while (!p.atEnd()) {
            ObjectIdentifier object = p.applicationObjectId("object-identifier");
            EventState state = eventState(p.applicationEnumerated("alarm-state"));
            EventTransitions acked = transitions(p.application(Tag.BIT_STRING, "acknowledged-transitions"));
            out.add(new AlarmSummary(object, state, acked));
            ApduParams.checkCount(out.size(), limits, "alarm summaries");
        }
        return out;
    }

    public static byte[] encodeGetAlarmSummaryAck(List<AlarmSummary> summaries, int capacity) {
        ByteWriter w = new ByteWriter(capacity);
        for (AlarmSummary s : summaries) {
            ApduParams.writeApplicationObjectId(w, s.object());
            ValueCodec.writeUnsigned(w, Tag.ENUMERATED, false, s.alarmState().value());
            ValueCodec.encode(w, s.acknowledgedTransitions().toBitString());
        }
        return w.toByteArray();
    }

    public static byte[] encodeGetEnrollmentSummary(EnrollmentFilter f, int capacity) {
        ByteWriter w = new ByteWriter(capacity);
        ValueCodec.writeContextUnsigned(w, 0, f.acknowledgment().value());
        if (f.recipient() != null) {
            TagCodec.writeOpening(w, 1);
            TagCodec.writeOpening(w, 0);
            switch (f.recipient().recipient()) {
                case EnrollmentFilter.Recipient.Device d -> ValueCodec.writeContextObjectId(w, 0, d.device());
                case EnrollmentFilter.Recipient.Address a -> {
                    TagCodec.writeOpening(w, 1);
                    ValueCodec.writeUnsigned(w, Tag.UNSIGNED, false, a.network());
                    ValueCodec.encode(w, a.mac());
                    TagCodec.writeClosing(w, 1);
                }
            }
            TagCodec.writeClosing(w, 0);
            ValueCodec.writeContextUnsigned(w, 1, f.recipient().processId());
            TagCodec.writeClosing(w, 1);
        }
        if (f.eventState() != null) {
            ValueCodec.writeContextUnsigned(w, 2, f.eventState().value());
        }
        if (f.eventType() != null) {
            ValueCodec.writeContextUnsigned(w, 3, f.eventType().value());
        }
        if (f.priority() != null) {
            TagCodec.writeOpening(w, 4);
            ValueCodec.writeContextUnsigned(w, 0, f.priority().min());
            ValueCodec.writeContextUnsigned(w, 1, f.priority().max());
            TagCodec.writeClosing(w, 4);
        }
        if (f.notificationClass().isPresent()) {
            ValueCodec.writeContextUnsigned(w, 5, f.notificationClass().getAsLong());
        }
        return w.toByteArray();
    }

    /**
     * Decodes a GetEnrollmentSummary request into its filters. Every value is range-checked before the filter types
     * see it: acknowledgment filter 0..2, event-state filter 0..4, a device recipient of type device, a network
     * number 0..65535, unsigned32 process identifier and notification class, and priorities
     * {@code 0 <= min <= max <= 255}.
     */
    public static EnrollmentFilter decodeGetEnrollmentSummary(byte[] params, DecodeLimits limits)
            throws DecodeException {
        ParamReader p = new ParamReader(params, limits);
        EnrollmentFilter.Acknowledgment ack = EnrollmentFilter.Acknowledgment.values()[(int) ApduParams.bounded(
                p.contextEnumerated(0, "acknowledgment-filter"), EnrollmentFilter.Acknowledgment.values().length - 1)];
        EnrollmentFilter.RecipientProcess recipient = null;
        if (p.nextIsOpening(1)) {
            p.opening(1, "enrollment-filter");
            p.opening(0, "recipient");
            EnrollmentFilter.Recipient who;
            if (p.nextIsContext(0)) {
                ObjectIdentifier device = p.contextObjectId(0, "device");
                if (!ObjectType.DEVICE.equals(device.type())) {
                    throw new DecodeException(RejectReason.PARAMETER_OUT_OF_RANGE, "recipient is not a device");
                }
                who = new EnrollmentFilter.Recipient.Device(device);
            } else if (p.nextIsOpening(1)) {
                p.opening(1, "address");
                long network = p.applicationUnsigned("network-number");
                if (network < 0 || network > 0xFFFF) {
                    throw new DecodeException(RejectReason.PARAMETER_OUT_OF_RANGE, "network-number out of range");
                }
                BACnetValue.OctetString mac = (BACnetValue.OctetString) p.application(Tag.OCTET_STRING,
                        "mac-address");
                p.closing(1, "address");
                who = new EnrollmentFilter.Recipient.Address((int) network, mac);
            } else {
                throw new DecodeException(RejectReason.INVALID_TAG, "expected device or address");
            }
            p.closing(0, "recipient");
            long processId = ApduParams.unsigned32(p.contextUnsigned(1, "process-identifier"), "process-identifier");
            p.closing(1, "enrollment-filter");
            recipient = new EnrollmentFilter.RecipientProcess(who, processId);
        }
        EnrollmentFilter.EventStateFilter state = null;
        if (p.nextIsContext(2)) {
            state = EnrollmentFilter.EventStateFilter.values()[(int) ApduParams.bounded(
                    p.contextEnumerated(2, "event-state-filter"),
                    EnrollmentFilter.EventStateFilter.values().length - 1)];
        }
        EventType type = p.nextIsContext(3) ? eventType(p.contextEnumerated(3, "event-type-filter")) : null;
        EnrollmentFilter.PriorityRange priority = null;
        if (p.nextIsOpening(4)) {
            p.opening(4, "priority-filter");
            long min = p.contextUnsigned(0, "min-priority");
            long max = p.contextUnsigned(1, "max-priority");
            p.closing(4, "priority-filter");
            if (min < 0 || max < 0 || max > 0xFF || min > max) {
                throw new DecodeException(RejectReason.PARAMETER_OUT_OF_RANGE, "priority filter out of range");
            }
            priority = new EnrollmentFilter.PriorityRange((int) min, (int) max);
        }
        OptionalLong notificationClass = OptionalLong.empty();
        if (p.nextIsContext(5)) {
            notificationClass = OptionalLong.of(
                    ApduParams.unsigned32(p.contextUnsigned(5, "notification-class-filter"), "notification-class-filter"));
        }
        p.expectEnd();
        return new EnrollmentFilter(ack, recipient, state, type, priority, notificationClass);
    }

    public static List<EnrollmentSummary> decodeGetEnrollmentSummaryAck(byte[] params, DecodeLimits limits)
            throws DecodeException {
        ParamReader p = new ParamReader(params, limits);
        List<EnrollmentSummary> out = new ArrayList<>();
        while (!p.atEnd()) {
            ObjectIdentifier object = p.applicationObjectId("object-identifier");
            EventType type = eventType(p.applicationEnumerated("event-type"));
            EventState state = eventState(p.applicationEnumerated("event-state"));
            long priority = p.applicationUnsigned("priority");
            if (priority < 0 || priority > 0xFF) {
                throw new DecodeException(RejectReason.PARAMETER_OUT_OF_RANGE, "priority out of range");
            }
            OptionalLong notificationClass = OptionalLong.empty();
            if (p.nextIsApplication(Tag.UNSIGNED)) {
                notificationClass = OptionalLong.of(
                        ApduParams.unsigned32(p.applicationUnsigned("notification-class"), "notification-class"));
            }
            out.add(new EnrollmentSummary(object, type, state, (int) priority, notificationClass));
            ApduParams.checkCount(out.size(), limits, "enrollment summaries");
        }
        return out;
    }

    public static byte[] encodeGetEnrollmentSummaryAck(List<EnrollmentSummary> summaries, int capacity) {
        ByteWriter w = new ByteWriter(capacity);
        for (EnrollmentSummary s : summaries) {
            ApduParams.writeApplicationObjectId(w, s.object());
            ValueCodec.writeUnsigned(w, Tag.ENUMERATED, false, s.eventType().value());
            ValueCodec.writeUnsigned(w, Tag.ENUMERATED, false, s.eventState().value());
            ValueCodec.writeUnsigned(w, Tag.UNSIGNED, false, s.priority());
            if (s.notificationClass().isPresent()) {
                ValueCodec.writeUnsigned(w, Tag.UNSIGNED, false, s.notificationClass().getAsLong());
            }
        }
        return w.toByteArray();
    }

    public static byte[] encodeAcknowledgeAlarm(long processId, ObjectIdentifier eventObject,
                                                EventState stateAcknowledged, TimeStamp timeStamp,
                                                BACnetValue.CharacterString source, TimeStamp timeOfAcknowledgment,
                                                int capacity) {
        ByteWriter w = new ByteWriter(capacity);
        ValueCodec.writeContextUnsigned(w, 0, processId);
        ValueCodec.writeContextObjectId(w, 1, eventObject);
        ValueCodec.writeContextUnsigned(w, 2, stateAcknowledged.value());
        TagCodec.writeOpening(w, 3);
        writeTimeStamp(w, timeStamp);
        TagCodec.writeClosing(w, 3);
        ValueCodec.writeCharacterString(w, 4, true, source);
        TagCodec.writeOpening(w, 5);
        writeTimeStamp(w, timeOfAcknowledgment);
        TagCodec.writeClosing(w, 5);
        return w.toByteArray();
    }

    /**
     * Decodes an AcknowledgeAlarm request. The process identifier is an unsigned32 and the acknowledged state at most
     * {@link EventState#MAX_VALUE}; the responder checks the state and the time stamp against the object.
     */
    public static AcknowledgeAlarmRequest decodeAcknowledgeAlarm(byte[] params, DecodeLimits limits)
            throws DecodeException {
        ParamReader p = new ParamReader(params, limits);
        long processId = ApduParams.unsigned32(p.contextUnsigned(0, "acknowledging-process-identifier"),
                "acknowledging-process-identifier");
        ObjectIdentifier object = p.contextObjectId(1, "event-object-identifier");
        EventState state = eventState(p.contextEnumerated(2, "event-state-acknowledged"));
        p.opening(3, "time-stamp");
        TimeStamp timeStamp = readTimeStamp(p);
        p.closing(3, "time-stamp");
        BACnetValue.CharacterString source = p.contextCharacterString(4, "acknowledgment-source");
        p.opening(5, "time-of-acknowledgment");
        TimeStamp timeOfAck = readTimeStamp(p);
        p.closing(5, "time-of-acknowledgment");
        p.expectEnd();
        return new AcknowledgeAlarmRequest(processId, object, state, timeStamp, source, timeOfAck);
    }

    /** Encodes the parameters of an event notification (the same for the confirmed and the unconfirmed service). */
    public static byte[] encodeEventNotification(EventNotificationData n, int capacity) {
        ByteWriter w = new ByteWriter(capacity);
        ValueCodec.writeContextUnsigned(w, 0, n.processId());
        ValueCodec.writeContextObjectId(w, 1, n.initiatingDevice());
        ValueCodec.writeContextObjectId(w, 2, n.eventObject());
        TagCodec.writeOpening(w, 3);
        writeTimeStamp(w, n.timeStamp());
        TagCodec.writeClosing(w, 3);
        ValueCodec.writeContextUnsigned(w, 4, n.notificationClass());
        ValueCodec.writeContextUnsigned(w, 5, n.priority());
        ValueCodec.writeContextUnsigned(w, 6, n.eventType().value());
        if (n.messageText() != null) {
            ValueCodec.writeCharacterString(w, 7, true, n.messageText());
        }
        ValueCodec.writeContextUnsigned(w, 8, n.notifyType().value());
        if (n.ackRequired() != null) {
            ValueCodec.writeContextBoolean(w, 9, n.ackRequired());
        }
        if (n.fromState() != null) {
            ValueCodec.writeContextUnsigned(w, 10, n.fromState().value());
        }
        ValueCodec.writeContextUnsigned(w, 11, n.toState().value());
        if (n.eventValues() != null) {
            TagCodec.writeOpening(w, 12);
            for (BACnetValue v : n.eventValues()) {
                ValueCodec.encode(w, v);
            }
            TagCodec.writeClosing(w, 12);
        }
        return w.toByteArray();
    }

    /**
     * Decodes the parameters of a ConfirmedEventNotification or UnconfirmedEventNotification. The process identifier
     * and the notification class are unsigned32, the initiating device a Device object, the priority 0..255, the notify type 0..2, the event type and states
     * at most their open enumeration's maximum; {@code [12] event-values} is decoded generically, bounded by
     * {@code limits}.
     */
    public static EventNotificationData decodeEventNotification(byte[] params, DecodeLimits limits)
            throws DecodeException {
        ParamReader p = new ParamReader(params, limits);
        long processId = ApduParams.unsigned32(p.contextUnsigned(0, "process-identifier"), "process-identifier");
        ObjectIdentifier device = p.contextObjectId(1, "initiating-device-identifier");
        if (!device.type().equals(ObjectType.DEVICE)) {
            throw new DecodeException(RejectReason.PARAMETER_OUT_OF_RANGE, "initiating device is not a device");
        }
        ObjectIdentifier object = p.contextObjectId(2, "event-object-identifier");
        p.opening(3, "time-stamp");
        TimeStamp timeStamp = readTimeStamp(p);
        p.closing(3, "time-stamp");
        long notificationClass = ApduParams.unsigned32(p.contextUnsigned(4, "notification-class"), "notification-class");
        long priority = p.contextUnsigned(5, "priority");
        if (priority < 0 || priority > 255) {
            throw new DecodeException(RejectReason.PARAMETER_OUT_OF_RANGE, "priority out of range");
        }
        EventType eventType = eventType(p.contextEnumerated(6, "event-type"));
        BACnetValue.CharacterString message = p.nextIsContext(7) ? p.contextCharacterString(7, "message-text") : null;
        long notify = p.contextEnumerated(8, "notify-type");
        if (notify < 0 || notify > 2) {
            throw new DecodeException(RejectReason.PARAMETER_OUT_OF_RANGE, "notify-type out of range");
        }
        Boolean ackRequired = p.nextIsContext(9) ? p.contextBoolean(9, "ack-required") : null;
        EventState from = p.nextIsContext(10) ? eventState(p.contextEnumerated(10, "from-state")) : null;
        EventState to = eventState(p.contextEnumerated(11, "to-state"));
        List<BACnetValue> values = p.nextIsOpening(12) ? p.constructed(12, "event-values") : null;
        p.expectEnd();
        return new EventNotificationData(processId, device, object, timeStamp, notificationClass, (int) priority,
                eventType, message, NotifyType.of(notify), ackRequired, from, to, values);
    }
}
