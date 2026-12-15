package com.monindo.protocol.bacnet.transport.sc;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;

/**
 * The HTTP/1.1 upgrade of a WebSocket (RFC 6455 §4), client and server side, with bounded header size. The streams
 * must be buffered: the handshake reads byte by byte and must not consume the first WebSocket frame.
 */
public final class WsHandshake {

    /** Sub-protocol of hub connections. */
    public static final String HUB_SUBPROTOCOL = "hub.bsc.bacnet.org";
    /** Sub-protocol of direct connections. */
    public static final String DIRECT_SUBPROTOCOL = "dc.bsc.bacnet.org";

    private static final String GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11";
    private static final int MAX_HEADER = 8 * 1024;
    private static final SecureRandom RANDOM = new SecureRandom();

    // ErrorCode values (Annex AB.7.5.1)
    private static final int HTTP_UNEXPECTED_RESPONSE_CODE = 152;
    private static final int HTTP_RESPONSE_SYNTAX_ERROR = 157;
    private static final int HTTP_RESPONSE_MISSING_HEADER = 159;
    private static final int HTTP_WEBSOCKET_HEADER_ERROR = 160;

    private WsHandshake() {
    }

    /** {@code Sec-WebSocket-Accept} for a key (RFC 6455 §4.2.2). */
    public static String acceptKey(String key) {
        try {
            MessageDigest sha1 = MessageDigest.getInstance("SHA-1");
            return Base64.getEncoder().encodeToString(sha1.digest((key + GUID).getBytes(StandardCharsets.US_ASCII)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-1 unavailable", e);
        }
    }

    /**
     * Client side: sends the upgrade request offering exactly {@code subprotocol} and validates the 101 answer.
     *
     * @param hostHeader the Host header value ({@code host} or {@code host:port})
     */
    public static void client(InputStream in, OutputStream out, String hostHeader, String path, String subprotocol)
            throws IOException {
        byte[] nonce = new byte[16];
        RANDOM.nextBytes(nonce);
        String key = Base64.getEncoder().encodeToString(nonce);
        String request = "GET " + path + " HTTP/1.1\r\n"
                + "Host: " + hostHeader + "\r\n"
                + "Upgrade: websocket\r\n"
                + "Connection: Upgrade\r\n"
                + "Sec-WebSocket-Key: " + key + "\r\n"
                + "Sec-WebSocket-Version: 13\r\n"
                + "Sec-WebSocket-Protocol: " + subprotocol + "\r\n\r\n";
        out.write(request.getBytes(StandardCharsets.US_ASCII));
        out.flush();
        String head = readHead(in);
        int lineEnd = head.indexOf("\r\n");
        String status = lineEnd < 0 ? head : head.substring(0, lineEnd);
        String[] parts = status.split(" ", 3);
        if (parts.length < 2 || !parts[0].startsWith("HTTP/1.")) {
            throw new ScTransportException(HTTP_RESPONSE_SYNTAX_ERROR, "malformed HTTP status line");
        }
        if (!"101".equals(parts[1])) {
            // only a three-digit status code is repeated, never other peer text (SEC-ERR-002)
            throw new ScTransportException(HTTP_UNEXPECTED_RESPONSE_CODE,
                    parts[1].matches("[0-9]{3}") ? "HTTP status " + parts[1] : "unexpected HTTP status");
        }
        Map<String, String> headers = headers(head);
        if (!Ascii.equalsIgnoreCase("websocket", headers.getOrDefault("upgrade", ""))
                || !Ascii.lower(headers.getOrDefault("connection", "")).contains("upgrade")) {
            throw new ScTransportException(HTTP_RESPONSE_MISSING_HEADER, "answer lacks Upgrade/Connection headers");
        }
        if (!acceptKey(key).equals(headers.get("sec-websocket-accept"))) {
            throw new ScTransportException(HTTP_WEBSOCKET_HEADER_ERROR, "Sec-WebSocket-Accept does not match");
        }
        if (!subprotocol.equals(headers.get("sec-websocket-protocol"))) {
            throw new ScTransportException(HTTP_WEBSOCKET_HEADER_ERROR, "the server did not select " + subprotocol);
        }
    }

    /**
     * Server side: reads the upgrade request and answers 101 when it offers {@code subprotocol}; otherwise answers 400
     * and throws.
     */
    public static void server(InputStream in, OutputStream out, String subprotocol) throws IOException {
        String head;
        try {
            head = readHead(in);
        } catch (IOException e) {
            reject(out);
            throw e;
        }
        String line = head.substring(0, Math.max(0, head.indexOf("\r\n")));
        Map<String, String> h = headers(head);
        String[] parts = line.split(" ");
        boolean ok = parts.length == 3 && "GET".equals(parts[0]) && "HTTP/1.1".equals(parts[2])
                && Ascii.equalsIgnoreCase("websocket", h.getOrDefault("upgrade", ""))
                && Ascii.lower(h.getOrDefault("connection", "")).contains("upgrade")
                && "13".equals(h.get("sec-websocket-version"))
                && validKey(h.get("sec-websocket-key"))
                && offers(h.get("sec-websocket-protocol"), subprotocol);
        if (!ok) {
            reject(out);
            throw new ScTransportException(HTTP_WEBSOCKET_HEADER_ERROR, "not an acceptable WebSocket upgrade");
        }
        String response = "HTTP/1.1 101 Switching Protocols\r\n"
                + "Upgrade: websocket\r\n"
                + "Connection: Upgrade\r\n"
                + "Sec-WebSocket-Accept: " + acceptKey(h.get("sec-websocket-key")) + "\r\n"
                + "Sec-WebSocket-Protocol: " + subprotocol + "\r\n\r\n";
        out.write(response.getBytes(StandardCharsets.US_ASCII));
        out.flush();
    }

    private static boolean validKey(String key) {
        if (key == null) {
            return false;
        }
        try {
            return Base64.getDecoder().decode(key).length == 16;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private static boolean offers(String header, String subprotocol) {
        if (header == null) {
            return false;
        }
        for (String p : header.split(",")) {
            if (p.trim().equals(subprotocol)) {
                return true;
            }
        }
        return false;
    }

    private static void reject(OutputStream out) {
        try {
            out.write("HTTP/1.1 400 Bad Request\r\nConnection: close\r\nContent-Length: 0\r\n\r\n"
                    .getBytes(StandardCharsets.US_ASCII));
            out.flush();
        } catch (IOException e) {
            // the peer is gone
        }
    }

    /** Reads up to the blank line, byte by byte, bounded. */
    private static String readHead(InputStream in) throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream(256);
        int state = 0;
        while (state < 4) {
            int c = in.read();
            if (c < 0) {
                throw new ScTransportException(HTTP_RESPONSE_SYNTAX_ERROR, "connection closed during the upgrade");
            }
            if (buf.size() >= MAX_HEADER) {
                throw new ScTransportException(HTTP_RESPONSE_SYNTAX_ERROR, "HTTP header too large");
            }
            buf.write(c);
            state = (c == '\r' && (state == 0 || state == 2)) ? state + 1 : (c == '\n' && (state == 1 || state == 3))
                    ? state + 1 : (c == '\r' ? 1 : 0);
        }
        return buf.toString(StandardCharsets.ISO_8859_1);
    }

    private static Map<String, String> headers(String head) {
        Map<String, String> out = new HashMap<>();
        String[] lines = head.split("\r\n");
        for (int i = 1; i < lines.length; i++) {
            int colon = lines[i].indexOf(':');
            if (colon > 0) {
                String name = Ascii.lower(lines[i].substring(0, colon).trim());
                String value = lines[i].substring(colon + 1).trim();
                out.merge(name, value, (a, b) -> a + ", " + b);
            }
        }
        return out;
    }
}
