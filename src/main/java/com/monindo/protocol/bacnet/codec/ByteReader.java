package com.monindo.protocol.bacnet.codec;

import com.monindo.protocol.bacnet.RejectReason;

/**
 * Bounded reader over a window {@code [position, limit)} of a byte array. Every read checks the remaining length
 * first and throws {@link DecodeException}; nothing outside the window is ever read, and no allocation is made from a
 * length that was not checked against what remains.
 */
public final class ByteReader {

    private final byte[] buf;
    private int pos;
    private final int limit;

    public ByteReader(byte[] buf) {
        this(buf, 0, buf.length);
    }

    public ByteReader(byte[] buf, int offset, int length) {
        if (offset < 0 || length < 0 || offset > buf.length - length) {
            throw new IllegalArgumentException("window outside the array");
        }
        this.buf = buf;
        this.pos = offset;
        this.limit = offset + length;
    }

    public int remaining() {
        return limit - pos;
    }

    public boolean hasRemaining() {
        return pos < limit;
    }

    public int position() {
        return pos;
    }

    private void require(long n) throws DecodeException {
        if (n < 0 || n > limit - pos) {
            throw new DecodeException(RejectReason.MISSING_REQUIRED_PARAMETER,
                    "truncated: need " + n + " octets, " + (limit - pos) + " left");
        }
    }

    /** The next octet without consuming it. */
    public int peek() throws DecodeException {
        require(1);
        return buf[pos] & 0xFF;
    }

    public int u8() throws DecodeException {
        require(1);
        return buf[pos++] & 0xFF;
    }

    public int u16() throws DecodeException {
        require(2);
        int v = ((buf[pos] & 0xFF) << 8) | (buf[pos + 1] & 0xFF);
        pos += 2;
        return v;
    }

    public long u32() throws DecodeException {
        require(4);
        long v = ((long) (buf[pos] & 0xFF) << 24) | ((buf[pos + 1] & 0xFF) << 16) | ((buf[pos + 2] & 0xFF) << 8)
                | (buf[pos + 3] & 0xFF);
        pos += 4;
        return v;
    }

    /** {@code n} octets, big-endian, unsigned, n in 1..8. */
    public long unsignedBigEndian(int n) throws DecodeException {
        if (n < 1 || n > 8) {
            throw new DecodeException(RejectReason.INVALID_PARAMETER_DATA_TYPE, "integer of " + n + " octets");
        }
        require(n);
        long v = 0;
        for (int i = 0; i < n; i++) {
            v = (v << 8) | (buf[pos++] & 0xFF);
        }
        return v;
    }

    /** {@code n} octets, big-endian, two's complement, n in 1..8. */
    public long signedBigEndian(int n) throws DecodeException {
        if (n < 1 || n > 8) {
            throw new DecodeException(RejectReason.INVALID_PARAMETER_DATA_TYPE, "integer of " + n + " octets");
        }
        require(n);
        long v = buf[pos++]; // sign-extended
        for (int i = 1; i < n; i++) {
            v = (v << 8) | (buf[pos++] & 0xFF);
        }
        return v;
    }

    /** A copy of the next {@code n} octets ({@code n} is checked against the remaining length first). */
    public byte[] bytes(long n) throws DecodeException {
        require(n);
        int len = (int) n;
        byte[] out = new byte[len];
        System.arraycopy(buf, pos, out, 0, len);
        pos += len;
        return out;
    }

    public void skip(long n) throws DecodeException {
        require(n);
        pos += (int) n;
    }

    /** A reader over the next {@code n} octets; this reader moves past them. */
    public ByteReader slice(long n) throws DecodeException {
        require(n);
        ByteReader r = new ByteReader(buf, pos, (int) n);
        pos += (int) n;
        return r;
    }

    /** A copy of every remaining octet. */
    public byte[] rest() {
        byte[] out = new byte[limit - pos];
        System.arraycopy(buf, pos, out, 0, out.length);
        pos = limit;
        return out;
    }
}
