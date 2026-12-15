package com.monindo.protocol.bacnet.apdu;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.RejectReason;
import com.monindo.protocol.bacnet.codec.DecodeException;
import com.monindo.protocol.bacnet.codec.DecodeLimits;
import com.monindo.protocol.bacnet.kb.Hex;
import java.util.Arrays;
import org.junit.jupiter.api.Test;

/**
 * DeviceCommunicationControl, ReinitializeDevice and time synchronisation: encoders against the server's decoders,
 * strictness of the decoders, KB corpus parameters, and the password's handling (copied, cleared, never shown).
 */
class DeviceManagementCodecTest {

    private static final DecodeLimits LIMITS = new DecodeLimits(32, 10_000);

    private static Password password(String s) {
        return Password.adopt(s.toCharArray());
    }

    private static void truncations(byte[] full, ServiceRoundTripTest.Decoder decoder) {
        for (int n = 0; n < full.length; n++) {
            try {
                decoder.decode(Arrays.copyOf(full, n));
            } catch (DecodeException expected) {
                // refused: fine
            }
        }
    }

    private static RejectReason reason(ServiceRoundTripTest.Decoder decoder, byte[] params) {
        try {
            decoder.decode(params);
        } catch (DecodeException e) {
            return e.rejectReason();
        }
        throw new AssertionError("decoded");
    }

    @Test
    void deviceCommunicationControlRoundTrip() throws DecodeException {
        byte[] full = DeviceManagementCodec.encodeDeviceCommunicationControl(5, DeviceManagementCodec.DCC_DISABLE_INITIATION,
                password("secret"));
        DeviceManagementCodec.DeviceCommunicationControl d = DeviceManagementCodec.decodeDeviceCommunicationControl(full, LIMITS);
        assertThat(d.minutes()).isEqualTo(5);
        assertThat(d.enableDisable()).isEqualTo(DeviceManagementCodec.DCC_DISABLE_INITIATION);
        assertThat(d.passwordMatches(password("secret"))).isTrue();
        assertThat(d.passwordMatches(password("secreT"))).isFalse();
        d.clearPassword();
        assertThat(d.passwordMatches(password("secret"))).isFalse();
        assertThat(d.toString()).doesNotContain("secret").contains("present");
        truncations(full, b -> DeviceManagementCodec.decodeDeviceCommunicationControl(b, LIMITS));

        byte[] bare = DeviceManagementCodec.encodeDeviceCommunicationControl(-1, DeviceManagementCodec.DCC_ENABLE, null);
        DeviceManagementCodec.DeviceCommunicationControl e = DeviceManagementCodec.decodeDeviceCommunicationControl(bare, LIMITS);
        assertThat(e.minutes()).isEqualTo(-1);
        assertThat(e.hasPassword()).isFalse();
        assertThat(e.passwordMatches(password("secret"))).isFalse();
        e.clearPassword();
        assertThat(e.toString()).contains("absent");
    }

    @Test
    void corpusParametersDecode() throws DecodeException {
        // packet-corpus/DM-001 (bacnet4j): duration 1, disable-initiation.
        DeviceManagementCodec.DeviceCommunicationControl a = DeviceManagementCodec.decodeDeviceCommunicationControl(
                Hex.bytes("09011902"), LIMITS);
        assertThat(a.minutes()).isEqualTo(1);
        assertThat(a.enableDisable()).isEqualTo(DeviceManagementCodec.DCC_DISABLE_INITIATION);
        // packet-corpus/DM-001 (bacnet4j): enable, no duration.
        assertThat(DeviceManagementCodec.decodeDeviceCommunicationControl(Hex.bytes("1900"), LIMITS).enableDisable())
                .isEqualTo(DeviceManagementCodec.DCC_ENABLE);
        // packet-corpus/DM-008 (bacnet-stack): duration 1, disable, password of 8 characters (UTF-8).
        DeviceManagementCodec.DeviceCommunicationControl c = DeviceManagementCodec.decodeDeviceCommunicationControl(
                Hex.bytes("090119012d090066696c6973746572"), LIMITS);
        assertThat(c.enableDisable()).isEqualTo(DeviceManagementCodec.DCC_DISABLE);
        assertThat(c.hasPassword()).isTrue();
        assertThat(c.passwordMatches(password("filister"))).isTrue();
        // packet-corpus/DM-004 (bacnet-stack): warmstart, no password.
        DeviceManagementCodec.ReinitializeDevice r = DeviceManagementCodec.decodeReinitializeDevice(Hex.bytes("0901"), LIMITS);
        assertThat(r.state()).isEqualTo(DeviceManagementCodec.RD_WARMSTART);
        assertThat(r.hasPassword()).isFalse();
        r.clearPassword();
    }

    @Test
    void deviceCommunicationControlIsStrict() {
        ServiceRoundTripTest.Decoder dcc = b -> DeviceManagementCodec.decodeDeviceCommunicationControl(b, LIMITS);
        // enable-disable 3
        assertThat(reason(dcc, Hex.bytes("1903"))).isEqualTo(RejectReason.PARAMETER_OUT_OF_RANGE);
        // duration 65536
        assertThat(reason(dcc, Hex.bytes("0b0100001900"))).isEqualTo(RejectReason.PARAMETER_OUT_OF_RANGE);
        // enable-disable missing
        assertThat(reason(dcc, Hex.bytes("0901"))).isEqualTo(RejectReason.MISSING_REQUIRED_PARAMETER);
        // trailing octets
        assertThat(reason(dcc, Hex.bytes("19002101"))).isEqualTo(RejectReason.TOO_MANY_ARGUMENTS);
        // empty password (charset octet only)
        assertThat(reason(dcc, Hex.bytes("19002900"))).isEqualTo(RejectReason.PARAMETER_OUT_OF_RANGE);
        // password in UCS-2 (charset 4): not supported
        assertThat(reason(dcc, Hex.bytes("19002b040061"))).isEqualTo(RejectReason.PARAMETER_OUT_OF_RANGE);
        // invalid UTF-8
        assertThat(reason(dcc, Hex.bytes("19002a00ff"))).isEqualTo(RejectReason.INVALID_PARAMETER_DATA_TYPE);
        // 21 characters
        byte[] longPassword = new byte[2 + 3 + 21];
        System.arraycopy(Hex.bytes("19002d1600"), 0, longPassword, 0, 5);
        Arrays.fill(longPassword, 5, longPassword.length, (byte) 'a');
        assertThat(reason(dcc, longPassword)).isEqualTo(RejectReason.PARAMETER_OUT_OF_RANGE);
        // a declared length beyond the input fails before any allocation
        assertThat(reason(dcc, Hex.bytes("19002d1000"))).isNotNull();
    }

    @Test
    void passwordNeverAppearsInDecodeMessages() {
        // password "hunter2", then trailing octets: refused, and the message does not carry the password
        byte[] params = Hex.bytes("19002d0800" + Hex.hex("hunter2".getBytes(java.nio.charset.StandardCharsets.UTF_8))
                + "2101");
        assertThatThrownBy(() -> DeviceManagementCodec.decodeDeviceCommunicationControl(params, LIMITS))
                .isInstanceOf(DecodeException.class)
                .hasMessageNotContaining("hunter2")
                .hasMessageNotContaining(Hex.hex("hunter2".getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        byte[] tooLong = Hex.bytes("19002d1700" + Hex.hex("abcdefghijklmnopqrstuv".getBytes(
                java.nio.charset.StandardCharsets.UTF_8)));
        assertThatThrownBy(() -> DeviceManagementCodec.decodeDeviceCommunicationControl(tooLong, LIMITS))
                .hasMessageNotContaining("abcdefghij");
    }

    @Test
    void reinitializeDeviceRoundTripAndRange() throws DecodeException {
        byte[] full = DeviceManagementCodec.encodeReinitializeDevice(DeviceManagementCodec.RD_COLDSTART, password("pw"));
        DeviceManagementCodec.ReinitializeDevice r = DeviceManagementCodec.decodeReinitializeDevice(full, LIMITS);
        assertThat(r.state()).isEqualTo(DeviceManagementCodec.RD_COLDSTART);
        assertThat(r.passwordMatches(password("pw"))).isTrue();
        r.clearPassword();
        assertThat(r.passwordMatches(password("pw"))).isFalse();
        assertThat(r.toString()).doesNotContain("pw,").contains("present");
        truncations(full, b -> DeviceManagementCodec.decodeReinitializeDevice(b, LIMITS));

        ServiceRoundTripTest.Decoder rd = b -> DeviceManagementCodec.decodeReinitializeDevice(b, LIMITS);
        for (int state = 0; state <= 7; state++) {
            assertThat(DeviceManagementCodec.decodeReinitializeDevice(DeviceManagementCodec.encodeReinitializeDevice(state, null), LIMITS)
                    .state()).isEqualTo(state);
        }
        // KB scenario DM-005: an undefined state is refused.
        assertThat(reason(rd, DeviceManagementCodec.encodeReinitializeDevice(99, null)))
                .isEqualTo(RejectReason.PARAMETER_OUT_OF_RANGE);
        assertThat(reason(rd, new byte[0])).isEqualTo(RejectReason.MISSING_REQUIRED_PARAMETER);
        assertThat(reason(rd, Hex.bytes("09002101"))).isEqualTo(RejectReason.TOO_MANY_ARGUMENTS);
    }

    @Test
    void timeSynchronizationRoundTrip() throws DecodeException {
        BACnetValue.Date date = new BACnetValue.Date(2026, 12, 4, 5);
        BACnetValue.Time time = new BACnetValue.Time(13, 45, 7, 50);
        byte[] params = DeviceManagementCodec.encodeTimeSynchronization(date, time);
        assertThat(DeviceManagementCodec.decodeTimeSynchronization(params, LIMITS))
                .isEqualTo(new DeviceManagementCodec.TimeSync(date, time));
        truncations(params, b -> DeviceManagementCodec.decodeTimeSynchronization(b, LIMITS));
        ServiceRoundTripTest.Decoder ts = b -> DeviceManagementCodec.decodeTimeSynchronization(b, LIMITS);
        // time before date
        assertThat(reason(ts, Hex.bytes("b40d2d0732a47e0c0405"))).isEqualTo(RejectReason.INVALID_PARAMETER_DATA_TYPE);
        // hour 24
        assertThat(reason(ts, Hex.bytes("a47e0c0405b4182d0732"))).isEqualTo(RejectReason.PARAMETER_OUT_OF_RANGE);
        assertThat(reason(ts, Hex.bytes("a47e0c0405b40d2d07322101")))
                .isEqualTo(RejectReason.TOO_MANY_ARGUMENTS);
    }

    @Test
    void passwordIsCopiedClearedAndHidden() {
        char[] source = "abc".toCharArray();
        Password p = Password.adopt(source);
        assertThat(source).containsOnly('\0');
        assertThat(p.toString()).isEqualTo("Password[****]");
        assertThat(p.length()).isEqualTo(3);

        char[] kept = "abc".toCharArray();
        Password q = Password.copyOf(kept);
        assertThat(kept).containsExactly('a', 'b', 'c');
        assertThat(p.matches(q)).isTrue();
        assertThat(p.matches(Password.copyOf("abcd".toCharArray()))).isFalse();
        assertThat(p.matches(Password.copyOf("ab".toCharArray()))).isFalse();
        assertThat(p.matches(null)).isFalse();

        Password r = q.copy();
        q.clear();
        assertThat(r.matches(p)).isTrue();
        assertThat(q.isCleared()).isTrue();
        assertThat(q.length()).isZero();
        assertThat(p.matches(q)).isFalse();
        assertThat(q.matches(q)).isFalse();

        assertThatThrownBy(() -> Password.adopt(new char[0])).isInstanceOf(IllegalArgumentException.class);
        char[] tooLong = new char[Password.MAX_CHARS + 1];
        Arrays.fill(tooLong, 'x');
        assertThatThrownBy(() -> Password.adopt(tooLong)).isInstanceOf(IllegalArgumentException.class);
        assertThat(tooLong).containsOnly('\0');
        assertThatThrownBy(() -> Password.copyOf(new char[Password.MAX_CHARS + 1]))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void sharedEnumerationsMatchTheRegistry() {
        java.util.Map<String, String> types = new java.util.HashMap<>();
        for (Object o : com.monindo.protocol.bacnet.kb.Kb.array(
                com.monindo.protocol.bacnet.kb.Kb.object("registries/services.json"), "services")) {
            java.util.Map<String, Object> service = com.monindo.protocol.bacnet.kb.MiniJson.object(o);
            if (!(service.get("request") instanceof java.util.List)) {
                continue; // some services describe their request in words
            }
            for (Object f : com.monindo.protocol.bacnet.kb.MiniJson.array(service.get("request"))) {
                java.util.Map<String, Object> field = com.monindo.protocol.bacnet.kb.MiniJson.object(f);
                types.put(service.get("name") + "/" + field.get("name"), String.valueOf(field.get("type")));
            }
        }
        StringBuilder dcc = new StringBuilder("ENUMERATED {");
        for (com.monindo.protocol.bacnet.CommunicationState s : com.monindo.protocol.bacnet.CommunicationState.values()) {
            dcc.append(s.value() == 0 ? "" : ", ").append(switch (s) {
                case ENABLED -> "enable";
                case DISABLED -> "disable";
                case INITIATION_DISABLED -> "disable-initiation";
            }).append('(').append(s.value()).append(')');
        }
        assertThat(types.get("device-communication-control/enable-disable")).isEqualTo(dcc.append('}').toString());
        StringBuilder rd = new StringBuilder("ENUMERATED {");
        for (com.monindo.protocol.bacnet.ReinitializedState s : com.monindo.protocol.bacnet.ReinitializedState.values()) {
            rd.append(s.value() == 0 ? "" : ", ").append(s.name().toLowerCase(java.util.Locale.ROOT).replace('_', '-'))
                    .append('(').append(s.value()).append(')');
        }
        assertThat(types.get("reinitialize-device/reinitialized-state-of-device")).isEqualTo(rd.append('}').toString());
        for (com.monindo.protocol.bacnet.CommunicationState s : com.monindo.protocol.bacnet.CommunicationState.values()) {
            assertThat(com.monindo.protocol.bacnet.CommunicationState.of(s.value())).isEqualTo(s);
        }
        for (com.monindo.protocol.bacnet.ReinitializedState s : com.monindo.protocol.bacnet.ReinitializedState.values()) {
            assertThat(com.monindo.protocol.bacnet.ReinitializedState.of(s.value())).isEqualTo(s);
        }
        assertThatThrownBy(() -> com.monindo.protocol.bacnet.CommunicationState.of(3))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> com.monindo.protocol.bacnet.ReinitializedState.of(8))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> com.monindo.protocol.bacnet.ReinitializedState.of(-1))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aWriterCanBeWiped() {
        com.monindo.protocol.bacnet.codec.ByteWriter w = new com.monindo.protocol.bacnet.codec.ByteWriter(8);
        w.u32(0xDEADBEEFL);
        w.wipe();
        assertThat(w.size()).isZero();
        assertThat(w.toByteArray()).isEmpty();
        w.u8(1);
        assertThat(w.toByteArray()).containsExactly(1);
    }
}
