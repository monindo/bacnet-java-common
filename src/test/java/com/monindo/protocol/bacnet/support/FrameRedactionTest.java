package com.monindo.protocol.bacnet.support;

import static org.assertj.core.api.Assertions.assertThat;

import com.monindo.protocol.bacnet.BACnetAddress;
import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.EventState;
import com.monindo.protocol.bacnet.EventType;
import com.monindo.protocol.bacnet.NotifyType;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.ObjectType;
import com.monindo.protocol.bacnet.TimeStamp;
import com.monindo.protocol.bacnet.apdu.AlarmEventCodec;
import com.monindo.protocol.bacnet.apdu.DeviceManagementCodec;
import com.monindo.protocol.bacnet.apdu.ServiceChoice;
import com.monindo.protocol.bacnet.codec.DecodeLimits;
import com.monindo.protocol.bacnet.kb.Hex;
import com.monindo.protocol.bacnet.kb.Requirement;
import com.monindo.protocol.bacnet.support.FrameRedaction.Layer;
import com.monindo.protocol.bacnet.support.FrameRedaction.Redacted;
import com.monindo.protocol.bacnet.support.FrameRedaction.Redaction;
import com.monindo.protocol.bacnet.support.FrameRedaction.ServicePdu;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Random;
import org.junit.jupiter.api.Test;

/** What an anomaly report removes from a frame. */
@Requirement("SEC-ERR-003")
class FrameRedactionTest {

    private static final String SECRET = HexFormatted.of("secret");
    private static final ObjectIdentifier AV2 = ObjectIdentifier.of(ObjectType.ANALOG_VALUE, 2);
    private static final BACnetValue.Date DATE = new BACnetValue.Date(2026, 12, 5, 6);
    private static final BACnetValue.Time TIME = new BACnetValue.Time(10, 20, 30, 40);

    @Test
    void theDeviceCommunicationControlPasswordIsReplacedAndTheRequestStillDecodes() throws Exception {
        // confirmed request DCC: [1] disable, [2] password "secret" (character set 0)
        String apdu = "00050111" + "1901" + "2d0700" + SECRET;
        Redacted r = redact(bvlc("0104" + apdu), Layer.BVLC);
        assertThat(Hex.hex(r.octets())).doesNotContain(SECRET).endsWith("2d0700" + "78".repeat(6));
        assertThat(r.redactions()).containsExactly(new Redaction(15, 6, "password"));
        byte[] params = Arrays.copyOfRange(r.octets(), 10, r.octets().length);
        assertThat(DeviceManagementCodec.decodeDeviceCommunicationControl(params, DecodeLimits.DEFAULT)).isNotNull();
    }

    @Test
    void theReinitializeDevicePasswordIsReplaced() {
        String apdu = "00050114" + "0900" + "1d0700" + SECRET;
        Redacted r = redact(bvlc("0104" + apdu), Layer.BVLC);
        assertThat(Hex.hex(r.octets())).doesNotContain(SECRET);
        assertThat(r.redactions()).extracting(Redaction::why).containsExactly("password");
    }

    @Test
    void aPasswordRequestThatCannotBeFollowedIsBlankedToTheEnd() {
        // an application tag that claims to open: the walk stops, and the password may follow
        Redacted bad = redact(bvlc("0104" + "00050111" + "1901" + "26" + SECRET), Layer.BVLC);
        assertThat(Hex.hex(bad.octets())).doesNotContain(SECRET).endsWith("00".repeat(7));
        assertThat(bad.redactions()).containsExactly(new Redaction(12, 7, "password"));
        // a password longer than the frame
        Redacted cut = redact(bvlc("0104" + "00050111" + "1901" + "2d0900" + SECRET), Layer.BVLC);
        assertThat(Hex.hex(cut.octets())).doesNotContain(SECRET);
        // a segmented request with a password: nothing of the parameters is shown
        Redacted segmented = redact(bvlc("0104" + "080501000411" + "1901" + "2d0700" + SECRET), Layer.BVLC);
        assertThat(Hex.hex(segmented.octets())).doesNotContain(SECRET);
        assertThat(segmented.redactions()).extracting(Redaction::why).containsExactly("password");
    }

    @Test
    void characterAndOctetStringContentsAreReplacedTheirHeadersKept() {
        // ReadProperty-ACK of object-name "Hall1", then an octet string
        String ack = "30010c" + "0c02000008" + "194d" + "3e" + "750600" + HexFormatted.of("Hall1") + "63aabbcc" + "3f";
        Redacted r = redact(bvlc("0100" + ack), Layer.BVLC);
        String hex = Hex.hex(r.octets());
        assertThat(hex).doesNotContain(HexFormatted.of("Hall1")).doesNotContain("aabbcc")
                .contains("750600" + "78".repeat(5) + "63000000");
        assertThat(r.redactions()).extracting(Redaction::why).containsExactly("character-string", "octet-string");
    }

    @Test
    void contextTaggedTextsOfKnownServicesAreReplaced() {
        // Who-Has by object name [3]
        Redacted whoHas = redact(bvlc("0100" + "1007" + "3d0500" + HexFormatted.of("Room")), Layer.BVLC);
        assertThat(Hex.hex(whoHas.octets())).doesNotContain(HexFormatted.of("Room"));
        // the context tags of ReadProperty hold numbers, not texts
        Redacted rp = redact(bvlc("0104" + "0005010c" + "0c02000008" + "1955" + "2903"), Layer.BVLC);
        assertThat(rp.redactions()).isEmpty();
    }

    @Test
    void theSourceOfAnAlarmAcknowledgementIsReplaced() throws Exception {
        byte[] params = AlarmEventCodec.encodeAcknowledgeAlarm(7, AV2, EventState.HIGH_LIMIT,
                new TimeStamp.OfDateTime(DATE, TIME), BACnetValue.CharacterString.of("Operator Jones"),
                new TimeStamp.OfTime(TIME), 128);
        byte[] redacted = onlyTheTextIsReplaced(true, ServiceChoice.ACKNOWLEDGE_ALARM, params, "Operator Jones");
        AlarmEventCodec.AcknowledgeAlarmRequest request =
                AlarmEventCodec.decodeAcknowledgeAlarm(redacted, DecodeLimits.DEFAULT);
        assertThat(request.source().text()).isEqualTo("x".repeat(14));
        assertThat(request.timeStamp()).isEqualTo(new TimeStamp.OfDateTime(DATE, TIME));
    }

    @Test
    void theMessageTextOfAConfirmedEventNotificationIsReplacedItsEventTypeKept() throws Exception {
        eventNotificationTextIsReplaced(true, ServiceChoice.CONFIRMED_EVENT_NOTIFICATION);
    }

    @Test
    void theMessageTextOfAnUnconfirmedEventNotificationIsReplacedItsEventTypeKept() throws Exception {
        eventNotificationTextIsReplaced(false, ServiceChoice.UNCONFIRMED_EVENT_NOTIFICATION);
    }

    @Test
    void theMessageOfAConfirmedTextMessageIsReplaced() {
        // [0] source device 9, [2] priority normal, [3] message
        onlyTheTextIsReplaced(true, ServiceChoice.CONFIRMED_TEXT_MESSAGE,
                Hex.bytes("0c02000009" + "2900" + contextString(3, "Call the plant room")), "Call the plant room");
    }

    @Test
    void theMessageOfAnUnconfirmedTextMessageIsReplaced() {
        onlyTheTextIsReplaced(false, ServiceChoice.UNCONFIRMED_TEXT_MESSAGE,
                Hex.bytes("0c02000009" + "2900" + contextString(3, "Call the plant room")), "Call the plant room");
    }

    @Test
    void theRequestingSourceOfALifeSafetyOperationIsReplaced() {
        // [0] process 7, [1] requesting source, [2] request silence
        onlyTheTextIsReplaced(true, ServiceChoice.LIFE_SAFETY_OPERATION,
                Hex.bytes("0907" + contextString(1, "Fire panel 2") + "2901"), "Fire panel 2");
    }

    @Test
    void auditAndAuthenticationParametersAreBlankedWhole() {
        Redacted audit = redact(bvlc("0100" + "100c" + "0e1c02000001" + "0f"), Layer.BVLC);
        assertThat(audit.redactions()).containsExactly(new Redaction(8, 7, "service-data"));
        Redacted auth = redact(bvlc("0104" + "00050122" + "0a1234"), Layer.BVLC);
        assertThat(auth.redactions()).containsExactly(new Redaction(10, 3, "key-material"));
    }

    @Test
    void addressesBecomeDocumentationAddressesTheSameForTheSameOriginal() throws Exception {
        FrameRedaction.Pseudonyms pseudonyms = new FrameRedaction.Pseudonyms();
        BACnetAddress peer = BACnetAddress.ip(new InetSocketAddress(InetAddress.getByName("10.1.2.3"), 47808));
        assertThat(pseudonyms.address(peer)).isEqualTo("192.0.2.10:47808");
        // Forwarded-NPDU from 10.1.2.3:47808, NPDU source network 5 with the same B/IP address, then Who-Is
        String npdu = "0108" + "0005" + "06" + "0a010203bac0" + "1008";
        byte[] frame = Hex.bytes("8104" + String.format("%04x", 10 + npdu.length() / 2) + "0a010203bac0" + npdu);
        Redacted r = FrameRedaction.redact(frame, frame.length, Layer.BVLC, pseudonyms);
        assertThat(Hex.hex(r.octets())).isEqualTo("8104" + String.format("%04x", frame.length) + "c000020abac0"
                + "0108" + "0005" + "06" + "c000020abac0" + "1008");
        assertThat(r.redactions()).containsExactly(new Redaction(4, 4, "address"), new Redaction(15, 4, "address"));
    }

    @Test
    void broadcastDistributionEntriesAreReplacedTheirMasksKept() {
        Redacted r = redact(Hex.bytes("81010018" + "0a000001bac0ffffffff" + "0a000002bac0ffffff00"), Layer.BVLC);
        assertThat(Hex.hex(r.octets())).isEqualTo("81010018" + "c000020abac0ffffffff" + "c000020bbac0ffffff00");
    }

    @Test
    void ipv6AddressesAreReplaced() {
        // Forwarded-NPDU: source virtual MAC, original source fe80::1 port 0xBAC0, then Who-Is
        String original = "fe80" + "00".repeat(13) + "01" + "bac0";
        byte[] frame = Hex.bytes("8208001d" + "000001" + original + "0100" + "1008");
        Redacted r = redact(frame, Layer.BVLC6);
        assertThat(Hex.hex(r.octets())).isEqualTo("8208001d" + "000001" + "20010db8" + "00".repeat(11) + "0a"
                + "bac0" + "0100" + "1008");
        assertThat(new FrameRedaction.Pseudonyms().address(BACnetAddress.ip(
                new InetSocketAddress("::1", 47808)))).isEqualTo("[2001:db8::a]:47808");
    }

    @Test
    void whatIsNotBACnetOrCarriesKeysIsBlanked() {
        assertThat(redact(Hex.bytes("4500010203040506"), Layer.BVLC).redactions())
                .containsExactly(new Redaction(4, 4, "service-data"));
        assertThat(redact(Hex.bytes("810c0008deadbeef"), Layer.BVLC).redactions())
                .containsExactly(new Redaction(4, 4, "key-material"));
        // network security message 0x0A
        assertThat(redact(bvlc("0180" + "0a" + "11223344"), Layer.BVLC).redactions())
                .containsExactly(new Redaction(7, 4, "key-material"));
        // a later segment of a segmented answer: the tags cannot be followed
        Redacted later = redact(bvlc("0100" + "380101040c" + "750400414243"), Layer.BVLC);
        assertThat(later.redactions()).containsExactly(new Redaction(11, 6, "service-data"));
    }

    @Test
    void theParametersOfOneServiceAloneAreRedactedByTheirService() {
        byte[] dcc = Hex.bytes("1901" + "2d0700" + SECRET);
        Redacted r = FrameRedaction.redactParameters(dcc, dcc.length, FrameRedaction.ServicePdu.CONFIRMED_REQUEST,
                17, new FrameRedaction.Pseudonyms());
        assertThat(Hex.hex(r.octets())).isEqualTo("1901" + "2d0700" + "78".repeat(6));
        assertThat(r.redactions()).containsExactly(new Redaction(5, 6, "password"));
        // an object name in a ReadProperty-ACK
        byte[] ack = Hex.bytes("0c02000008" + "194d" + "3e" + "750600" + HexFormatted.of("Hall1") + "3f");
        assertThat(FrameRedaction.redactParameters(ack, ack.length, FrameRedaction.ServicePdu.COMPLEX_ACK, 12,
                new FrameRedaction.Pseudonyms()).redactions()).extracting(Redaction::why)
                .containsExactly("character-string");
        // parameters without their service are not shown
        assertThat(redact(dcc, Layer.SERVICE).redactions()).containsExactly(new Redaction(0, 11, "service-data"));
    }

    @Test
    void anyInputKeepsItsLengthAndEveryRedactionStaysInside() {
        Random random = new Random(7);
        for (int i = 0; i < 20_000; i++) {
            byte[] data = new byte[random.nextInt(64)];
            random.nextBytes(data);
            if (data.length > 1 && random.nextBoolean()) {
                data[0] = (byte) (random.nextBoolean() ? 0x81 : 0x82);
            }
            Layer layer = Layer.values()[random.nextInt(Layer.values().length)];
            Redacted r = FrameRedaction.redact(data, data.length, layer, new FrameRedaction.Pseudonyms());
            assertThat(r.octets()).hasSize(data.length);
            for (Redaction x : r.redactions()) {
                assertThat(x.offset()).isBetween(0, data.length - 1);
                assertThat(x.offset() + x.length()).isLessThanOrEqualTo(data.length);
            }
        }
    }

    @Test
    void theCallersArrayIsNotChanged() {
        byte[] frame = bvlc("0104" + "00050111" + "1901" + "2d0700" + SECRET);
        byte[] before = frame.clone();
        redact(frame, Layer.BVLC);
        assertThat(frame).isEqualTo(before);
    }

    private static Redacted redact(byte[] frame, Layer layer) {
        return FrameRedaction.redact(frame, frame.length, layer, new FrameRedaction.Pseudonyms());
    }

    private static void eventNotificationTextIsReplaced(boolean confirmed, int service) throws Exception {
        // an event type of two octets: it stays as it is
        byte[] params = AlarmEventCodec.encodeEventNotification(new AlarmEventCodec.EventNotificationData(1,
                ObjectIdentifier.of(ObjectType.DEVICE, 9), AV2, new TimeStamp.OfSequenceNumber(42), 5, 100,
                EventType.of(500), BACnetValue.CharacterString.of("Boiler 3 high"), NotifyType.ALARM, true,
                EventState.NORMAL, EventState.HIGH_LIMIT, null), 256);
        byte[] redacted = onlyTheTextIsReplaced(confirmed, service, params, "Boiler 3 high");
        AlarmEventCodec.EventNotificationData n =
                AlarmEventCodec.decodeEventNotification(redacted, DecodeLimits.DEFAULT);
        assertThat(n.messageText().text()).isEqualTo("x".repeat(13));
        assertThat(n.eventType().value()).isEqualTo(500);
    }

    /**
     * Redacts the parameters {@code params} of a request, in a whole frame and alone. Checks that each octet of
     * {@code text}, and nothing else, becomes {@code x}. Returns the parameters as redacted alone.
     */
    private static byte[] onlyTheTextIsReplaced(boolean confirmed, int service, byte[] params, String text) {
        String original = Hex.hex(params);
        String secret = HexFormatted.of(text);
        int at = original.indexOf(secret);
        assertThat(at).as("text in the parameters").isNotNegative().isEven();
        assertThat(original.indexOf(secret, at + 1)).as("text only once").isNegative();
        String expected = original.replace(secret, "78".repeat(text.length()));
        // the whole frame, as the receive path reports it
        String header = confirmed
                ? "0104" + String.format("000501%02x", service)
                : "0100" + String.format("10%02x", service);
        int start = confirmed ? 10 : 8;
        Redacted frame = redact(bvlc(header + original), Layer.BVLC);
        assertThat(Hex.hex(frame.octets())).isEqualTo(Hex.hex(bvlc(header + expected)));
        assertThat(frame.redactions()).containsExactly(
                new Redaction(start + at / 2, text.length(), "character-string"));
        // the parameters alone, as a client or a server worker reports them
        Redacted alone = FrameRedaction.redactParameters(params, params.length,
                confirmed ? ServicePdu.CONFIRMED_REQUEST : ServicePdu.UNCONFIRMED_REQUEST, service,
                new FrameRedaction.Pseudonyms());
        assertThat(Hex.hex(alone.octets())).isEqualTo(expected);
        assertThat(alone.redactions()).containsExactly(new Redaction(at / 2, text.length(), "character-string"));
        return alone.octets();
    }

    /** The hex of a context-tagged character string in character set 0, shorter than 253 octets. */
    private static String contextString(int tag, String text) {
        return String.format("%02x%02x00", tag << 4 | 0x0D, text.length() + 1) + HexFormatted.of(text);
    }

    /** An Original-Unicast-NPDU around {@code npdu}. */
    static byte[] bvlc(String npdu) {
        return Hex.bytes("810a" + String.format("%04x", 4 + npdu.length() / 2) + npdu);
    }

    /** The hex of an ASCII text. */
    static final class HexFormatted {
        static String of(String text) {
            return Hex.hex(text.getBytes(StandardCharsets.US_ASCII));
        }
    }
}
