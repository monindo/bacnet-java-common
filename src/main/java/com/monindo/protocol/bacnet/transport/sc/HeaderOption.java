package com.monindo.protocol.bacnet.transport.sc;

import java.util.Arrays;

/**
 * One BVLC-SC header option (Annex AB.2.3): a type 1..31, the must-understand flag, and optional header data.
 * Immutable.
 */
public final class HeaderOption {

    /** Secure Path (data option on Encapsulated-NPDU; no header data). */
    public static final int SECURE_PATH = 1;
    /** Proprietary: header data is vendor id (2), option type (1), data. */
    public static final int PROPRIETARY = 31;

    private final int type;
    private final boolean mustUnderstand;
    private final byte[] data;

    /** @param data the header data, or {@code null} when the header-data flag is clear */
    public HeaderOption(int type, boolean mustUnderstand, byte[] data) {
        if (type < 1 || type > 31) {
            throw new IllegalArgumentException("option type out of range 1..31: " + type);
        }
        this.type = type;
        this.mustUnderstand = mustUnderstand;
        this.data = data == null ? null : data.clone();
    }

    /** Secure Path as a sender writes it: must-understand set, no data ({@code 0x41}). */
    public static HeaderOption securePath() {
        return new HeaderOption(SECURE_PATH, true, null);
    }

    public int type() {
        return type;
    }

    public boolean mustUnderstand() {
        return mustUnderstand;
    }

    /** The header data (a copy), or {@code null} when absent. */
    public byte[] data() {
        return data == null ? null : data.clone();
    }

    boolean hasData() {
        return data != null;
    }

    int dataLength() {
        return data == null ? 0 : data.length;
    }

    void copyDataTo(byte[] out, int at) {
        System.arraycopy(data, 0, out, at, data.length);
    }

    /** The marker octet without the "more options follow" bit. */
    int marker() {
        return (mustUnderstand ? 0x40 : 0) | (data != null ? 0x20 : 0) | type;
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof HeaderOption h && h.type == type && h.mustUnderstand == mustUnderstand
                && Arrays.equals(h.data, data);
    }

    @Override
    public int hashCode() {
        return 31 * (31 * type + Boolean.hashCode(mustUnderstand)) + Arrays.hashCode(data);
    }

    @Override
    public String toString() {
        return "option(type " + type + (mustUnderstand ? ", must understand" : "")
                + (data == null ? "" : ", " + data.length + " octets") + ")";
    }
}
