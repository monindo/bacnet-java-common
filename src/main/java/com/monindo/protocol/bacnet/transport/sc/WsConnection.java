package com.monindo.protocol.bacnet.transport.sc;

import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.SecureRandom;
import java.util.Arrays;

/**
 * An established WebSocket connection (RFC 6455) carrying binary messages: framing, masking, fragmentation, ping/pong
 * and close. A client masks every frame it sends and expects unmasked frames; a server the opposite. Only
 * {@link #receive()} reads, and one thread must call it; any thread may send.
 *
 * <p>A text frame ends the connection with status 1003 (BACnet/SC: WEBSOCKET_DATA_NOT_ACCEPTED), a protocol violation
 * with 1002, a message above {@link #HARD_LIMIT} with 1009. A message above the caller's {@code maxMessage} but below
 * the hard limit is read and discarded (Annex AB.7.5.3), and counted.
 */
public final class WsConnection implements AutoCloseable {

    /** Largest message read at all; above it the connection is closed with status 1009. */
    public static final int HARD_LIMIT = 64 * 1024;

    static final int CLOSE_NORMAL = 1000;
    static final int CLOSE_PROTOCOL = 1002;
    static final int CLOSE_DATA_NOT_ACCEPTED = 1003;
    static final int CLOSE_TOO_LONG = 1009;

    private static final int OP_CONTINUATION = 0x0;
    private static final int OP_TEXT = 0x1;
    private static final int OP_BINARY = 0x2;
    private static final int OP_CLOSE = 0x8;
    private static final int OP_PING = 0x9;
    private static final int OP_PONG = 0xA;

    private static final SecureRandom RANDOM = new SecureRandom();

    private final InputStream in;
    private final OutputStream out;
    private final boolean client;
    private final int maxMessage;
    private final Object writeLock = new Object();
    private volatile boolean closeSent;
    private volatile int closeStatus = -1;
    private final java.util.concurrent.atomic.AtomicLong oversizeDropped = new java.util.concurrent.atomic.AtomicLong();
    private volatile long lastDataFrame;

    /**
     * @param in the stream after the HTTP upgrade (buffered input that already consumed the headers)
     * @param maxMessage the largest binary message delivered (the receiver's maximum BVLC length)
     */
    public WsConnection(InputStream in, OutputStream out, boolean client, int maxMessage) {
        this.in = in;
        this.out = out;
        this.client = client;
        this.maxMessage = maxMessage;
    }

    /** Messages discarded for exceeding the maximum BVLC length. */
    public long oversizeDropped() {
        return oversizeDropped.get();
    }

    /** The status of the close frame received from the peer, or -1. */
    public int peerCloseStatus() {
        return closeStatus;
    }

    /** {@code System.nanoTime()} of the last data frame received. */
    public long lastDataFrameNanos() {
        return lastDataFrame;
    }

    /**
     * Reads the next binary message. Pings are answered, pongs ignored. Throws {@link WsClosedException} when the peer
     * closed (the close is answered), another {@link IOException} on a protocol violation (after sending the matching
     * close status) or when the stream ends.
     */
    public byte[] receive() throws IOException {
        byte[] message = null;
        int messageLength = 0;
        boolean discarding = false;
        boolean inMessage = false;
        while (true) {
            int b0 = in.read();
            if (b0 < 0) {
                throw new EOFException("connection closed without a close frame");
            }
            int b1 = readByte();
            boolean fin = (b0 & 0x80) != 0;
            int opcode = b0 & 0x0F;
            if ((b0 & 0x70) != 0) {
                throw violation(CLOSE_PROTOCOL, "reserved bits set");
            }
            boolean masked = (b1 & 0x80) != 0;
            if (masked == client) {
                throw violation(CLOSE_PROTOCOL, client ? "masked frame from a server" : "unmasked frame from a client");
            }
            long length = b1 & 0x7F;
            if (length == 126) {
                length = (readByte() << 8) | readByte();
            } else if (length == 127) {
                length = 0;
                for (int i = 0; i < 8; i++) {
                    length = (length << 8) | readByte();
                }
                if (length < 0) {
                    throw violation(CLOSE_TOO_LONG, "frame length");
                }
            }
            boolean control = (opcode & 0x08) != 0;
            if (control && (!fin || length > 125)) {
                throw violation(CLOSE_PROTOCOL, "fragmented or oversized control frame");
            }
            if (length > HARD_LIMIT) {
                throw violation(CLOSE_TOO_LONG, "frame of " + length + " octets");
            }
            byte[] mask = null;
            if (masked) {
                mask = in.readNBytes(4);
                if (mask.length < 4) {
                    throw new EOFException("cut short");
                }
            }
            byte[] payload = in.readNBytes((int) length);
            if (payload.length < length) {
                throw new EOFException("frame cut short");
            }
            if (mask != null) {
                for (int i = 0; i < payload.length; i++) {
                    payload[i] ^= mask[i & 3];
                }
            }
            switch (opcode) {
                case OP_PING -> writeFrame(OP_PONG, payload);
                case OP_PONG -> {
                    // never relied on, never counted as activity
                }
                case OP_CLOSE -> {
                    closeStatus = payload.length >= 2 ? ((payload[0] & 0xFF) << 8) | (payload[1] & 0xFF) : 1005;
                    if (!closeSent) {
                        sendClose(closeStatus == 1005 ? CLOSE_NORMAL : closeStatus);
                    }
                    throw new WsClosedException(closeStatus);
                }
                case OP_TEXT -> throw violation(CLOSE_DATA_NOT_ACCEPTED, "text frame");
                case OP_BINARY, OP_CONTINUATION -> {
                    if ((opcode == OP_BINARY) == inMessage) {
                        throw violation(CLOSE_PROTOCOL, "bad fragment sequence");
                    }
                    inMessage = !fin;
                    lastDataFrame = System.nanoTime();
                    messageLength += payload.length;
                    if (messageLength > HARD_LIMIT) {
                        throw violation(CLOSE_TOO_LONG, "message too long");
                    }
                    if (!discarding && messageLength > maxMessage) {
                        discarding = true;
                        message = null;
                    }
                    if (!discarding) {
                        message = message == null ? payload : concat(message, payload);
                    }
                    if (fin) {
                        if (discarding) {
                            oversizeDropped.incrementAndGet();
                            discarding = false;
                            messageLength = 0;
                            message = null;
                            continue;
                        }
                        return message;
                    }
                }
                default -> throw violation(CLOSE_PROTOCOL, "unknown opcode " + opcode);
            }
        }
    }

    private int readByte() throws IOException {
        int v = in.read();
        if (v < 0) {
            throw new EOFException("frame cut short");
        }
        return v;
    }

    private static byte[] concat(byte[] a, byte[] b) {
        byte[] r = Arrays.copyOf(a, a.length + b.length);
        System.arraycopy(b, 0, r, a.length, b.length);
        return r;
    }

    private IOException violation(int status, String why) {
        try {
            sendClose(status);
        } catch (IOException e) {
            // the connection is being torn down anyway
        }
        return new ScTransportException(status == CLOSE_DATA_NOT_ACCEPTED ? 172 : status == CLOSE_TOO_LONG ? 176 : 171,
                "WebSocket: " + why);
    }

    /** Sends one binary message. */
    public void sendBinary(byte[] message) throws IOException {
        writeFrame(OP_BINARY, message);
    }

    /** Sends a close frame with {@code status}; no data frame follows. */
    public void sendClose(int status) throws IOException {
        synchronized (writeLock) {
            if (closeSent) {
                return;
            }
            closeSent = true;
        }
        writeFrame(OP_CLOSE, new byte[] {(byte) (status >> 8), (byte) status});
    }

    private void writeFrame(int opcode, byte[] payload) throws IOException {
        int n = payload.length;
        int header = 2 + (n < 126 ? 0 : n <= 0xFFFF ? 2 : 8) + (client ? 4 : 0);
        byte[] frame = new byte[header + n];
        frame[0] = (byte) (0x80 | opcode);
        int pos = 1;
        int maskBit = client ? 0x80 : 0;
        if (n < 126) {
            frame[pos++] = (byte) (maskBit | n);
        } else if (n <= 0xFFFF) {
            frame[pos++] = (byte) (maskBit | 126);
            frame[pos++] = (byte) (n >> 8);
            frame[pos++] = (byte) n;
        } else {
            frame[pos++] = (byte) (maskBit | 127);
            for (int i = 7; i >= 0; i--) {
                frame[pos++] = (byte) ((long) n >> (8 * i));
            }
        }
        if (client) {
            byte[] mask = new byte[4];
            RANDOM.nextBytes(mask);
            System.arraycopy(mask, 0, frame, pos, 4);
            pos += 4;
            for (int i = 0; i < n; i++) {
                frame[pos + i] = (byte) (payload[i] ^ mask[i & 3]);
            }
        } else {
            System.arraycopy(payload, 0, frame, pos, n);
        }
        synchronized (writeLock) {
            out.write(frame);
            out.flush();
        }
        Arrays.fill(frame, (byte) 0);
    }

    @Override
    public void close() {
        try {
            in.close();
        } catch (IOException e) {
            // already closed
        }
        try {
            out.close();
        } catch (IOException e) {
            // already closed
        }
    }
}
