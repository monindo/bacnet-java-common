package com.monindo.protocol.bacnet.transport.sc;

/** ASCII-only case folding for protocol tokens (header names, URI schemes): no locale, no Unicode mapping. */
public final class Ascii {

    private Ascii() {
    }

    /** {@code s} with A-Z folded to a-z and every other character unchanged. */
    public static String lower(String s) {
        StringBuilder b = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            b.append(c >= 'A' && c <= 'Z' ? (char) (c + 32) : c);
        }
        return b.toString();
    }

    /** ASCII case-insensitive equality. */
    public static boolean equalsIgnoreCase(String a, String b) {
        return lower(a).equals(lower(b));
    }
}
