package com.monindo.protocol.bacnet.transport.sc;

import com.monindo.protocol.bacnet.ErrorCode;

/**
 * Annex AB error codes for the connection status structures. The status details are fixed library text derived from
 * the code, never the message of an exception, which may carry peer-supplied octets.
 */
public final class ScErrors {

    private ScErrors() {
    }

    /** A code of the status structures: -1 (no specific code) becomes OTHER. */
    public static int normalise(int code) {
        return code < 0 ? (int) ErrorCode.OTHER.value() : code;
    }

    /** The registry name of the code ("tcp-connection-refused"), or a fixed phrase when none applies. */
    public static String detail(int code) {
        if (code < 0) {
            return "connection failed";
        }
        ErrorCode c = ErrorCode.of(code);
        return c.isProprietary() ? "error " + code : bounded(c.name());
    }

    /**
     * The text of a failure for an exception message or a diagnostic: the fixed message of a
     * {@link ScTransportException}, otherwise the class of the exception. The message of a JDK exception (TLS, TCP)
     * is never repeated: it can carry what the peer sent (SEC-ERR-002).
     */
    static String describe(Throwable e) {
        return e instanceof ScTransportException ? e.getMessage() : e.getClass().getSimpleName();
    }

    /** Bounds the text to {@link ScConnectionStatus#MAX_DETAILS} characters and escapes control characters. */
    static String bounded(String text) {
        String s = com.monindo.protocol.bacnet.support.Diagnostics.sanitize(text);
        return s.length() <= ScConnectionStatus.MAX_DETAILS ? s : s.substring(0, ScConnectionStatus.MAX_DETAILS);
    }

    /** Annex AB.7.5.5 close-status mapping. */
    public static int closeCode(int wsStatus) {
        ErrorCode c = switch (wsStatus) {
            case 1000 -> ErrorCode.WEBSOCKET_CLOSED_BY_PEER;
            case 1001 -> ErrorCode.WEBSOCKET_ENDPOINT_LEAVES;
            case 1002 -> ErrorCode.WEBSOCKET_PROTOCOL_ERROR;
            case 1003 -> ErrorCode.WEBSOCKET_DATA_NOT_ACCEPTED;
            case 1006 -> ErrorCode.WEBSOCKET_CLOSED_ABNORMALLY;
            case 1007 -> ErrorCode.WEBSOCKET_DATA_INCONSISTENT;
            case 1008 -> ErrorCode.WEBSOCKET_DATA_AGAINST_POLICY;
            case 1009 -> ErrorCode.WEBSOCKET_FRAME_TOO_LONG;
            case 1010 -> ErrorCode.WEBSOCKET_EXTENSION_MISSING;
            case 1011 -> ErrorCode.WEBSOCKET_REQUEST_UNAVAILABLE;
            default -> ErrorCode.WEBSOCKET_ERROR;
        };
        return (int) c.value();
    }
}
