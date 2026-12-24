package com.monindo.protocol.bacnet.transport.sc;

import java.io.IOException;
import java.net.Socket;

/**
 * Closes the TLS sockets of BACnet/SC in a bounded time. Without a linger time, {@code SSLSocket.close()} waits for a
 * write in progress, to send its close_notify after it. A peer that no longer reads would then block the thread that
 * closes until TCP gives up, which takes many minutes.
 */
public final class ScSockets {

    private static final int LINGER_SECONDS = 1;

    private ScSockets() {
    }

    /** Closes a socket with a close_notify. Waits about one second at most for a write in progress. */
    public static void closeQuietly(Socket s) {
        close(s, LINGER_SECONDS);
    }

    /** Closes a socket at once: a write in progress fails, and what TCP did not send is lost. */
    public static void abort(Socket s) {
        close(s, 0);
    }

    private static void close(Socket s, int linger) {
        if (s == null) {
            return;
        }
        try {
            s.setSoLinger(true, linger);
        } catch (IOException e) {
            // already closed
        }
        try {
            s.close();
        } catch (IOException e) {
            // already closed
        }
    }
}
