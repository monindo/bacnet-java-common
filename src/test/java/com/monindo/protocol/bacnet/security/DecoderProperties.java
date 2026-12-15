package com.monindo.protocol.bacnet.security;

import com.monindo.protocol.bacnet.apdu.AlarmEventCodec;
import com.monindo.protocol.bacnet.apdu.CovCodec;
import com.monindo.protocol.bacnet.apdu.DeviceManagementCodec;
import com.monindo.protocol.bacnet.apdu.DiscoveryCodec;
import com.monindo.protocol.bacnet.apdu.ErrorCodec;
import com.monindo.protocol.bacnet.apdu.FileCodec;
import com.monindo.protocol.bacnet.apdu.ObjectManagementCodec;
import com.monindo.protocol.bacnet.apdu.PropertyCodec;
import com.monindo.protocol.bacnet.apdu.RangeCodec;
import static org.assertj.core.api.Assertions.assertThat;

import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.apdu.FrameSummary;
import com.monindo.protocol.bacnet.apdu.ServiceChoice;
import com.monindo.protocol.bacnet.codec.ByteReader;
import com.monindo.protocol.bacnet.codec.ByteWriter;
import com.monindo.protocol.bacnet.codec.DecodeException;
import com.monindo.protocol.bacnet.codec.DecodeLimits;
import com.monindo.protocol.bacnet.codec.ValueCodec;
import com.monindo.protocol.bacnet.kb.Requirement;
import java.util.List;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.Size;

/**
 * Property tests: decoders given arbitrary octets fail only with {@link DecodeException} (never an unchecked
 * exception or error), and application values survive an encode/decode round trip.
 */
@Requirement({"REQ-SEC-001", "REQ-SEC-002", "SEC-IN-003"})
class DecoderProperties {

    private static final DecodeLimits LIMITS = DecodeLimits.DEFAULT;

    @FunctionalInterface
    interface Decoder {
        void decode(byte[] b) throws DecodeException;
    }

    private static void onlyDecodeException(byte[] input, Decoder d) {
        try {
            d.decode(input);
        } catch (DecodeException expected) {
            // the only allowed failure
        }
    }

    @Property(tries = 3000)
    void framesFailOnlyWithDecodeException(@ForAll @Size(max = 64) byte[] tail, @ForAll("bvlcHeader") byte[] head) {
        byte[] frame = new byte[head.length + tail.length];
        System.arraycopy(head, 0, frame, 0, head.length);
        System.arraycopy(tail, 0, frame, head.length, tail.length);
        // Fix the BVLC length half the time so the NPDU and APDU decoders are reached.
        if (frame.length >= 4 && (tail.length & 1) == 0) {
            frame[2] = (byte) (frame.length >> 8);
            frame[3] = (byte) frame.length;
        }
        onlyDecodeException(frame, FrameSummary::summarize);
    }

    @Provide
    Arbitrary<byte[]> bvlcHeader() {
        return Combinators.combine(Arbitraries.of(0x00, 0x04, 0x0A, 0x0B, 0x09), Arbitraries.of(0x01, 0x02))
                .as((f, v) -> new byte[] {(byte) 0x81, (byte) (int) f, 0, 0, (byte) (int) v, 0});
    }

    @Property(tries = 3000)
    void serviceDecodersFailOnlyWithDecodeException(@ForAll @Size(max = 96) byte[] params) {
        onlyDecodeException(params, b -> ValueCodec.decodeAll(new ByteReader(b), LIMITS));
        onlyDecodeException(params, b -> DiscoveryCodec.decodeIAm(b, LIMITS));
        onlyDecodeException(params, b -> DiscoveryCodec.decodeIHave(b, LIMITS));
        onlyDecodeException(params, b -> DiscoveryCodec.decodeWhoIs(b, LIMITS));
        onlyDecodeException(params, b -> CovCodec.decodeCovNotification(b, LIMITS));
        onlyDecodeException(params, b -> PropertyCodec.decodeReadPropertyAck(b, LIMITS));
        onlyDecodeException(params, b -> PropertyCodec.decodeReadPropertyMultipleAck(b, LIMITS));
        onlyDecodeException(params, b -> ErrorCodec.decodeError(ServiceChoice.WRITE_PROPERTY_MULTIPLE, b, LIMITS));
        onlyDecodeException(params, b -> ErrorCodec.decodeError(ServiceChoice.READ_PROPERTY, b, LIMITS));
    }

    /** The server's request decoders face unauthenticated peers (SEC-SRV-003). */
    @Property(tries = 3000)
    void serverRequestDecodersFailOnlyWithDecodeException(@ForAll @Size(max = 96) byte[] params) {
        onlyDecodeException(params, b -> PropertyCodec.decodeReadProperty(b, LIMITS));
        onlyDecodeException(params, b -> PropertyCodec.decodeReadPropertyMultiple(b, LIMITS));
        onlyDecodeException(params, b -> PropertyCodec.decodeWriteProperty(b, LIMITS));
        onlyDecodeException(params, b -> PropertyCodec.decodeWritePropertyMultiple(b, LIMITS));
        onlyDecodeException(params, b -> CovCodec.decodeSubscribeCov(b, LIMITS));
        onlyDecodeException(params, b -> CovCodec.decodeSubscribeCovProperty(b, LIMITS));
        onlyDecodeException(params, b -> DiscoveryCodec.decodeWhoHas(b, LIMITS));
        onlyDecodeException(params, b -> DeviceManagementCodec.decodeDeviceCommunicationControl(b, LIMITS));
        onlyDecodeException(params, b -> DeviceManagementCodec.decodeReinitializeDevice(b, LIMITS));
        onlyDecodeException(params, b -> DeviceManagementCodec.decodeTimeSynchronization(b, LIMITS));
        onlyDecodeException(params, b -> RangeCodec.decodeReadRange(b, LIMITS));
        onlyDecodeException(params, b -> FileCodec.decodeAtomicReadFile(b, LIMITS));
        onlyDecodeException(params, b -> FileCodec.decodeAtomicWriteFile(b, LIMITS));
        onlyDecodeException(params, b -> ObjectManagementCodec.decodeCreateObject(b, LIMITS));
        onlyDecodeException(params, b -> ObjectManagementCodec.decodeDeleteObject(b, LIMITS));
        onlyDecodeException(params, b -> AlarmEventCodec.decodeGetEventInformation(b, LIMITS));
        onlyDecodeException(params, b -> AlarmEventCodec.decodeGetAlarmSummary(b, LIMITS));
        onlyDecodeException(params, b -> AlarmEventCodec.decodeGetEnrollmentSummary(b, LIMITS));
        onlyDecodeException(params, b -> AlarmEventCodec.decodeAcknowledgeAlarm(b, LIMITS));
    }

    /** A password survives encoding and decoding, matches only itself, and every intermediate buffer is the caller's. */
    @Property(tries = 2000)
    void passwordsRoundTrip(@ForAll("passwords") String text, @ForAll("passwords") String other)
            throws DecodeException {
        com.monindo.protocol.bacnet.apdu.Password sent = com.monindo.protocol.bacnet.apdu.Password.copyOf(
                text.toCharArray());
        byte[] params = DeviceManagementCodec.encodeDeviceCommunicationControl(1, 2, sent);
        DeviceManagementCodec.DeviceCommunicationControl decoded = DeviceManagementCodec.decodeDeviceCommunicationControl(params,
                LIMITS);
        assertThat(decoded.passwordMatches(sent)).isTrue();
        assertThat(decoded.passwordMatches(com.monindo.protocol.bacnet.apdu.Password.copyOf(other.toCharArray())))
                .isEqualTo(text.equals(other));
        decoded.clearPassword();
        assertThat(decoded.passwordMatches(sent)).isFalse();
    }

    @Provide
    Arbitrary<String> passwords() {
        // BMP characters without surrogates or NUL: every such string of 1..20 characters is a valid password.
        return Arbitraries.strings().withCharRange('\u0001', '\uD7FF').ofMinLength(1).ofMaxLength(20);
    }

    @Property(tries = 2000)
    void applicationValuesRoundTrip(@ForAll("values") BACnetValue value) throws DecodeException {
        ByteWriter w = new ByteWriter(4096);
        ValueCodec.encode(w, value);
        List<BACnetValue> decoded = ValueCodec.decodeAll(new ByteReader(w.toByteArray()), LIMITS);
        assertThat(decoded).containsExactly(value);
    }

    @Provide
    Arbitrary<BACnetValue> values() {
        return Arbitraries.oneOf(
                Arbitraries.longs().between(0, Long.MAX_VALUE).map(BACnetValue.Unsigned::new),
                Arbitraries.longs().map(BACnetValue.Signed::new),
                Arbitraries.floats().map(BACnetValue.Real::new),
                Arbitraries.doubles().map(BACnetValue.DoubleValue::new),
                Arbitraries.longs().between(0, 0xFFFF_FFFFL).map(BACnetValue.Enumerated::new),
                Arbitraries.of(true, false).map(BACnetValue.Bool::new),
                Arbitraries.bytes().array(byte[].class).ofMaxSize(300).map(BACnetValue.OctetString::new),
                Arbitraries.strings().ofMaxLength(100).map(BACnetValue.CharacterString::of),
                Arbitraries.of(true, false).list().ofMaxSize(70).map(l -> {
                    boolean[] b = new boolean[l.size()];
                    for (int i = 0; i < b.length; i++) {
                        b[i] = l.get(i);
                    }
                    return new BACnetValue.BitString(b);
                }));
    }
}
