package com.monindo.protocol.bacnet.apdu;

import java.util.Arrays;
import java.util.Objects;

/**
 * A DeviceCommunicationControl or ReinitializeDevice password (CharacterString
 * of 1..20 characters, sent in clear text on BACnet/IP). Held as a {@code char[]} that no method returns:
 * {@link #matches} compares in constant time for a given length, {@link #clear} overwrites it, and
 * {@link #toString} never shows it. The password is a configuration check, not a security control: an observer
 * of the network sees it.
 */
public final class Password {

    /** Longest password the services accept (characters). */
    public static final int MAX_CHARS = 20;

    private final char[] chars;

    private Password(char[] chars) {
        this.chars = chars;
    }

    /**
     * Takes a copy of {@code source} and overwrites {@code source} with zeros, so that a single live copy remains.
     *
     * @throws IllegalArgumentException when {@code source} is empty or longer than {@link #MAX_CHARS}
     */
    public static Password adopt(char[] source) {
        Objects.requireNonNull(source, "source");
        try {
            if (source.length < 1 || source.length > MAX_CHARS) {
                throw new IllegalArgumentException("password must have 1.." + MAX_CHARS + " characters");
            }
            return new Password(source.clone());
        } finally {
            Arrays.fill(source, '\0');
        }
    }

    /** Takes a copy of {@code source}, which stays the caller's to clear. */
    public static Password copyOf(char[] source) {
        Objects.requireNonNull(source, "source");
        if (source.length < 1 || source.length > MAX_CHARS) {
            throw new IllegalArgumentException("password must have 1.." + MAX_CHARS + " characters");
        }
        return new Password(source.clone());
    }

    /**
     * {@code true} when both passwords have the same characters. The running time depends on the lengths only,
     * not on where the first difference is. A null or cleared password never matches.
     */
    public boolean matches(Password other) {
        if (other == null || isCleared() || other.isCleared()) {
            return false;
        }
        char[] a = chars;
        char[] b = other.chars;
        int n = Math.max(a.length, b.length);
        int diff = a.length ^ b.length;
        for (int i = 0; i < n; i++) {
            char x = i < a.length ? a[i] : 0;
            char y = i < b.length ? b[i] : 0;
            diff |= x ^ y;
        }
        return diff == 0;
    }

    /** An independent copy (clearing one does not clear the other). */
    public Password copy() {
        return new Password(chars.clone());
    }

    /** Number of characters (0 after {@link #clear}). */
    public int length() {
        return isCleared() ? 0 : chars.length;
    }

    /** Overwrites the characters. The password then matches nothing that is not also cleared. */
    public void clear() {
        Arrays.fill(chars, '\0');
    }

    /** {@code true} once every character was overwritten. */
    public boolean isCleared() {
        for (char c : chars) {
            if (c != '\0') {
                return false;
            }
        }
        return true;
    }

    /** UTF-8 octets for the encoder; the caller clears them. Package-private: only {@link DeviceManagementCodec} encodes. */
    byte[] utf8() {
        java.nio.ByteBuffer bb = java.nio.charset.StandardCharsets.UTF_8.encode(java.nio.CharBuffer.wrap(chars));
        byte[] out = new byte[bb.remaining()];
        bb.get(out);
        if (bb.hasArray()) {
            Arrays.fill(bb.array(), (byte) 0);
        }
        return out;
    }

    @Override
    public String toString() {
        return "Password[****]";
    }
}
