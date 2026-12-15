package com.monindo.protocol.bacnet.apdu;

import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.RejectReason;
import com.monindo.protocol.bacnet.codec.ByteWriter;
import com.monindo.protocol.bacnet.codec.DecodeException;
import com.monindo.protocol.bacnet.codec.DecodeLimits;
import com.monindo.protocol.bacnet.codec.ParamReader;
import com.monindo.protocol.bacnet.codec.TagCodec;
import com.monindo.protocol.bacnet.codec.ValueCodec;

/** DeviceCommunicationControl, ReinitializeDevice and time synchronisation. Decoders are strict: a missing, misplaced or extra parameter fails. */
public final class DeviceManagementCodec {

    private DeviceManagementCodec() {
    }

    /**
     * DeviceCommunicationControl; {@code minutes} &lt; 0 omits the time duration, a null {@code password} omits the
     * password. Every intermediate copy of the password is overwritten; the returned parameters carry it in clear
     * text, as the protocol does: the caller overwrites them once the request is finished.
     */
    public static byte[] encodeDeviceCommunicationControl(int minutes, int enableDisable, Password password) {
        ByteWriter w = new ByteWriter(96);
        if (minutes >= 0) {
            ValueCodec.writeContextUnsigned(w, 0, minutes);
        }
        ValueCodec.writeUnsigned(w, 1, true, enableDisable);
        if (password != null) {
            writePassword(w, 2, password);
        }
        return wiped(w);
    }

    /** ReinitializeDevice; a null {@code password} omits it. */
    public static byte[] encodeReinitializeDevice(int state, Password password) {
        ByteWriter w = new ByteWriter(96);
        ValueCodec.writeUnsigned(w, 0, true, state);
        if (password != null) {
            writePassword(w, 1, password);
        }
        return wiped(w);
    }

    private static byte[] wiped(ByteWriter w) {
        byte[] out = w.toByteArray();
        w.wipe();
        return out;
    }

    /** TimeSynchronization or UTCTimeSynchronization (same parameters: an application Date and Time). */
    public static byte[] encodeTimeSynchronization(BACnetValue.Date date, BACnetValue.Time time) {
        ByteWriter w = new ByteWriter(16);
        ValueCodec.encode(w, date);
        ValueCodec.encode(w, time);
        return w.toByteArray();
    }

    private static void writePassword(ByteWriter w, int tag, Password password) {
        byte[] utf8 = password.utf8();
        try {
            TagCodec.write(w, tag, true, utf8.length + 1);
            w.u8(BACnetValue.CharacterString.UTF_8).bytes(utf8);
        } finally {
            java.util.Arrays.fill(utf8, (byte) 0);
        }
    }

    /** DeviceCommunicationControl enable-disable values. */
    public static final int DCC_ENABLE = 0;

    public static final int DCC_DISABLE = 1;

    public static final int DCC_DISABLE_INITIATION = 2;

    /** ReinitializeDevice reinitialized-state-of-device values. */
    public static final int RD_COLDSTART = 0;

    public static final int RD_WARMSTART = 1;

    public static final int RD_ACTIVATE_CHANGES = 7;

    /**
     * DeviceCommunicationControl. {@code minutes} is -1 when the time duration is absent (indefinite). The password,
     * when present, never leaves this object: it can only be compared and cleared.
     */
    public static final class DeviceCommunicationControl {
        private final int minutes;
        private final int enableDisable;
        private final Password password;

        private DeviceCommunicationControl(int minutes, int enableDisable, Password password) {
            this.minutes = minutes;
            this.enableDisable = enableDisable;
            this.password = password;
        }

        public int minutes() {
            return minutes;
        }

        public int enableDisable() {
            return enableDisable;
        }

        public boolean hasPassword() {
            return password != null;
        }

        /** {@code true} when the request carries a password equal to {@code expected} (constant time). */
        public boolean passwordMatches(Password expected) {
            return password != null && password.matches(expected);
        }

        /** Overwrites the password, if any. Call once it was checked. */
        public void clearPassword() {
            if (password != null) {
                password.clear();
            }
        }

        @Override
        public String toString() {
            return "DeviceCommunicationControl[minutes=" + minutes + ", enableDisable=" + enableDisable
                    + ", password=" + (password == null ? "absent" : "present") + "]";
        }
    }

    /** ReinitializeDevice. The password, when present, can only be compared and cleared. */
    public static final class ReinitializeDevice {
        private final int state;
        private final Password password;

        private ReinitializeDevice(int state, Password password) {
            this.state = state;
            this.password = password;
        }

        public int state() {
            return state;
        }

        public boolean hasPassword() {
            return password != null;
        }

        /** {@code true} when the request carries a password equal to {@code expected} (constant time). */
        public boolean passwordMatches(Password expected) {
            return password != null && password.matches(expected);
        }

        /** Overwrites the password, if any. Call once it was checked. */
        public void clearPassword() {
            if (password != null) {
                password.clear();
            }
        }

        @Override
        public String toString() {
            return "ReinitializeDevice[state=" + state + ", password=" + (password == null ? "absent" : "present")
                    + "]";
        }
    }

    /** TimeSynchronization or UTCTimeSynchronization. */
    public record TimeSync(BACnetValue.Date date, BACnetValue.Time time) {
    }

    /**
     * DeviceCommunicationControl. Time duration Unsigned16, enable-disable 0..2, password 1..20 characters; anything
     * else is a Reject. The password is cleared when decoding fails after it.
     */
    public static DeviceCommunicationControl decodeDeviceCommunicationControl(byte[] params, DecodeLimits limits)
            throws DecodeException {
        ParamReader p = new ParamReader(params, limits);
        int minutes = -1;
        if (p.nextIsContext(0)) {
            long v = p.contextUnsigned(0, "time-duration");
            if (v > 0xFFFF) {
                throw new DecodeException(RejectReason.PARAMETER_OUT_OF_RANGE, "time duration out of range");
            }
            minutes = (int) v;
        }
        long enableDisable = p.contextEnumerated(1, "enable-disable");
        if (enableDisable > DCC_DISABLE_INITIATION) {
            throw new DecodeException(RejectReason.PARAMETER_OUT_OF_RANGE, "enable-disable out of range");
        }
        Password password = p.nextIsContext(2) ? password(p, 2) : null;
        try {
            p.expectEnd();
        } catch (DecodeException e) {
            if (password != null) {
                password.clear();
            }
            throw e;
        }
        return new DeviceCommunicationControl(minutes, (int) enableDisable, password);
    }

    /**
     * ReinitializeDevice. A state outside 0..7 gives Reject parameter-out-of-range; the password as
     * for DeviceCommunicationControl.
     */
    public static ReinitializeDevice decodeReinitializeDevice(byte[] params, DecodeLimits limits)
            throws DecodeException {
        ParamReader p = new ParamReader(params, limits);
        long state = p.contextEnumerated(0, "reinitialized-state-of-device");
        if (state > RD_ACTIVATE_CHANGES) {
            throw new DecodeException(RejectReason.PARAMETER_OUT_OF_RANGE, "reinitialized state out of range");
        }
        Password password = p.nextIsContext(1) ? password(p, 1) : null;
        try {
            p.expectEnd();
        } catch (DecodeException e) {
            if (password != null) {
                password.clear();
            }
            throw e;
        }
        return new ReinitializeDevice((int) state, password);
    }

    private static Password password(ParamReader p, int tag) throws DecodeException {
        return Password.adopt(p.contextCharacterStringChars(tag, Password.MAX_CHARS, "password"));
    }

    public static TimeSync decodeTimeSynchronization(byte[] params, DecodeLimits limits) throws DecodeException {
        ParamReader p = new ParamReader(params, limits);
        BACnetValue.Date date = p.applicationDate("date");
        BACnetValue.Time time = p.applicationTime("time");
        p.expectEnd();
        return new TimeSync(date, time);
    }
}
