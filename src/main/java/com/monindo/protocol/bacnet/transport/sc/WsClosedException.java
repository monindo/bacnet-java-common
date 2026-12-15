package com.monindo.protocol.bacnet.transport.sc;

import java.io.IOException;

/** The peer closed the WebSocket with a close frame (which has been answered). */
public final class WsClosedException extends IOException {

    private static final long serialVersionUID = 1L;

    private final int status;

    WsClosedException(int status) {
        super("WebSocket closed by the peer, status " + status);
        this.status = status;
    }

    /** The close status, or 1005 when the close frame carried none. */
    public int status() {
        return status;
    }
}
