package com.monindo.protocol.bacnet.transport.sc;

import com.monindo.protocol.bacnet.ErrorCode;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * BVLC-SC wire codec (Annex AB.2). {@link #decode} is the decoder
 * specification of §6: it never reads past the frame and reports the ErrorCode a receiver answers a unicast with.
 */
public final class ScCodec {

    private static final int COMMUNICATION = 7;
    private static final int CONNECT_PAYLOAD = 26;
    private static final int ADVERTISEMENT_PAYLOAD = 6;
    /** Highest function code defined by Annex AB. */
    private static final int MAX_FUNCTION = ScMessage.PROPRIETARY_MESSAGE;

    private static final int INCOMPLETE = code(ErrorCode.MESSAGE_INCOMPLETE);
    private static final int FUNCTION_UNKNOWN = code(ErrorCode.BVLC_FUNCTION_UNKNOWN);
    private static final int HEADER_ENCODING = code(ErrorCode.HEADER_ENCODING_ERROR);
    private static final int NOT_UNDERSTOOD = code(ErrorCode.HEADER_NOT_UNDERSTOOD);
    private static final int PAYLOAD_EXPECTED = code(ErrorCode.PAYLOAD_EXPECTED);
    private static final int UNEXPECTED_DATA = code(ErrorCode.UNEXPECTED_DATA);
    private static final int OUT_OF_RANGE = code(ErrorCode.PARAMETER_OUT_OF_RANGE);
    private static final int INCONSISTENT = code(ErrorCode.INCONSISTENT_PARAMETERS);

    private ScCodec() {
    }

    private static int code(ErrorCode c) {
        return (int) c.value();
    }

    // ---- typed payloads -----------------------------------------------------------------------------------------

    /** Connect-Request / Connect-Accept payload (AB.2.10, AB.2.11). */
    public static final class Connect {
        private final byte[] vmac;
        private final byte[] uuid;
        private final int maxBvlc;
        private final int maxNpdu;

        public Connect(byte[] vmac, byte[] uuid, int maxBvlc, int maxNpdu) {
            if (vmac.length != 6 || uuid.length != 16) {
                throw new IllegalArgumentException("VMAC has 6 octets and UUID 16");
            }
            this.vmac = vmac.clone();
            this.uuid = uuid.clone();
            this.maxBvlc = maxBvlc;
            this.maxNpdu = maxNpdu;
        }

        public byte[] vmac() {
            return vmac.clone();
        }

        public byte[] uuid() {
            return uuid.clone();
        }

        public int maxBvlc() {
            return maxBvlc;
        }

        public int maxNpdu() {
            return maxNpdu;
        }

        public byte[] encode() {
            ByteBuffer b = ByteBuffer.allocate(CONNECT_PAYLOAD);
            b.put(vmac).put(uuid).putShort((short) maxBvlc).putShort((short) maxNpdu);
            return b.array();
        }
    }

    /** Parses a Connect payload that {@link #decode} already validated to be 26 octets. */
    public static Connect connect(ScMessage m) {
        byte[] p = m.payloadRef();
        ByteBuffer b = ByteBuffer.wrap(p);
        byte[] vmac = new byte[6];
        byte[] uuid = new byte[16];
        b.get(vmac).get(uuid);
        return new Connect(vmac, uuid, b.getShort() & 0xFFFF, b.getShort() & 0xFFFF);
    }

    /** Advertisement payload (AB.2.8). */
    public record Advertisement(int hubStatus, boolean acceptsDirect, int maxBvlc, int maxNpdu) {
        public byte[] encode() {
            return ByteBuffer.allocate(ADVERTISEMENT_PAYLOAD).put((byte) hubStatus).put((byte) (acceptsDirect ? 1 : 0))
                    .putShort((short) maxBvlc).putShort((short) maxNpdu).array();
        }
    }

    public static Advertisement advertisement(ScMessage m) {
        ByteBuffer b = ByteBuffer.wrap(m.payloadRef());
        return new Advertisement(b.get() & 0xFF, b.get() != 0, b.getShort() & 0xFFFF, b.getShort() & 0xFFFF);
    }

    /** BVLC-Result payload (AB.2.4). {@code nak} false = ACK, in which case the error fields are 0. */
    public record Result(int resultFor, boolean nak, int errorHeaderMarker, int errorClass, int errorCode,
                         String details) {
        public byte[] encode() {
            byte[] text = details == null ? new byte[0] : details.getBytes(StandardCharsets.UTF_8);
            ByteBuffer b = ByteBuffer.allocate(nak ? 7 + text.length : 2);
            b.put((byte) resultFor).put((byte) (nak ? 1 : 0));
            if (nak) {
                b.put((byte) errorHeaderMarker).putShort((short) errorClass).putShort((short) errorCode).put(text);
            }
            return b.array();
        }
    }

    public static Result result(ScMessage m) {
        ByteBuffer b = ByteBuffer.wrap(m.payloadRef());
        int resultFor = b.get() & 0xFF;
        int code = b.get() & 0xFF;
        if (code == 0) {
            return new Result(resultFor, false, 0, 0, 0, "");
        }
        int marker = b.get() & 0xFF;
        int errorClass = b.getShort() & 0xFFFF;
        int errorCode = b.getShort() & 0xFFFF;
        byte[] text = new byte[b.remaining()];
        b.get(text);
        return new Result(resultFor, true, marker, errorClass, errorCode, new String(text, StandardCharsets.UTF_8));
    }

    /** The URIs of an Address-Resolution-ACK (possibly none). */
    public static List<String> uris(ScMessage m) {
        String s = new String(m.payloadRef(), StandardCharsets.UTF_8);
        if (s.isEmpty()) {
            return List.of();
        }
        return List.of(s.split(" "));
    }

    /** A BVLC-Result NAK for {@code failed}: COMMUNICATION class, same function and message ID. */
    public static ScMessage nak(ScCodecException failed, byte[] originating) {
        Result r = new Result(Math.max(failed.function(), 0), true, failed.errorHeaderMarker(), COMMUNICATION,
                failed.errorCode(), "");
        return ScMessage.of(ScMessage.BVLC_RESULT, Math.max(failed.messageId(), 0), null, originating, r.encode());
    }

    // ---- decode -------------------------------------------------------------------------------------------------

    /** Decodes one frame. */
    public static ScMessage decode(byte[] frame) throws ScCodecException {
        return decode(frame, 0, frame.length);
    }

    public static ScMessage decode(byte[] b, int off, int len) throws ScCodecException {
        byte[][] originating = new byte[1][];
        try {
            return decode(b, off, len, originating);
        } catch (ScCodecException e) {
            e.originating(originating[0]);
            throw e;
        }
    }

    private static ScMessage decode(byte[] b, int off, int len, byte[][] originatingOut) throws ScCodecException {
        if (len < 4) {
            throw fail(INCOMPLETE, len >= 1 ? b[off] & 0xFF : -1, -1, false, 0, "fewer than 4 octets");
        }
        int function = b[off] & 0xFF;
        int flags = b[off + 1] & 0xFF;
        int id = ((b[off + 2] & 0xFF) << 8) | (b[off + 3] & 0xFF);
        int pos = off + 4;
        int end = off + len;
        if (function > MAX_FUNCTION || (flags & 0xF0) != 0) {
            // The answer still goes to the sender: read the addressing fields best-effort for it.
            int at = pos;
            if ((flags & 0x08) != 0 && end - at >= 6) {
                originatingOut[0] = Arrays.copyOfRange(b, at, at + 6);
                at += 6;
            }
            boolean peekBroadcast = (flags & 0x04) != 0 && end - at >= 6
                    && Arrays.equals(Arrays.copyOfRange(b, at, at + 6), ScMessage.BROADCAST);
            if (function > MAX_FUNCTION) {
                throw fail(FUNCTION_UNKNOWN, function, id, peekBroadcast, 0, "function " + function + " is not defined");
            }
            throw fail(OUT_OF_RANGE, function, id, peekBroadcast, 0, "reserved flag bits set");
        }
        byte[] originating = null;
        byte[] destination = null;
        if ((flags & 0x08) != 0) {
            if (end - pos < 6) {
                throw fail(INCOMPLETE, function, id, false, 0, "originating VMAC cut short");
            }
            originating = Arrays.copyOfRange(b, pos, pos + 6);
            originatingOut[0] = originating;
            pos += 6;
        }
        boolean broadcast = false;
        if ((flags & 0x04) != 0) {
            if (end - pos < 6) {
                throw fail(INCOMPLETE, function, id, false, 0, "destination VMAC cut short");
            }
            destination = Arrays.copyOfRange(b, pos, pos + 6);
            broadcast = Arrays.equals(destination, ScMessage.BROADCAST);
            pos += 6;
        }
        List<HeaderOption> destinationOptions = List.of();
        List<HeaderOption> dataOptions = List.of();
        int[] cursor = {pos};
        if ((flags & 0x02) != 0) {
            destinationOptions = options(b, cursor, end, function, id, broadcast);
        }
        if ((flags & 0x01) != 0) {
            dataOptions = options(b, cursor, end, function, id, broadcast);
        }
        byte[] payload = Arrays.copyOfRange(b, cursor[0], end);
        ScMessage m = new ScMessage(function, id, originating, destination, destinationOptions, dataOptions, payload);
        checkFunction(m, broadcast);
        return m;
    }

    private static ScCodecException fail(int code, int function, int id, boolean broadcast, int marker,
                                         String detail) {
        return new ScCodecException(code, function, id, broadcast, marker, detail);
    }

    private static List<HeaderOption> options(byte[] b, int[] cursor, int end, int function, int id,
                                              boolean broadcast) throws ScCodecException {
        List<HeaderOption> out = new ArrayList<>(2);
        int pos = cursor[0];
        boolean more = true;
        while (more) {
            if (pos >= end) {
                throw fail(HEADER_ENCODING, function, id, broadcast, 0, "header option list cut short");
            }
            int marker = b[pos++] & 0xFF;
            more = (marker & 0x80) != 0;
            boolean must = (marker & 0x40) != 0;
            boolean hasData = (marker & 0x20) != 0;
            int type = marker & 0x1F;
            if (type == 0) {
                throw fail(HEADER_ENCODING, function, id, broadcast, 0, "header option type 0");
            }
            byte[] data = null;
            if (hasData) {
                if (end - pos < 2) {
                    throw fail(HEADER_ENCODING, function, id, broadcast, 0, "header length cut short");
                }
                int n = ((b[pos] & 0xFF) << 8) | (b[pos + 1] & 0xFF);
                pos += 2;
                if (end - pos < n) {
                    throw fail(HEADER_ENCODING, function, id, broadcast, 0, "header data runs past the frame");
                }
                data = Arrays.copyOfRange(b, pos, pos + n);
                pos += n;
            }
            if (type == HeaderOption.SECURE_PATH && hasData) {
                throw fail(HEADER_ENCODING, function, id, broadcast, 0, "Secure Path with header data");
            }
            if (type == HeaderOption.PROPRIETARY && (data == null || data.length < 3)) {
                throw fail(HEADER_ENCODING, function, id, broadcast, 0, "proprietary option without vendor id");
            }
            out.add(new HeaderOption(type, must, data));
        }
        cursor[0] = pos;
        return out;
    }

    /**
     * The failure a receiver reports for a message whose destination options include a must-understand option: this
     * library supports none (Secure Path is a data option, proprietary options are not known). {@code null} when the
     * message is fine. A unicast failure is answered with a NAK, a broadcast one dropped (AB.3.1.4).
     */
    public static ScCodecException unsupportedOption(ScMessage m) {
        for (HeaderOption o : m.destinationOptions()) {
            if (o.mustUnderstand()) {
                ScCodecException e = fail(NOT_UNDERSTOOD, m.function(), m.messageId(), m.isBroadcast(), o.marker(),
                        "must-understand option not supported");
                e.originating(m.originating());
                return e;
            }
        }
        return null;
    }

    private static boolean linkLocal(int f) {
        return f == ScMessage.CONNECT_REQUEST || f == ScMessage.CONNECT_ACCEPT || f == ScMessage.DISCONNECT_REQUEST
                || f == ScMessage.DISCONNECT_ACK || f == ScMessage.HEARTBEAT_REQUEST
                || f == ScMessage.HEARTBEAT_ACK;
    }

    private static void checkFunction(ScMessage m, boolean broadcast) throws ScCodecException {
        int f = m.function();
        int id = m.messageId();
        if (!m.dataOptions().isEmpty() && f != ScMessage.ENCAPSULATED_NPDU) {
            throw fail(INCONSISTENT, f, id, broadcast, 0, "data options on function " + f);
        }
        if (linkLocal(f) && (m.hasOriginating() || m.hasDestination())) {
            throw fail(INCONSISTENT, f, id, broadcast, 0, "VMAC on a link-local function");
        }
        byte[] p = m.payloadRef();
        switch (f) {
            case ScMessage.BVLC_RESULT -> checkResult(p, f, id, broadcast);
            case ScMessage.ENCAPSULATED_NPDU -> need(p.length > 0, PAYLOAD_EXPECTED, f, id, broadcast, "no NPDU");
            case ScMessage.ADDRESS_RESOLUTION, ScMessage.ADVERTISEMENT_SOLICITATION, ScMessage.DISCONNECT_REQUEST,
                 ScMessage.DISCONNECT_ACK, ScMessage.HEARTBEAT_REQUEST, ScMessage.HEARTBEAT_ACK ->
                    need(p.length == 0, UNEXPECTED_DATA, f, id, broadcast, "unexpected payload");
            case ScMessage.ADDRESS_RESOLUTION_ACK ->
                    need(utf8(p), OUT_OF_RANGE, f, id, broadcast, "URIs are not UTF-8");
            case ScMessage.ADVERTISEMENT -> {
                fixed(p, ADVERTISEMENT_PAYLOAD, f, id, broadcast);
                need((p[0] & 0xFF) <= 2 && (p[1] & 0xFF) <= 1, OUT_OF_RANGE, f, id, broadcast, "status out of range");
            }
            case ScMessage.CONNECT_REQUEST, ScMessage.CONNECT_ACCEPT -> fixed(p, CONNECT_PAYLOAD, f, id, broadcast);
            case ScMessage.PROPRIETARY_MESSAGE -> {
                need(p.length > 0, PAYLOAD_EXPECTED, f, id, broadcast, "no payload");
                need(p.length >= 3, INCOMPLETE, f, id, broadcast, "vendor id and function cut short");
            }
            default -> throw fail(FUNCTION_UNKNOWN, f, id, broadcast, 0, "function " + f);
        }
    }

    private static void fixed(byte[] p, int size, int f, int id, boolean broadcast) throws ScCodecException {
        need(p.length > 0, PAYLOAD_EXPECTED, f, id, broadcast, "no payload");
        need(p.length >= size, INCOMPLETE, f, id, broadcast, "payload cut short");
        need(p.length == size, UNEXPECTED_DATA, f, id, broadcast, "extra octets after the payload");
    }

    private static void checkResult(byte[] p, int f, int id, boolean broadcast) throws ScCodecException {
        need(p.length > 0, PAYLOAD_EXPECTED, f, id, broadcast, "no payload");
        need(p.length >= 2, INCOMPLETE, f, id, broadcast, "result code missing");
        int code = p[1] & 0xFF;
        need(code <= 1, OUT_OF_RANGE, f, id, broadcast, "result code " + code);
        if (code == 0) {
            need(p.length == 2, UNEXPECTED_DATA, f, id, broadcast, "extra octets after an ACK");
        } else {
            need(p.length >= 7, INCOMPLETE, f, id, broadcast, "NAK error fields cut short");
            need(utf8(Arrays.copyOfRange(p, 7, p.length)), OUT_OF_RANGE, f, id, broadcast, "details are not UTF-8");
        }
    }

    private static void need(boolean ok, int code, int f, int id, boolean broadcast, String detail)
            throws ScCodecException {
        if (!ok) {
            throw fail(code, f, id, broadcast, 0, detail);
        }
    }

    private static boolean utf8(byte[] bytes) {
        try {
            StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes));
            return true;
        } catch (CharacterCodingException e) {
            return false;
        }
    }

    // ---- encode -------------------------------------------------------------------------------------------------

    /** Encodes a message. The options of one list are chained with the "more" bit. */
    public static byte[] encode(ScMessage m) {
        int flags = (m.hasOriginating() ? 0x08 : 0) | (m.hasDestination() ? 0x04 : 0)
                | (m.destinationOptions().isEmpty() ? 0 : 0x02) | (m.dataOptions().isEmpty() ? 0 : 0x01);
        int size = 4 + (m.hasOriginating() ? 6 : 0) + (m.hasDestination() ? 6 : 0)
                + optionsSize(m.destinationOptions()) + optionsSize(m.dataOptions()) + m.payloadLength();
        ByteBuffer b = ByteBuffer.allocate(size);
        b.put((byte) m.function()).put((byte) flags).putShort((short) m.messageId());
        if (m.hasOriginating()) {
            b.put(m.originatingRef());
        }
        if (m.hasDestination()) {
            b.put(m.destinationRef());
        }
        putOptions(b, m.destinationOptions());
        putOptions(b, m.dataOptions());
        b.put(m.payloadRef());
        return b.array();
    }

    private static int optionsSize(List<HeaderOption> options) {
        int n = 0;
        for (HeaderOption o : options) {
            n += 1 + (o.hasData() ? 2 + o.dataLength() : 0);
        }
        return n;
    }

    private static void putOptions(ByteBuffer b, List<HeaderOption> options) {
        for (int i = 0; i < options.size(); i++) {
            HeaderOption o = options.get(i);
            b.put((byte) (o.marker() | (i < options.size() - 1 ? 0x80 : 0)));
            if (o.hasData()) {
                b.putShort((short) o.dataLength());
                byte[] d = new byte[o.dataLength()];
                o.copyDataTo(d, 0);
                b.put(d);
            }
        }
    }
}
