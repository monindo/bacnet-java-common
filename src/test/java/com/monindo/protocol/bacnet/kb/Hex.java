package com.monindo.protocol.bacnet.kb;

import java.util.HexFormat;

/** Hex helpers for tests. */
public final class Hex {
    private static final HexFormat HEX = HexFormat.of();

    private Hex() {
    }

    public static byte[] bytes(String hex) {
        return HEX.parseHex(hex.replace(" ", ""));
    }

    public static String hex(byte[] b) {
        return HEX.formatHex(b);
    }
}
