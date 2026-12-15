package com.monindo.protocol.bacnet.transport.sc;

/**
 * Connection status of one BACnet/SC connection, the live source of {@code BACnetSCHubConnection},
 * {@code BACnetSCHubFunctionConnection} and {@code BACnetSCDirectConnection} (Network Port, 135-2020cc 12.56).
 *
 * @param state                  0 not connected, 1 connected, 2 disconnected with errors, 3 failed to connect
 * @param connectedAtMillis      wall-clock epoch millis of the last connect, {@link #NEVER} when none
 * @param disconnectedAtMillis   wall-clock epoch millis of the last disconnect, {@link #NEVER} when none
 * @param errorCode              Annex AB ErrorCode value of the most recent error, {@link #NO_ERROR} when none
 * @param errorDetails           fixed library text about that error (never peer-supplied), at most
 *                               {@link #MAX_DETAILS} characters, empty when none
 */
public record ScConnectionStatus(int state, long connectedAtMillis, long disconnectedAtMillis, int errorCode,
                                 String errorDetails) {

    public static final int NOT_CONNECTED = 0;
    public static final int CONNECTED = 1;
    public static final int DISCONNECTED_WITH_ERRORS = 2;
    public static final int FAILED_TO_CONNECT = 3;
    public static final long NEVER = -1L;
    public static final int NO_ERROR = -1;
    public static final int MAX_DETAILS = 128;

    public ScConnectionStatus {
        if (state < NOT_CONNECTED || state > FAILED_TO_CONNECT) {
            throw new IllegalArgumentException("state " + state);
        }
        errorDetails = errorDetails == null ? "" : ScErrors.bounded(errorDetails);
    }

    /** Never connected, never failed. */
    public static ScConnectionStatus initial() {
        return new ScConnectionStatus(NOT_CONNECTED, NEVER, NEVER, NO_ERROR, "");
    }

    ScConnectionStatus connected(long nowMillis) {
        return new ScConnectionStatus(CONNECTED, nowMillis, disconnectedAtMillis, NO_ERROR, "");
    }

    ScConnectionStatus failedToConnect(long nowMillis, int code) {
        // 12.56.Y21/Y22: the connect timestamp is also "when the connection attempt failed"
        return new ScConnectionStatus(FAILED_TO_CONNECT, nowMillis, disconnectedAtMillis, ScErrors.normalise(code),
                ScErrors.detail(code));
    }

    /** The connection ended: orderly (by us or the peer without error) or with an error. */
    ScConnectionStatus disconnected(long nowMillis, boolean withError, int code) {
        return withError
                ? new ScConnectionStatus(DISCONNECTED_WITH_ERRORS, connectedAtMillis, nowMillis,
                        ScErrors.normalise(code), ScErrors.detail(code))
                : new ScConnectionStatus(NOT_CONNECTED, connectedAtMillis, nowMillis, NO_ERROR, "");
    }
}
