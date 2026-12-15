package com.monindo.protocol.bacnet.codec;

import java.util.Arrays;

/**
 * Growable output buffer with a hard capacity. Writing past the capacity throws {@link EncodeException}, so a
 * caller can never build a PDU larger than the limit it chose.
 */
public final class ByteWriter {

    private byte[] buf;
    private int size;
    private final int capacity;

    public ByteWriter(int capacity) {
        if (capacity <= 0) {
            throw new IllegalArgumentException("capacity must be positive");
        }
        this.capacity = capacity;
        this.buf = new byte[Math.min(capacity, 256)];
    }

    private void ensure(int extra) {
        int needed = size + extra;
        if (extra < 0 || needed > capacity || needed < 0) {
            throw new EncodeException("encoding exceeds " + capacity + " octets");
        }
        if (needed > buf.length) {
            buf = Arrays.copyOf(buf, Math.min(capacity, Math.max(needed, buf.length * 2)));
        }
    }

    public ByteWriter u8(int v) {
        ensure(1);
        buf[size++] = (byte) v;
        return this;
    }

    public ByteWriter u16(int v) {
        ensure(2);
        buf[size++] = (byte) (v >>> 8);
        buf[size++] = (byte) v;
        return this;
    }

    public ByteWriter u32(long v) {
        ensure(4);
        buf[size++] = (byte) (v >>> 24);
        buf[size++] = (byte) (v >>> 16);
        buf[size++] = (byte) (v >>> 8);
        buf[size++] = (byte) v;
        return this;
    }

    /** The low {@code n} octets of {@code v}, big-endian. */
    public ByteWriter bigEndian(long v, int n) {
        ensure(n);
        for (int i = n - 1; i >= 0; i--) {
            buf[size++] = (byte) (v >>> (8 * i));
        }
        return this;
    }

    public ByteWriter bytes(byte[] b) {
        return bytes(b, 0, b.length);
    }

    public ByteWriter bytes(byte[] b, int off, int len) {
        ensure(len);
        System.arraycopy(b, off, buf, size, len);
        size += len;
        return this;
    }

    public int size() {
        return size;
    }

    public byte[] toByteArray() {
        return Arrays.copyOf(buf, size);
    }

    /** Overwrites the buffer with zeros and empties it, for encodings that carried a secret. */
    public void wipe() {
        Arrays.fill(buf, (byte) 0);
        size = 0;
    }
}
