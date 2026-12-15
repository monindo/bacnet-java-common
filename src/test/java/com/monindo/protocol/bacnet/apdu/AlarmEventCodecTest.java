package com.monindo.protocol.bacnet.apdu;

import static com.monindo.protocol.bacnet.apdu.DecodeChecks.onlyDecodeExceptions;
import static com.monindo.protocol.bacnet.apdu.DecodeChecks.reason;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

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
import com.monindo.protocol.bacnet.codec.DecodeException;
import com.monindo.protocol.bacnet.codec.DecodeLimits;
import com.monindo.protocol.bacnet.kb.Hex;
import java.util.List;
import java.util.OptionalLong;
import org.junit.jupiter.api.Test;

/**
 * Alarm and event codecs: summaries, event information, acknowledgement and notifications: corpus and hand-built encodings, round trips, decoder strictness.
 */
class AlarmEventCodecTest {

    private static final DecodeLimits LIMITS = new DecodeLimits(32, 10_000);
    private static final ObjectIdentifier AV2 = ObjectIdentifier.of(ObjectType.ANALOG_VALUE, 2);
    private static final ObjectIdentifier TL0 = ObjectIdentifier.of(ObjectType.TREND_LOG, 0);
    private static final BACnetValue.Date DATE = new BACnetValue.Date(2026, 12, 5, 6);
    private static final BACnetValue.Time TIME = new BACnetValue.Time(10, 20, 30, 40);
    private static final ObjectIdentifier DEV9 = ObjectIdentifier.of(ObjectType.DEVICE, 9);
    private static final ObjectIdentifier DEV = ObjectIdentifier.of(ObjectType.DEVICE, 1234);

    private static AlarmEventCodec.EventNotificationData fullNotification() {
        List<BACnetValue> values = List.of(new BACnetValue.Constructed(5, List.of(
                new BACnetValue.Constructed(0, List.of(new BACnetValue.Real(150f))),
                new BACnetValue.Context(1, Hex.bytes("0400")),
                new BACnetValue.Context(2, Hex.bytes("42c80000")))));
        return new AlarmEventCodec.EventNotificationData(4_000_000_000L, DEV9, AV2,
                new TimeStamp.OfDateTime(DATE, TIME), 70_000, 255, EventType.OUT_OF_RANGE,
                BACnetValue.CharacterString.of("high"), NotifyType.ALARM, true, EventState.NORMAL,
                EventState.HIGH_LIMIT, values);
    }

    @Test
    void getEventInformationMatchesTheCorpus() throws DecodeException {
        // packet-corpus/OM-005 (bacnet-stack, bacnet4j): empty request; empty list, no more events.
        assertThat(AlarmEventCodec.encodeGetEventInformation(null)).isEmpty();
        EventInformation info = AlarmEventCodec.decodeGetEventInformationAck(Hex.bytes("0e0f1900"), LIMITS);
        assertThat(info.summaries()).isEmpty();
        assertThat(info.moreEvents()).isFalse();
        assertThat(Hex.hex(AlarmEventCodec.encodeGetEventInformation(AV2))).isEqualTo("0c00800002");
    }

    @Test
    void acknowledgeAlarmEncoding() {
        byte[] b = AlarmEventCodec.encodeAcknowledgeAlarm(7, AV2, EventState.HIGH_LIMIT,
                new TimeStamp.OfDateTime(DATE, TIME), BACnetValue.CharacterString.of("op"),
                new TimeStamp.OfTime(TIME), 128);
        assertThat(Hex.hex(b)).isEqualTo("0907" + "1c00800002" + "2903" + "3e" + "2ea47e0c0506b40a141e282f" + "3f"
                + "4b006f70" + "5e" + "0c0a141e28" + "5f");
        byte[] seq = AlarmEventCodec.encodeAcknowledgeAlarm(7, AV2, EventState.OFFNORMAL,
                new TimeStamp.OfSequenceNumber(300), BACnetValue.CharacterString.of(""),
                new TimeStamp.OfSequenceNumber(1), 128);
        assertThat(Hex.hex(seq)).isEqualTo("09071c0080000229023e1a012c3f49005e19015f");
    }

    @Test
    void getEnrollmentSummaryEncoding() {
        assertThat(Hex.hex(AlarmEventCodec.encodeGetEnrollmentSummary(EnrollmentFilter.all(), 64))).isEqualTo("0900");
        EnrollmentFilter f = EnrollmentFilter.all()
                .withAcknowledgment(EnrollmentFilter.Acknowledgment.NOT_ACKED)
                .withRecipient(new EnrollmentFilter.RecipientProcess(new EnrollmentFilter.Recipient.Device(
                        ObjectIdentifier.of(ObjectType.DEVICE, 1234)), 9))
                .withEventState(EnrollmentFilter.EventStateFilter.ACTIVE)
                .withEventType(EventType.OUT_OF_RANGE)
                .withPriority(new EnrollmentFilter.PriorityRange(1, 200))
                .withNotificationClass(5);
        assertThat(Hex.hex(AlarmEventCodec.encodeGetEnrollmentSummary(f, 64)))
                .isEqualTo("0902" + "1e" + "0e" + "0c020004d2" + "0f" + "1909" + "1f" + "2904" + "3905"
                        + "4e" + "0901" + "19c8" + "4f" + "5905");
        EnrollmentFilter byAddress = EnrollmentFilter.all().withRecipient(new EnrollmentFilter.RecipientProcess(
                new EnrollmentFilter.Recipient.Address(5, new BACnetValue.OctetString(Hex.bytes("0a"))), 1));
        assertThat(Hex.hex(AlarmEventCodec.encodeGetEnrollmentSummary(byAddress, 64)))
                .isEqualTo("0900" + "1e0e" + "1e" + "2105" + "610a" + "1f" + "0f" + "1901" + "1f");
        assertThatThrownBy(() -> new EnrollmentFilter.Recipient.Device(AV2))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new EnrollmentFilter.PriorityRange(5, 4)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void eventInformationRoundTrip() throws DecodeException {
        EventSummary s = new EventSummary(AV2, EventState.HIGH_LIMIT, new EventTransitions(false, true, true),
                List.of(new TimeStamp.OfDateTime(DATE, TIME), new TimeStamp.OfTime(TIME),
                        new TimeStamp.OfSequenceNumber(65535)),
                NotifyType.ALARM, EventTransitions.ALL, List.of(10L, 20L, 255L));
        EventInformation info = new EventInformation(List.of(s, s), true);
        byte[] ack = AlarmEventCodec.encodeGetEventInformationAck(info, 1476);
        assertThat(AlarmEventCodec.decodeGetEventInformationAck(ack, LIMITS)).isEqualTo(info);
        onlyDecodeExceptions(ack, b -> AlarmEventCodec.decodeGetEventInformationAck(b, LIMITS));

        // notify-type 3 does not exist.
        byte[] bad = ack.clone();
        int at = Hex.hex(ack).indexOf("4900") / 2;
        bad[at + 1] = 3;
        assertThat(reason(b -> AlarmEventCodec.decodeGetEventInformationAck(b, LIMITS), bad))
                .isEqualTo(RejectReason.PARAMETER_OUT_OF_RANGE);
        // The list is capped.
        assertThat(reason(b -> AlarmEventCodec.decodeGetEventInformationAck(b, new DecodeLimits(32, 1)), ack))
                .isEqualTo(RejectReason.BUFFER_OVERFLOW);
    }

    @Test
    void alarmSummaryRoundTrip() throws DecodeException {
        List<AlarmSummary> list = List.of(new AlarmSummary(AV2, EventState.OFFNORMAL, EventTransitions.NONE),
                new AlarmSummary(TL0, EventState.of(300), new EventTransitions(true, false, true)));
        byte[] ack = AlarmEventCodec.encodeGetAlarmSummaryAck(list, 256);
        assertThat(Hex.hex(ack)).startsWith("c400800002910282050");
        assertThat(AlarmEventCodec.decodeGetAlarmSummaryAck(ack, LIMITS)).isEqualTo(list);
        assertThat(AlarmEventCodec.decodeGetAlarmSummaryAck(new byte[0], LIMITS)).isEmpty();
        assertThat(EventState.of(300).isProprietary()).isTrue();
        assertThat(reason(b -> AlarmEventCodec.decodeGetAlarmSummaryAck(b, new DecodeLimits(32, 1)), ack))
                .isEqualTo(RejectReason.BUFFER_OVERFLOW);
        onlyDecodeExceptions(ack, b -> AlarmEventCodec.decodeGetAlarmSummaryAck(b, LIMITS));
    }

    @Test
    void enrollmentSummaryRoundTrip() throws DecodeException {
        List<EnrollmentSummary> list = List.of(
                new EnrollmentSummary(AV2, EventType.OUT_OF_RANGE, EventState.NORMAL, 100, OptionalLong.of(5)),
                new EnrollmentSummary(TL0, EventType.BUFFER_READY, EventState.FAULT, 255, OptionalLong.empty()),
                new EnrollmentSummary(AV2, EventType.of(500), EventState.NORMAL, 0, OptionalLong.of(70_000)));
        byte[] ack = AlarmEventCodec.encodeGetEnrollmentSummaryAck(list, 256);
        assertThat(AlarmEventCodec.decodeGetEnrollmentSummaryAck(ack, LIMITS)).isEqualTo(list);
        // priority 256 does not fit Unsigned8.
        assertThat(reason(b -> AlarmEventCodec.decodeGetEnrollmentSummaryAck(b, LIMITS),
                Hex.bytes("c4008000029105910022010000"))).isEqualTo(RejectReason.PARAMETER_OUT_OF_RANGE);
        onlyDecodeExceptions(ack, b -> AlarmEventCodec.decodeGetEnrollmentSummaryAck(b, LIMITS));
    }

    @Test
    void enumerationsAreOpenAndNamed() {
        assertThat(EventState.of(5).name()).isEqualTo("life-safety-alarm");
        assertThat(EventState.of(10).isKnown()).isFalse();
        assertThat(EventType.byName("change-of-value")).contains(EventType.CHANGE_OF_VALUE);
        assertThat(EventType.of(70).isProprietary()).isTrue();
        assertThatThrownBy(() -> EventState.of(65536)).isInstanceOf(IllegalArgumentException.class);
        assertThat(NotifyType.of(2)).isEqualTo(NotifyType.ACK_NOTIFICATION);
        assertThatThrownBy(() -> NotifyType.of(3)).isInstanceOf(IllegalArgumentException.class);
        assertThat(EventTransitions.of(new BACnetValue.BitString(true))).isEqualTo(
                new EventTransitions(true, false, false));
    }

    @Test
    void eventNotificationEncoding() {
        AlarmEventCodec.EventNotificationData n = new AlarmEventCodec.EventNotificationData(1, DEV9, AV2,
                new TimeStamp.OfSequenceNumber(3), 5, 100, EventType.CHANGE_OF_STATE, null, NotifyType.EVENT, null,
                null, EventState.OFFNORMAL, null);
        // [0] 1, [1] device 9, [2] AV2, [3] { [1] 3 }, [4] 5, [5] 100, [6] 1, [8] 1, [11] 2.
        assertThat(Hex.hex(AlarmEventCodec.encodeEventNotification(n, 128))).isEqualTo("0901" + "1c02000009"
                + "2c00800002" + "3e" + "1903" + "3f" + "4905" + "5964" + "6901" + "8901" + "b902");
    }

    @Test
    void eventNotificationRoundTrip() throws DecodeException {
        AlarmEventCodec.EventNotificationData full = fullNotification();
        byte[] b = AlarmEventCodec.encodeEventNotification(full, 256);
        assertThat(AlarmEventCodec.decodeEventNotification(b, LIMITS)).isEqualTo(full);
        onlyDecodeExceptions(b, x -> AlarmEventCodec.decodeEventNotification(x, LIMITS));

        for (TimeStamp ts : List.<TimeStamp>of(new TimeStamp.OfTime(TIME), new TimeStamp.OfSequenceNumber(0))) {
            AlarmEventCodec.EventNotificationData minimal = new AlarmEventCodec.EventNotificationData(0, DEV9, AV2,
                    ts, 0, 0, EventType.of(700), null, NotifyType.ACK_NOTIFICATION, null, null, EventState.of(300),
                    null);
            byte[] m = AlarmEventCodec.encodeEventNotification(minimal, 128);
            assertThat(AlarmEventCodec.decodeEventNotification(m, LIMITS)).isEqualTo(minimal);
        }
        // An empty event-values is kept apart from an absent one.
        AlarmEventCodec.EventNotificationData empty = new AlarmEventCodec.EventNotificationData(0, DEV9, AV2,
                new TimeStamp.OfSequenceNumber(0), 0, 0, EventType.CHANGE_OF_STATE, null, NotifyType.EVENT, false,
                EventState.NORMAL, EventState.OFFNORMAL, List.of());
        assertThat(AlarmEventCodec.decodeEventNotification(
                AlarmEventCodec.encodeEventNotification(empty, 128), LIMITS).eventValues()).isEmpty();
    }

    @Test
    void eventNotificationDecoderIsStrict() {
        String head = "0901" + "1c02000009" + "2c00800002" + "3e" + "1903" + "3f" + "4905";
        String tail = "6901" + "8901" + "b902";
        ServiceRoundTripTest.Decoder d = x -> AlarmEventCodec.decodeEventNotification(x, LIMITS);
        // priority 256 does not fit Unsigned8.
        assertThat(reason(d, Hex.bytes(head + "5a0100" + tail))).isEqualTo(RejectReason.PARAMETER_OUT_OF_RANGE);
        // notify-type 3 does not exist.
        assertThat(reason(d, Hex.bytes(head + "5964" + "6901" + "8903" + "b902")))
                .isEqualTo(RejectReason.PARAMETER_OUT_OF_RANGE);
        // process-identifier above unsigned32.
        assertThat(reason(d, Hex.bytes("0d050100000000" + "1c02000009" + "2c00800002" + "3e" + "1903" + "3f" + "4905"
                + "5964" + tail))).isEqualTo(RejectReason.PARAMETER_OUT_OF_RANGE);
        // The initiating device must be a Device object.
        assertThat(reason(d, Hex.bytes("0901" + "1c00800002" + "2c00800002" + "3e" + "1903" + "3f" + "4905" + "5964"
                + tail))).isEqualTo(RejectReason.PARAMETER_OUT_OF_RANGE);
        // to-state missing.
        assertThat(reason(d, Hex.bytes(head + "5964" + "6901" + "8901")))
                .isEqualTo(RejectReason.MISSING_REQUIRED_PARAMETER);
        // trailing data.
        assertThat(reason(d, Hex.bytes(head + "5964" + tail + "00"))).isEqualTo(RejectReason.TOO_MANY_ARGUMENTS);
        // time stamp not enclosed in [3].
        assertThat(reason(d, Hex.bytes("0901" + "1c02000009" + "2c00800002" + "1903" + "4905" + "5964" + tail)))
                .isEqualTo(RejectReason.INVALID_TAG);
    }

    @Test
    void eventValuesAreBounded() {
        byte[] b = AlarmEventCodec.encodeEventNotification(fullNotification(), 256);
        assertThat(reason(x -> AlarmEventCodec.decodeEventNotification(x, new DecodeLimits(2, 10_000)), b))
                .isEqualTo(RejectReason.BUFFER_OVERFLOW);
        assertThat(reason(x -> AlarmEventCodec.decodeEventNotification(x, new DecodeLimits(32, 3)), b))
                .isEqualTo(RejectReason.BUFFER_OVERFLOW);
    }

    @Test
    void getEventInformationAndAlarmSummaryRequests() throws DecodeException {
        // packet-corpus/OM-005 (bacnet-stack, bacnet4j): an empty request, then a page after analog-value 2.
        assertThat(AlarmEventCodec.decodeGetEventInformation(new byte[0], LIMITS)).isNull();
        assertThat(AlarmEventCodec.decodeGetEventInformation(Hex.bytes("0c00800002"), LIMITS)).isEqualTo(AV2);
        assertThat(reason(b -> AlarmEventCodec.decodeGetEventInformation(b, LIMITS), Hex.bytes("0c0080000200")))
                .isEqualTo(RejectReason.TOO_MANY_ARGUMENTS);
        assertThat(reason(b -> AlarmEventCodec.decodeGetEventInformation(b, LIMITS), Hex.bytes("c400800002")))
                .isEqualTo(RejectReason.TOO_MANY_ARGUMENTS);
        onlyDecodeExceptions(Hex.bytes("0c00800002"), b -> AlarmEventCodec.decodeGetEventInformation(b, LIMITS));

        AlarmEventCodec.decodeGetAlarmSummary(new byte[0], LIMITS);
        assertThat(reason(b -> {
            AlarmEventCodec.decodeGetAlarmSummary(b, LIMITS);
            return null;
        }, Hex.bytes("00"))).isEqualTo(RejectReason.TOO_MANY_ARGUMENTS);
    }

    @Test
    void getEnrollmentSummaryRoundTripsEveryFilter() throws DecodeException {
        EnrollmentFilter full = EnrollmentFilter.all()
                .withAcknowledgment(EnrollmentFilter.Acknowledgment.NOT_ACKED)
                .withRecipient(new EnrollmentFilter.RecipientProcess(new EnrollmentFilter.Recipient.Device(DEV),
                        4_294_967_295L))
                .withEventState(EnrollmentFilter.EventStateFilter.ACTIVE)
                .withEventType(EventType.OUT_OF_RANGE)
                .withPriority(new EnrollmentFilter.PriorityRange(0, 255))
                .withNotificationClass(4_294_967_295L);
        EnrollmentFilter byAddress = EnrollmentFilter.all().withRecipient(new EnrollmentFilter.RecipientProcess(
                new EnrollmentFilter.Recipient.Address(65535, new BACnetValue.OctetString(Hex.bytes("0a"))), 1));
        for (EnrollmentFilter f : List.of(EnrollmentFilter.all(), full, byAddress)) {
            byte[] request = AlarmEventCodec.encodeGetEnrollmentSummary(f, 64);
            assertThat(AlarmEventCodec.decodeGetEnrollmentSummary(request, LIMITS)).isEqualTo(f);
            onlyDecodeExceptions(request, b -> AlarmEventCodec.decodeGetEnrollmentSummary(b, LIMITS));
        }
    }

    @Test
    void getEnrollmentSummaryRangeChecksBeforeTheFilterTypes() {
        ServiceRoundTripTest.Decoder decode = b -> AlarmEventCodec.decodeGetEnrollmentSummary(b, LIMITS);
        // acknowledgment filter 3; event-state filter 5; a recipient that is not a device; network 70000;
        // priorities min > max and max 256; notification class above unsigned32.
        assertThat(reason(decode, Hex.bytes("0903"))).isEqualTo(RejectReason.PARAMETER_OUT_OF_RANGE);
        assertThat(reason(decode, Hex.bytes("09002905"))).isEqualTo(RejectReason.PARAMETER_OUT_OF_RANGE);
        assertThat(reason(decode, Hex.bytes("09001e0e0c008000020f19091f")))
                .isEqualTo(RejectReason.PARAMETER_OUT_OF_RANGE);
        assertThat(reason(decode, Hex.bytes("09001e0e1e23011170610a1f0f19011f")))
                .isEqualTo(RejectReason.PARAMETER_OUT_OF_RANGE);
        assertThat(reason(decode, Hex.bytes("09004e090519044f"))).isEqualTo(RejectReason.PARAMETER_OUT_OF_RANGE);
        assertThat(reason(decode, Hex.bytes("09004e09001a01004f"))).isEqualTo(RejectReason.PARAMETER_OUT_OF_RANGE);
        assertThat(reason(decode, Hex.bytes("09005d050100000000"))).isEqualTo(RejectReason.PARAMETER_OUT_OF_RANGE);
        // A recipient choice other than device or address; trailing data; nothing at all.
        assertThat(reason(decode, Hex.bytes("09001e0e29010f19011f"))).isEqualTo(RejectReason.INVALID_TAG);
        assertThat(reason(decode, Hex.bytes("090000"))).isEqualTo(RejectReason.TOO_MANY_ARGUMENTS);
        assertThat(reason(decode, new byte[0])).isEqualTo(RejectReason.MISSING_REQUIRED_PARAMETER);
    }

    @Test
    void acknowledgeAlarmRoundTrips() throws DecodeException {
        byte[] dateTime = AlarmEventCodec.encodeAcknowledgeAlarm(4_294_967_295L, AV2, EventState.HIGH_LIMIT,
                new TimeStamp.OfDateTime(DATE, TIME), BACnetValue.CharacterString.of("op"),
                new TimeStamp.OfTime(TIME), 128);
        assertThat(AlarmEventCodec.decodeAcknowledgeAlarm(dateTime, LIMITS)).isEqualTo(
                new AlarmEventCodec.AcknowledgeAlarmRequest(4_294_967_295L, AV2, EventState.HIGH_LIMIT,
                        new TimeStamp.OfDateTime(DATE, TIME), BACnetValue.CharacterString.of("op"),
                        new TimeStamp.OfTime(TIME)));
        byte[] sequence = Hex.bytes("09071c0080000229023e1a012c3f49005e19015f");
        assertThat(AlarmEventCodec.decodeAcknowledgeAlarm(sequence, LIMITS)).isEqualTo(
                new AlarmEventCodec.AcknowledgeAlarmRequest(7, AV2, EventState.OFFNORMAL,
                        new TimeStamp.OfSequenceNumber(300), BACnetValue.CharacterString.of(""),
                        new TimeStamp.OfSequenceNumber(1)));
        onlyDecodeExceptions(dateTime, b -> AlarmEventCodec.decodeAcknowledgeAlarm(b, LIMITS));
        onlyDecodeExceptions(sequence, b -> AlarmEventCodec.decodeAcknowledgeAlarm(b, LIMITS));
    }

    @Test
    void acknowledgeAlarmRefusesOutOfRangeValues() {
        ServiceRoundTripTest.Decoder decode = b -> AlarmEventCodec.decodeAcknowledgeAlarm(b, LIMITS);
        // process identifier above unsigned32; event state 70000; sequence number 70000; trailing data.
        assertThat(reason(decode, Hex.bytes("0d0501000000001c0080000229023e1a012c3f49005e19015f")))
                .isEqualTo(RejectReason.PARAMETER_OUT_OF_RANGE);
        assertThat(reason(decode, Hex.bytes("09071c008000022b0111703e1a012c3f49005e19015f")))
                .isEqualTo(RejectReason.PARAMETER_OUT_OF_RANGE);
        assertThat(reason(decode, Hex.bytes("09071c0080000229023e1b0111703f49005e19015f")))
                .isEqualTo(RejectReason.PARAMETER_OUT_OF_RANGE);
        assertThat(reason(decode, Hex.bytes("09071c0080000229023e1a012c3f49005e19015f00")))
                .isEqualTo(RejectReason.TOO_MANY_ARGUMENTS);
        assertThat(reason(decode, Hex.bytes("09071c0080000229023e1a012c3f")))
                .isEqualTo(RejectReason.MISSING_REQUIRED_PARAMETER);
    }
}
