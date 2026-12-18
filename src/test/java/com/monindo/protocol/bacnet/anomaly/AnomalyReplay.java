package com.monindo.protocol.bacnet.anomaly;

import com.monindo.protocol.bacnet.RejectReason;
import com.monindo.protocol.bacnet.apdu.AlarmEventCodec;
import com.monindo.protocol.bacnet.apdu.Apdu;
import com.monindo.protocol.bacnet.apdu.ApduCodec;
import com.monindo.protocol.bacnet.apdu.CovCodec;
import com.monindo.protocol.bacnet.apdu.DeviceManagementCodec;
import com.monindo.protocol.bacnet.apdu.DiscoveryCodec;
import com.monindo.protocol.bacnet.apdu.ErrorCodec;
import com.monindo.protocol.bacnet.apdu.FileCodec;
import com.monindo.protocol.bacnet.apdu.ObjectManagementCodec;
import com.monindo.protocol.bacnet.apdu.PropertyCodec;
import com.monindo.protocol.bacnet.apdu.RangeCodec;
import com.monindo.protocol.bacnet.apdu.ServiceChoice;
import com.monindo.protocol.bacnet.apdu.ServiceCodec;
import com.monindo.protocol.bacnet.apdu.WriteGroupCodec;
import com.monindo.protocol.bacnet.codec.ByteReader;
import com.monindo.protocol.bacnet.codec.DecodeException;
import com.monindo.protocol.bacnet.codec.DecodeLimits;
import com.monindo.protocol.bacnet.network.Npdu;
import com.monindo.protocol.bacnet.network.NpduCodec;
import com.monindo.protocol.bacnet.transport.Bvlc;
import com.monindo.protocol.bacnet.transport.Bvlc6;
import com.monindo.protocol.bacnet.transport.Bvlc6Codec;
import com.monindo.protocol.bacnet.transport.BvlcCodec;
import com.monindo.protocol.bacnet.type.AuditLogQueryAck;
import com.monindo.protocol.bacnet.type.AuditLogQueryRequest;
import com.monindo.protocol.bacnet.type.AuditNotificationRequest;
import com.monindo.protocol.bacnet.type.AuthRequest;
import com.monindo.protocol.bacnet.type.AuthResponse;
import com.monindo.protocol.bacnet.type.COVNotificationMultipleRequest;
import com.monindo.protocol.bacnet.type.LifeSafetyOperationRequest;
import com.monindo.protocol.bacnet.type.ListElementRequest;
import com.monindo.protocol.bacnet.type.PrivateTransfer;
import com.monindo.protocol.bacnet.type.SubscribeCOVPropertyMultipleRequest;
import com.monindo.protocol.bacnet.type.TextMessage;
import com.monindo.protocol.bacnet.type.WhoAmIRequest;
import com.monindo.protocol.bacnet.type.YouAreRequest;
import java.util.Locale;

/**
 * Replays one frame of an {@link AnomalyReport} through the library's decoders, in the order of the receive path:
 * BVLC (or BVLC for IPv6), NPDU, APDU, then the service parameters with the decoder that the client or the server
 * uses for that PDU type and service.
 *
 * <p>The replay covers decoding only. It does not run the transaction state machine, the policies of the server or
 * the datatype checks of the client: test those with the frame's octets in the repository that owns the behaviour.
 * The decode limits come from the report's settings {@code decodeMaxDepth} and {@code decodeMaxValues} when present.
 * A segmented PDU is decoded up to its APDU header, as the library does before reassembly.
 */
public final class AnomalyReplay {

    /** What the library does with the frame. {@link #stage()} is where decoding ended. */
    public sealed interface Outcome {

        String stage();

        /** Decoded; {@code stage} is the deepest stage reached. */
        record Decoded(String stage, String summary) implements Outcome {
        }

        /** Refused with a {@link DecodeException}: the library drops the frame or answers with a Reject. */
        record Refused(String stage, RejectReason reason, String message) implements Outcome {
        }

        /** An unchecked exception escaped a decoder: always a library bug. */
        record Crashed(String stage, RuntimeException error) implements Outcome {
        }
    }

    private AnomalyReplay() {
    }

    /** Replays the frame the report's event is about. */
    public static Outcome replay(AnomalyReport report) {
        return replay(report, report.event().frame());
    }

    /** Replays one frame of the report. */
    public static Outcome replay(AnomalyReport report, int index) {
        AnomalyReport.Frame frame = report.frames().get(index);
        Context context = new Context(limits(report), Boolean.TRUE.equals(
                report.settings().get("acceptNonStandardWriteGroup")));
        Replayer r = new Replayer(context);
        try {
            String summary = switch (frame.layer()) {
                case "bvlc" -> r.bvlc(frame.octets());
                case "bvlc6" -> r.bvlc6(frame.octets());
                case "npdu" -> r.npdu(frame.octets(), 0, frame.octets().length);
                case "apdu" -> r.apdu(new ByteReader(frame.octets(), 0, frame.octets().length));
                case "service" -> r.serviceOnly(report.event(), frame.octets());
                default -> throw new IllegalArgumentException("layer " + frame.layer());
            };
            return new Outcome.Decoded(r.stage, summary);
        } catch (DecodeException e) {
            return new Outcome.Refused(r.stage, e.rejectReason(), e.getMessage());
        } catch (RuntimeException e) {
            return new Outcome.Crashed(r.stage, e);
        }
    }

    /** One line for a test message or a triage note. */
    public static String describe(Outcome outcome) {
        return switch (outcome) {
            case Outcome.Decoded d -> "decoded (deepest stage: " + d.stage() + "): " + d.summary();
            case Outcome.Refused f -> "refused at stage " + f.stage() + ", reject reason " + f.reason().name()
                    + ": " + f.message();
            case Outcome.Crashed c -> "unchecked exception at stage " + c.stage() + ": " + c.error();
        };
    }

    /** Whether the outcome is the one the fixture expects. A crash never matches. */
    public static boolean matches(AnomalyReport.Expected expected, Outcome outcome) {
        return switch (outcome) {
            case Outcome.Decoded d -> expected.outcome().equals("decoded")
                    && expected.stage().map(d.stage()::equals).orElse(true);
            case Outcome.Refused f -> expected.outcome().equals("refused")
                    && expected.stage().map(f.stage()::equals).orElse(true)
                    && expected.reject().map(f.reason().name()::equals).orElse(true);
            case Outcome.Crashed c -> false;
        };
    }

    private static DecodeLimits limits(AnomalyReport report) {
        DecodeLimits d = DecodeLimits.DEFAULT;
        Object depth = report.settings().get("decodeMaxDepth");
        Object values = report.settings().get("decodeMaxValues");
        int maxDepth = depth instanceof Long n && n >= 1 && n <= 1024 ? n.intValue() : d.maxDepth();
        int maxValues = values instanceof Long n && n >= 1 && n <= 1_000_000 ? n.intValue() : d.maxValues();
        return new DecodeLimits(maxDepth, maxValues);
    }

    private record Context(DecodeLimits limits, boolean acceptNonStandardWriteGroup) {
    }

    /** Walks the layers; {@link #stage} names the layer being decoded when a decoder fails. */
    private static final class Replayer {

        private final Context context;
        private String stage = "bvlc";

        Replayer(Context context) {
            this.context = context;
        }

        String bvlc(byte[] datagram) throws DecodeException {
            stage = "bvlc";
            Bvlc b = BvlcCodec.decode(datagram, datagram.length);
            String head = String.format(Locale.ROOT, "bvlc 0x%02x", b.function());
            if (!b.carriesNpdu()) {
                return head;
            }
            return head + " / " + npdu(datagram, b.npduOffset(), b.npduLength());
        }

        String bvlc6(byte[] datagram) throws DecodeException {
            stage = "bvlc";
            Bvlc6 b = Bvlc6Codec.decode(datagram, datagram.length);
            String head = String.format(Locale.ROOT, "bvlc6 0x%02x", b.function());
            if (!b.carriesNpdu()) {
                return head;
            }
            return head + " / " + npdu(datagram, b.npduOffset(), b.npduLength());
        }

        String npdu(byte[] octets, int offset, int length) throws DecodeException {
            stage = "npdu";
            ByteReader r = new ByteReader(octets, offset, length);
            Npdu npdu = NpduCodec.decode(r);
            if (npdu.isNetworkMessage()) {
                return String.format(Locale.ROOT, "network message 0x%02x (contents not replayed)",
                        npdu.messageType());
            }
            return apdu(r);
        }

        String apdu(ByteReader r) throws DecodeException {
            stage = "apdu";
            Apdu apdu = ApduCodec.decode(r);
            return switch (apdu) {
                case Apdu.ConfirmedRequest c -> c.segmented()
                        ? segmented("confirmed-request", ServiceChoice.confirmedName(c.serviceChoice()))
                        : service("confirmed-request", c.serviceChoice(), c.parameters());
                case Apdu.UnconfirmedRequest u -> service("unconfirmed-request", u.serviceChoice(), u.parameters());
                case Apdu.SimpleAck a -> "simple-ack " + ServiceChoice.confirmedName(a.serviceChoice());
                case Apdu.ComplexAck a -> a.segmented()
                        ? segmented("complex-ack", ServiceChoice.confirmedName(a.serviceChoice()))
                        : service("complex-ack", a.serviceChoice(), a.parameters());
                case Apdu.SegmentAck a -> "segment-ack";
                case Apdu.Error e -> service("error", e.serviceChoice(), e.parameters());
                case Apdu.Reject j -> "reject " + RejectReason.of(j.reason()).name();
                case Apdu.Abort a -> "abort " + a.reason();
            };
        }

        /** {@link AnomalyReport#parse} checked that the event names a PDU type with parameters and a service. */
        String serviceOnly(AnomalyReport.Event e, byte[] parameters) throws DecodeException {
            String pduType = e.pduType().orElseThrow();
            int choice = choice(e.service().orElseThrow(), !pduType.equals("unconfirmed-request"));
            return service(pduType, choice, parameters);
        }

        private String segmented(String pduType, String service) {
            return pduType + " " + service + ": segmented, parameters not replayed before reassembly";
        }

        private String service(String pduType, int choice, byte[] p) throws DecodeException {
            String name = pduType.equals("unconfirmed-request") ? ServiceChoice.unconfirmedName(choice)
                    : ServiceChoice.confirmedName(choice);
            stage = "service";
            boolean decoded = switch (pduType) {
                case "confirmed-request" -> confirmedRequest(choice, p);
                case "unconfirmed-request" -> unconfirmedRequest(choice, p);
                case "complex-ack" -> complexAck(choice, p);
                case "error" -> {
                    ErrorCodec.decodeError(choice, p, context.limits());
                    yield true;
                }
                default -> throw new IllegalArgumentException("no parameters in a " + pduType);
            };
            if (!decoded) {
                stage = "apdu";
                return pduType + " " + name + ": the library has no decoder for these parameters";
            }
            return pduType + " " + name;
        }

        private boolean confirmedRequest(int choice, byte[] p) throws DecodeException {
            DecodeLimits l = context.limits();
            switch (choice) {
                case ServiceChoice.ACKNOWLEDGE_ALARM -> AlarmEventCodec.decodeAcknowledgeAlarm(p, l);
                case ServiceChoice.CONFIRMED_COV_NOTIFICATION -> CovCodec.decodeCovNotification(p, l);
                case ServiceChoice.CONFIRMED_EVENT_NOTIFICATION -> AlarmEventCodec.decodeEventNotification(p, l);
                case ServiceChoice.GET_ALARM_SUMMARY -> AlarmEventCodec.decodeGetAlarmSummary(p, l);
                case ServiceChoice.GET_ENROLLMENT_SUMMARY -> AlarmEventCodec.decodeGetEnrollmentSummary(p, l);
                case ServiceChoice.SUBSCRIBE_COV -> CovCodec.decodeSubscribeCov(p, l);
                case ServiceChoice.ATOMIC_READ_FILE -> FileCodec.decodeAtomicReadFile(p, l);
                case ServiceChoice.ATOMIC_WRITE_FILE -> FileCodec.decodeAtomicWriteFile(p, l);
                case ServiceChoice.ADD_LIST_ELEMENT, ServiceChoice.REMOVE_LIST_ELEMENT ->
                        ServiceCodec.decode(ListElementRequest.TYPE, p, l);
                case ServiceChoice.CREATE_OBJECT -> ObjectManagementCodec.decodeCreateObject(p, l);
                case ServiceChoice.DELETE_OBJECT -> ObjectManagementCodec.decodeDeleteObject(p, l);
                case ServiceChoice.READ_PROPERTY -> PropertyCodec.decodeReadProperty(p, l);
                case ServiceChoice.READ_PROPERTY_MULTIPLE -> PropertyCodec.decodeReadPropertyMultiple(p, l);
                case ServiceChoice.WRITE_PROPERTY -> PropertyCodec.decodeWriteProperty(p, l);
                case ServiceChoice.WRITE_PROPERTY_MULTIPLE -> PropertyCodec.decodeWritePropertyMultiple(p, l);
                case ServiceChoice.DEVICE_COMMUNICATION_CONTROL ->
                        DeviceManagementCodec.decodeDeviceCommunicationControl(p, l);
                case ServiceChoice.CONFIRMED_PRIVATE_TRANSFER -> ServiceCodec.decode(PrivateTransfer.TYPE, p, l);
                case ServiceChoice.CONFIRMED_TEXT_MESSAGE -> ServiceCodec.decode(TextMessage.TYPE, p, l);
                case ServiceChoice.REINITIALIZE_DEVICE -> DeviceManagementCodec.decodeReinitializeDevice(p, l);
                case ServiceChoice.READ_RANGE -> RangeCodec.decodeReadRange(p, l);
                case ServiceChoice.LIFE_SAFETY_OPERATION -> ServiceCodec.decode(LifeSafetyOperationRequest.TYPE, p, l);
                case ServiceChoice.SUBSCRIBE_COV_PROPERTY -> CovCodec.decodeSubscribeCovProperty(p, l);
                case ServiceChoice.GET_EVENT_INFORMATION -> AlarmEventCodec.decodeGetEventInformation(p, l);
                case ServiceChoice.SUBSCRIBE_COV_PROPERTY_MULTIPLE ->
                        ServiceCodec.decode(SubscribeCOVPropertyMultipleRequest.TYPE, p, l);
                case ServiceChoice.CONFIRMED_COV_NOTIFICATION_MULTIPLE ->
                        ServiceCodec.decode(COVNotificationMultipleRequest.TYPE, p, l);
                case ServiceChoice.CONFIRMED_AUDIT_NOTIFICATION ->
                        ServiceCodec.decode(AuditNotificationRequest.TYPE, p, l);
                case ServiceChoice.AUDIT_LOG_QUERY -> ServiceCodec.decode(AuditLogQueryRequest.TYPE, p, l);
                case ServiceChoice.AUTH_REQUEST -> ServiceCodec.decode(AuthRequest.TYPE, p, l);
                default -> {
                    return false;
                }
            }
            return true;
        }

        private boolean unconfirmedRequest(int choice, byte[] p) throws DecodeException {
            DecodeLimits l = context.limits();
            switch (choice) {
                case ServiceChoice.I_AM -> DiscoveryCodec.decodeIAm(p, l);
                case ServiceChoice.I_HAVE -> DiscoveryCodec.decodeIHave(p, l);
                case ServiceChoice.UNCONFIRMED_COV_NOTIFICATION -> CovCodec.decodeCovNotification(p, l);
                case ServiceChoice.UNCONFIRMED_EVENT_NOTIFICATION -> AlarmEventCodec.decodeEventNotification(p, l);
                case ServiceChoice.UNCONFIRMED_PRIVATE_TRANSFER -> ServiceCodec.decode(PrivateTransfer.TYPE, p, l);
                case ServiceChoice.UNCONFIRMED_TEXT_MESSAGE -> ServiceCodec.decode(TextMessage.TYPE, p, l);
                case ServiceChoice.TIME_SYNCHRONIZATION, ServiceChoice.UTC_TIME_SYNCHRONIZATION ->
                        DeviceManagementCodec.decodeTimeSynchronization(p, l);
                case ServiceChoice.WHO_HAS -> DiscoveryCodec.decodeWhoHas(p, l);
                case ServiceChoice.WHO_IS -> DiscoveryCodec.decodeWhoIs(p, l);
                case ServiceChoice.WRITE_GROUP -> WriteGroupCodec.decode(p, context.acceptNonStandardWriteGroup(), l);
                case ServiceChoice.UNCONFIRMED_COV_NOTIFICATION_MULTIPLE ->
                        ServiceCodec.decode(COVNotificationMultipleRequest.TYPE, p, l);
                case ServiceChoice.UNCONFIRMED_AUDIT_NOTIFICATION ->
                        ServiceCodec.decode(AuditNotificationRequest.TYPE, p, l);
                case ServiceChoice.WHO_AM_I -> ServiceCodec.decode(WhoAmIRequest.TYPE, p, l);
                case ServiceChoice.YOU_ARE -> ServiceCodec.decode(YouAreRequest.TYPE, p, l);
                default -> {
                    return false;
                }
            }
            return true;
        }

        private boolean complexAck(int choice, byte[] p) throws DecodeException {
            DecodeLimits l = context.limits();
            switch (choice) {
                case ServiceChoice.READ_PROPERTY -> PropertyCodec.decodeReadPropertyAck(p, l);
                case ServiceChoice.READ_PROPERTY_MULTIPLE -> PropertyCodec.decodeReadPropertyMultipleAck(p, l);
                case ServiceChoice.READ_RANGE -> RangeCodec.decodeReadRangeAck(p, l);
                case ServiceChoice.ATOMIC_READ_FILE -> {
                    // endOfFile BOOLEAN, then the access method: [1] opening tag (0x1E) for record access
                    if (p.length > 1 && (p[1] & 0xFF) == 0x1E) {
                        FileCodec.decodeAtomicReadFileRecordAck(p, l);
                    } else {
                        FileCodec.decodeAtomicReadFileStreamAck(p, l);
                    }
                }
                // fileStartPosition [0] for stream access, fileStartRecord [1] for record access
                case ServiceChoice.ATOMIC_WRITE_FILE ->
                        FileCodec.decodeAtomicWriteFileAck(p, p.length == 0 || (p[0] & 0xF0) == 0x00, l);
                case ServiceChoice.CREATE_OBJECT -> ObjectManagementCodec.decodeCreateObjectAck(p, l);
                case ServiceChoice.GET_EVENT_INFORMATION -> AlarmEventCodec.decodeGetEventInformationAck(p, l);
                case ServiceChoice.GET_ALARM_SUMMARY -> AlarmEventCodec.decodeGetAlarmSummaryAck(p, l);
                case ServiceChoice.GET_ENROLLMENT_SUMMARY -> AlarmEventCodec.decodeGetEnrollmentSummaryAck(p, l);
                case ServiceChoice.CONFIRMED_PRIVATE_TRANSFER -> ServiceCodec.decode(PrivateTransfer.TYPE, p, l);
                case ServiceChoice.AUDIT_LOG_QUERY -> ServiceCodec.decode(AuditLogQueryAck.TYPE, p, l);
                case ServiceChoice.AUTH_REQUEST -> ServiceCodec.decode(AuthResponse.TYPE, p, l);
                default -> {
                    return false;
                }
            }
            return true;
        }
    }

    /** The number of a service from its registry name, as {@link ServiceChoice} names it. */
    static int choice(String name, boolean confirmed) {
        for (int i = 0; i < 256; i++) {
            String n = confirmed ? ServiceChoice.confirmedName(i) : ServiceChoice.unconfirmedName(i);
            if (n.equals(name)) {
                return i;
            }
        }
        throw new IllegalArgumentException("unknown " + (confirmed ? "confirmed" : "unconfirmed") + " service "
                + name);
    }
}
