package com.monindo.protocol.bacnet.codec;

import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.RejectReason;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.Charset;
import java.nio.charset.CoderResult;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.OptionalLong;

/**
 * Strict reader of service parameters: each call expects the next tag of a known production and fails with the
 * reject reason a server would use (missing parameter, wrong tag, trailing data).
 */
public final class ParamReader {

    private final ByteReader r;
    private final DecodeLimits limits;
    private Tag peeked;

    public ParamReader(byte[] parameters, DecodeLimits limits) {
        this(new ByteReader(parameters), limits);
    }

    public ParamReader(ByteReader r, DecodeLimits limits) {
        this.r = r;
        this.limits = limits;
    }

    /** The next tag header without consuming it, or {@code null} at the end. */
    public Tag peek() throws DecodeException {
        if (peeked == null && r.hasRemaining()) {
            peeked = TagCodec.read(r);
        }
        return peeked;
    }

    public boolean atEnd() throws DecodeException {
        return peek() == null;
    }

    public boolean nextIsContext(int n) throws DecodeException {
        Tag t = peek();
        return t != null && t.isContextPrimitive(n);
    }

    public boolean nextIsOpening(int n) throws DecodeException {
        Tag t = peek();
        return t != null && t.isOpening(n);
    }

    public boolean nextIsClosing(int n) throws DecodeException {
        Tag t = peek();
        return t != null && t.isClosing(n);
    }

    private Tag take(String what) throws DecodeException {
        Tag t = peek();
        if (t == null) {
            throw new DecodeException(RejectReason.MISSING_REQUIRED_PARAMETER, "missing " + what);
        }
        peeked = null;
        return t;
    }

    private Tag takeContext(int n, String what) throws DecodeException {
        Tag t = take(what);
        if (!t.isContextPrimitive(n)) {
            throw new DecodeException(RejectReason.INVALID_TAG, "expected context tag " + n + " (" + what + ")");
        }
        return t;
    }

    public long contextUnsigned(int n, String what) throws DecodeException {
        Tag t = takeContext(n, what);
        return ValueCodec.integer(r, t.length(), false);
    }

    public OptionalLong optionalContextUnsigned(int n, String what) throws DecodeException {
        return nextIsContext(n) ? OptionalLong.of(contextUnsigned(n, what)) : OptionalLong.empty();
    }

    public long contextEnumerated(int n, String what) throws DecodeException {
        return contextUnsigned(n, what);
    }

    public ObjectIdentifier contextObjectId(int n, String what) throws DecodeException {
        Tag t = takeContext(n, what);
        if (t.length() != 4) {
            throw new DecodeException(RejectReason.INVALID_PARAMETER_DATA_TYPE, what + " is not 4 octets");
        }
        return ObjectIdentifier.fromEncoded((int) r.u32());
    }

    public boolean contextBoolean(int n, String what) throws DecodeException {
        Tag t = takeContext(n, what);
        if (t.length() != 1) {
            throw new DecodeException(RejectReason.INVALID_PARAMETER_DATA_TYPE, what + " is not 1 octet");
        }
        int v = r.u8();
        if (v > 1) {
            throw new DecodeException(RejectReason.PARAMETER_OUT_OF_RANGE, what + " is not 0 or 1");
        }
        return v == 1;
    }

    public float contextReal(int n, String what) throws DecodeException {
        Tag t = takeContext(n, what);
        if (t.length() != 4) {
            throw new DecodeException(RejectReason.INVALID_PARAMETER_DATA_TYPE, what + " is not 4 octets");
        }
        return Float.intBitsToFloat((int) r.u32());
    }

    public BACnetValue.CharacterString contextCharacterString(int n, String what) throws DecodeException {
        Tag t = takeContext(n, what);
        return characterString(t, what);
    }

    private BACnetValue.CharacterString characterString(Tag t, String what) throws DecodeException {
        if (t.length() < 1) {
            throw new DecodeException(RejectReason.INVALID_PARAMETER_DATA_TYPE, what + " without charset octet");
        }
        int charset = r.u8();
        return BACnetValue.CharacterString.fromEncoded(charset, r.bytes(t.length() - 1L));
    }

    /**
     * A context-tagged CharacterString decoded straight into a {@code char[]}, for secrets such as the
     * DeviceCommunicationControl and ReinitializeDevice passwords: no {@link String} is built and the intermediate
     * buffers are cleared; the caller clears the returned array after use. Character sets: UTF-8 (0) and
     * ISO 8859-1 (5); any other, an empty string or more than {@code maxChars} characters give
     * {@code parameter-out-of-range}. The declared length is checked before any allocation; no message carries the
     * string's octets.
     */
    public char[] contextCharacterStringChars(int n, int maxChars, String what) throws DecodeException {
        Tag t = takeContext(n, what);
        if (t.length() < 1) {
            throw new DecodeException(RejectReason.INVALID_PARAMETER_DATA_TYPE, what + " without charset octet");
        }
        long octets = t.length() - 1L;
        if (octets < 1 || octets > 4L * maxChars) {
            throw new DecodeException(RejectReason.PARAMETER_OUT_OF_RANGE, what + " length out of range");
        }
        int charset = r.u8();
        Charset cs = switch (charset) {
            case 0 -> StandardCharsets.UTF_8;
            case 5 -> StandardCharsets.ISO_8859_1;
            default -> throw new DecodeException(RejectReason.PARAMETER_OUT_OF_RANGE,
                    what + " character set " + charset + " not supported");
        };
        byte[] raw = r.bytes(octets);
        CharBuffer chars = CharBuffer.allocate(raw.length);
        try {
            CoderResult result = cs.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(raw), chars, true);
            if (result.isError()) {
                throw new DecodeException(RejectReason.INVALID_PARAMETER_DATA_TYPE, what + " is not valid text");
            }
            if (chars.position() > maxChars) {
                throw new DecodeException(RejectReason.PARAMETER_OUT_OF_RANGE,
                        what + " longer than " + maxChars + " characters");
            }
            char[] out = new char[chars.position()];
            chars.flip();
            chars.get(out);
            return out;
        } finally {
            Arrays.fill(raw, (byte) 0);
            Arrays.fill(chars.array(), '\0');
        }
    }

    /** An application-tagged Date. */
    public BACnetValue.Date applicationDate(String what) throws DecodeException {
        return (BACnetValue.Date) ValueCodec.decodeApplication(takeApplication(Tag.DATE, what), r);
    }

    /** An application-tagged Time. */
    public BACnetValue.Time applicationTime(String what) throws DecodeException {
        return (BACnetValue.Time) ValueCodec.decodeApplication(takeApplication(Tag.TIME, what), r);
    }

    public void opening(int n, String what) throws DecodeException {
        Tag t = take(what);
        if (!t.isOpening(n)) {
            throw new DecodeException(RejectReason.INVALID_TAG, "expected opening tag " + n + " (" + what + ")");
        }
    }

    public void closing(int n, String what) throws DecodeException {
        Tag t = take(what);
        if (!t.isClosing(n)) {
            throw new DecodeException(RejectReason.INVALID_TAG, "expected closing tag " + n + " (" + what + ")");
        }
    }

    /** Opening tag {@code n}, the values inside, and its closing tag. */
    public List<BACnetValue> constructed(int n, String what) throws DecodeException {
        opening(n, what);
        return ValueCodec.decodeUntilClosing(r, n, limits);
    }

    /** One application-tagged primitive of any datatype. */
    public BACnetValue applicationValue(String what) throws DecodeException {
        Tag t = take(what);
        if (t.context() || !t.isPrimitive()) {
            throw new DecodeException(RejectReason.INVALID_TAG, "expected an application tag (" + what + ")");
        }
        return ValueCodec.decodeApplication(t, r);
    }

    private Tag takeApplication(int datatype, String what) throws DecodeException {
        Tag t = take(what);
        if (!t.isApplication(datatype)) {
            throw new DecodeException(RejectReason.INVALID_PARAMETER_DATA_TYPE,
                    "expected application tag " + datatype + " (" + what + ")");
        }
        return t;
    }

    public long applicationUnsigned(String what) throws DecodeException {
        return ValueCodec.integer(r, takeApplication(Tag.UNSIGNED, what).length(), false);
    }

    public long applicationEnumerated(String what) throws DecodeException {
        return ValueCodec.integer(r, takeApplication(Tag.ENUMERATED, what).length(), false);
    }

    public ObjectIdentifier applicationObjectId(String what) throws DecodeException {
        Tag t = takeApplication(Tag.OBJECT_IDENTIFIER, what);
        if (t.length() != 4) {
            throw new DecodeException(RejectReason.INVALID_PARAMETER_DATA_TYPE, what + " is not 4 octets");
        }
        return ObjectIdentifier.fromEncoded((int) r.u32());
    }

    public BACnetValue.CharacterString applicationCharacterString(String what) throws DecodeException {
        return characterString(takeApplication(Tag.CHARACTER_STRING, what), what);
    }

    /** {@code true} when the next tag is an application primitive of {@code datatype}. */
    public boolean nextIsApplication(int datatype) throws DecodeException {
        Tag t = peek();
        return t != null && t.isApplication(datatype);
    }

    /** An application-tagged primitive of the given datatype ({@link Tag#SIGNED}, {@link Tag#OCTET_STRING}, ...). */
    public BACnetValue application(int datatype, String what) throws DecodeException {
        return ValueCodec.decodeApplication(takeApplication(datatype, what), r);
    }

    public long applicationSigned(String what) throws DecodeException {
        return ValueCodec.integer(r, takeApplication(Tag.SIGNED, what).length(), true);
    }

    public boolean applicationBoolean(String what) throws DecodeException {
        Tag t = takeApplication(Tag.BOOLEAN, what);
        if (t.lvt() > 1) {
            throw new DecodeException(RejectReason.PARAMETER_OUT_OF_RANGE, what + " is not 0 or 1");
        }
        return t.lvt() == 1;
    }

    /**
     * A context-tagged primitive {@code n} whose content is decoded as an application {@code datatype} (for example a
     * {@code [0] Time} or a {@code [2] BACnetEventTransitionBits}). Not for BOOLEAN: use {@link #contextBoolean}.
     */
    public BACnetValue contextValue(int n, int datatype, String what) throws DecodeException {
        if (datatype == Tag.BOOLEAN) {
            throw new IllegalArgumentException("context BOOLEAN has its own reader");
        }
        Tag t = takeContext(n, what);
        return ValueCodec.decodeApplication(new Tag(datatype, false, Tag.Kind.PRIMITIVE, t.length(), t.lvt()), r);
    }

    /** Fails with {@code too-many-arguments} if anything is left. */
    public void expectEnd() throws DecodeException {
        if (!atEnd()) {
            throw new DecodeException(RejectReason.TOO_MANY_ARGUMENTS, "unexpected trailing data");
        }
    }
}
