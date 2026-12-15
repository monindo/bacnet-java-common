package com.monindo.protocol.bacnet.transport.sc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.monindo.protocol.bacnet.kb.Requirement;
import java.io.BufferedInputStream;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.Arrays;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;

/** RFC 6455 framing and the HTTP upgrade. */
class WsTest {

    private static final byte[] MASK = {0x12, 0x34, 0x56, 0x78};

    /** A frame as a client sends it (masked). */
    private static byte[] clientFrame(int opcode, boolean fin, byte[] payload) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        o.write((fin ? 0x80 : 0) | opcode);
        if (payload.length < 126) {
            o.write(0x80 | payload.length);
        } else if (payload.length <= 0xFFFF) {
            o.write(0x80 | 126);
            o.write(payload.length >> 8);
            o.write(payload.length);
        } else {
            o.write(0x80 | 127);
            for (int i = 7; i >= 0; i--) {
                o.write((int) ((long) payload.length >> (8 * i)));
            }
        }
        o.writeBytes(MASK);
        for (int i = 0; i < payload.length; i++) {
            o.write(payload[i] ^ MASK[i & 3]);
        }
        return o.toByteArray();
    }

    private static WsConnection server(byte[] input, ByteArrayOutputStream out, int max) {
        return new WsConnection(new ByteArrayInputStream(input), out, false, max);
    }

    @Test
    @Requirement("REQ-SC-036")
    void acceptKeyMatchesTheRfcSample() {
        assertThat(WsHandshake.acceptKey("dGhlIHNhbXBsZSBub25jZQ==")).isEqualTo("s3pPLMBiTxaQ9kYGzzhZRbK+xOo=");
    }

    @Test
    @Requirement("REQ-SC-036")
    void binaryMessagesOfEverySizeClassRoundTripBetweenClientAndServer() throws IOException {
        for (int n : new int[] {0, 1, 125, 126, 1600, 65535, 65536}) {
            byte[] payload = new byte[n];
            Arrays.fill(payload, (byte) 0x5A);
            ByteArrayOutputStream wire = new ByteArrayOutputStream();
            new WsConnection(new ByteArrayInputStream(new byte[0]), wire, true, 70_000).sendBinary(payload);
            WsConnection server = server(wire.toByteArray(), new ByteArrayOutputStream(), 70_000);
            assertThat(server.receive()).as("size " + n).isEqualTo(payload);
        }
    }

    @Test
    @Requirement("REQ-SC-036")
    void serverFramesAreNotMaskedAndClientsRefuseMaskedOnes() throws IOException {
        ByteArrayOutputStream wire = new ByteArrayOutputStream();
        new WsConnection(new ByteArrayInputStream(new byte[0]), wire, false, 1600).sendBinary(new byte[] {1, 2, 3});
        assertThat(wire.toByteArray()).containsExactly(0x82, 3, 1, 2, 3);
        WsConnection client = new WsConnection(new ByteArrayInputStream(wire.toByteArray()),
                new ByteArrayOutputStream(), true, 1600);
        assertThat(client.receive()).containsExactly(1, 2, 3);
        ByteArrayOutputStream reply = new ByteArrayOutputStream();
        WsConnection bad = new WsConnection(new ByteArrayInputStream(clientFrame(2, true, new byte[] {1})), reply,
                true, 1600);
        assertThatThrownBy(bad::receive).isInstanceOf(ScTransportException.class);
        assertThat(closeStatus(reply)).isEqualTo(1002);
    }

    @Test
    @Requirement("REQ-SC-036")
    void fragmentedMessagesAreReassembled() throws IOException {
        ByteArrayOutputStream in = new ByteArrayOutputStream();
        in.writeBytes(clientFrame(2, false, new byte[] {1, 2}));
        in.writeBytes(clientFrame(9, true, new byte[] {7})); // a ping between fragments
        in.writeBytes(clientFrame(0, true, new byte[] {3}));
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        assertThat(server(in.toByteArray(), out, 1600).receive()).containsExactly(1, 2, 3);
        assertThat(out.toByteArray()).containsExactly(0x8A, 1, 7); // the pong, unmasked
    }

    @Test
    @Requirement("REQ-SC-036")
    void aTextFrameClosesWithStatus1003() {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        WsConnection ws = server(clientFrame(1, true, "hi".getBytes()), out, 1600);
        assertThatThrownBy(ws::receive).isInstanceOf(ScTransportException.class)
                .satisfies(e -> assertThat(((ScTransportException) e).errorCode()).isEqualTo(172));
        assertThat(closeStatus(out)).isEqualTo(1003);
    }

    @Test
    @Requirement("REQ-SC-036")
    void protocolViolationsCloseWithTheMatchingStatus() {
        // unmasked frame from a client
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        assertThatThrownBy(server(new byte[] {(byte) 0x82, 1, 9}, out, 1600)::receive)
                .isInstanceOf(ScTransportException.class);
        assertThat(closeStatus(out)).isEqualTo(1002);
        // reserved bit
        out = new ByteArrayOutputStream();
        byte[] rsv = clientFrame(2, true, new byte[] {1});
        rsv[0] |= 0x40;
        assertThatThrownBy(server(rsv, out, 1600)::receive).isInstanceOf(ScTransportException.class);
        assertThat(closeStatus(out)).isEqualTo(1002);
        // continuation with nothing to continue
        out = new ByteArrayOutputStream();
        assertThatThrownBy(server(clientFrame(0, true, new byte[] {1}), out, 1600)::receive)
                .isInstanceOf(ScTransportException.class);
        assertThat(closeStatus(out)).isEqualTo(1002);
        // a fragmented control frame
        out = new ByteArrayOutputStream();
        assertThatThrownBy(server(clientFrame(9, false, new byte[0]), out, 1600)::receive)
                .isInstanceOf(ScTransportException.class);
        assertThat(closeStatus(out)).isEqualTo(1002);
    }

    @Test
    @Requirement({"REQ-SC-020", "REQ-SC-036"})
    void aMessageAboveTheMaximumIsDiscardedAndTheNextOneDelivered() throws IOException {
        ByteArrayOutputStream in = new ByteArrayOutputStream();
        in.writeBytes(clientFrame(2, true, new byte[2000]));
        in.writeBytes(clientFrame(2, true, new byte[] {9}));
        WsConnection ws = server(in.toByteArray(), new ByteArrayOutputStream(), 1600);
        assertThat(ws.receive()).containsExactly(9);
        assertThat(ws.oversizeDropped()).isEqualTo(1);
    }

    @Test
    @Requirement({"REQ-SC-020", "REQ-SC-036"})
    void aFrameBeyondTheHardLimitClosesWithStatus1009() {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] header = {(byte) 0x82, (byte) (0x80 | 126), (byte) 0xFF, (byte) 0xFF, 0, 0, 0, 0};
        // 65535 is allowed; a 64-bit length of 70000 is not
        byte[] big = new byte[] {(byte) 0x82, (byte) (0x80 | 127), 0, 0, 0, 0, 0, 1, 0x11, 0x70, 0, 0, 0, 0};
        assertThat(header).isNotNull();
        assertThatThrownBy(server(big, out, 1600)::receive).isInstanceOf(ScTransportException.class);
        assertThat(closeStatus(out)).isEqualTo(1009);
    }

    @Test
    @Requirement("REQ-SC-036")
    void aCloseFrameIsAnsweredAndEndsTheStream() throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        WsConnection ws = server(clientFrame(8, true, new byte[] {0x03, (byte) 0xE8}), out, 1600);
        assertThatThrownBy(ws::receive).isInstanceOf(WsClosedException.class)
                .satisfies(e -> assertThat(((WsClosedException) e).status()).isEqualTo(1000));
        assertThat(ws.peerCloseStatus()).isEqualTo(1000);
        assertThat(closeStatus(out)).isEqualTo(1000);
    }

    private static int closeStatus(ByteArrayOutputStream out) {
        byte[] b = out.toByteArray();
        assertThat(b.length).as("a close frame was sent").isGreaterThanOrEqualTo(4);
        assertThat(b[0] & 0x0F).isEqualTo(8);
        boolean masked = (b[1] & 0x80) != 0;
        int at = masked ? 6 : 2;
        int hi = masked ? b[at] ^ b[2] : b[at];
        int lo = masked ? b[at + 1] ^ b[3] : b[at + 1];
        return ((hi & 0xFF) << 8) | (lo & 0xFF);
    }

    // ---- HTTP upgrade -------------------------------------------------------------------------------------------

    private interface ServerSide {
        void run(BufferedInputStream in, java.io.OutputStream out) throws IOException;
    }

    private static void upgrade(String clientSubprotocol, String serverSubprotocol) throws Exception {
        try (ServerSocket ss = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            CompletableFuture<Void> server = CompletableFuture.runAsync(() -> {
                try (Socket s = ss.accept()) {
                    WsHandshake.server(new BufferedInputStream(s.getInputStream()), s.getOutputStream(),
                            serverSubprotocol);
                } catch (IOException e) {
                    // the client sees the refusal
                }
            });
            try (Socket c = new Socket(InetAddress.getLoopbackAddress(), ss.getLocalPort())) {
                WsHandshake.client(new BufferedInputStream(c.getInputStream()), c.getOutputStream(), "localhost",
                        "/", clientSubprotocol);
            } finally {
                server.join();
            }
        }
    }

    @Test
    @Requirement("REQ-SC-002")
    void theUpgradeSucceedsOnTheHubSubprotocol() throws Exception {
        upgrade(WsHandshake.HUB_SUBPROTOCOL, WsHandshake.HUB_SUBPROTOCOL);
    }

    @Test
    @Requirement("REQ-SC-002")
    void aServerOfferingOnlyTheHubSubprotocolRefusesTheDirectOne() {
        assertThatThrownBy(() -> upgrade(WsHandshake.DIRECT_SUBPROTOCOL, WsHandshake.HUB_SUBPROTOCOL))
                .isInstanceOf(ScTransportException.class)
                .satisfies(e -> assertThat(((ScTransportException) e).errorCode()).isEqualTo(152)); // HTTP 400
    }

    @Test
    @Requirement("SEC-ERR-002")
    void theStatusLineOfARefusalIsNotEchoed() {
        for (String[] c : new String[][] {{"404", "HTTP status 404"}, {"Zq7#Xv9@Kj3!Wm5", "unexpected HTTP status"}}) {
            var answer = new ByteArrayInputStream(("HTTP/1.1 " + c[0] + " Zq7#Xv9\r\n\r\n").getBytes());
            assertThatThrownBy(() -> WsHandshake.client(answer, new ByteArrayOutputStream(), "localhost", "/",
                    WsHandshake.HUB_SUBPROTOCOL)).isInstanceOf(ScTransportException.class).hasMessage(c[1]);
        }
    }

    @Test
    @Requirement("REQ-SC-002")
    void anOversizedHeaderIsRefused() throws Exception {
        try (ServerSocket ss = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            CompletableFuture<Throwable> server = CompletableFuture.supplyAsync(() -> {
                try (Socket s = ss.accept()) {
                    WsHandshake.server(new BufferedInputStream(s.getInputStream()), s.getOutputStream(),
                            WsHandshake.HUB_SUBPROTOCOL);
                    return null;
                } catch (IOException e) {
                    return e;
                }
            });
            try (Socket c = new Socket(InetAddress.getLoopbackAddress(), ss.getLocalPort())) {
                c.getOutputStream().write(("GET / HTTP/1.1\r\nX: " + "a".repeat(20_000)).getBytes());
                c.getOutputStream().flush();
                assertThat(server.get()).isInstanceOf(ScTransportException.class);
            }
        }
    }
}
