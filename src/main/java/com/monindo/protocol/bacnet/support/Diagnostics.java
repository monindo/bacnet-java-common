package com.monindo.protocol.bacnet.support;

import com.monindo.protocol.bacnet.BACnetAddress;
import com.monindo.protocol.bacnet.diagnostics.DiagnosticEvent;
import com.monindo.protocol.bacnet.diagnostics.DiagnosticListener;
import java.time.Instant;
import java.util.EnumMap;
import java.util.Map;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;

/**
 * Emits diagnostic events: rate-limited per kind, details escaped and bounded, delivered on the callback executor,
 * listener failures isolated and counted. Without a listener, events go to {@link System.Logger}. Shared by the
 * client and the server (not exported).
 */
public final class Diagnostics {

    static final int MAX_DETAIL = 256;
    private static final System.Logger LOG = System.getLogger("com.monindo.protocol.bacnet");

    private final DiagnosticListener listener;
    private final Executor executor;
    private final Runnable suppressed;
    private final Runnable listenerFailures;
    private final Map<DiagnosticEvent.Kind, RateLimiter> limiters = new EnumMap<>(DiagnosticEvent.Kind.class);
    private volatile Reporter reporter;

    /** Gives the detail of an event about a received frame, with the anomaly report that it may make. */
    @FunctionalInterface
    public interface Reporter {
        /** Called on the thread that emits, once the event passed the rate limit. Returns the detail to deliver. */
        String reported(DiagnosticEvent.Kind kind, BACnetAddress peer, String detail);
    }

    /**
     * @param suppressed       run for each event dropped by the rate limit or a full executor
     * @param listenerFailures run for each listener or subscriber exception
     * @param perSecond        events delivered per kind and second
     */
    public Diagnostics(DiagnosticListener listener, Executor executor, Runnable suppressed, Runnable listenerFailures,
                       int perSecond) {
        this.listener = listener;
        this.executor = new SerialLane(executor); // events keep their order
        this.suppressed = suppressed;
        this.listenerFailures = listenerFailures;
        for (DiagnosticEvent.Kind k : DiagnosticEvent.Kind.values()) {
            limiters.put(k, new RateLimiter(perSecond));
        }
    }

    /** Sets where events about a received frame may become anomaly reports. After the rate limit: a flood is cheap. */
    public void reporter(Reporter reporter) {
        this.reporter = reporter;
    }

    public void emit(DiagnosticEvent.Kind kind, BACnetAddress peer, String detail) {
        if (!limiters.get(kind).tryAcquire()) {
            suppressed.run();
            return;
        }
        Reporter r = reporter;
        if (r != null) {
            detail = r.reported(kind, peer, detail);
        }
        DiagnosticEvent event = new DiagnosticEvent(Instant.now(), kind, peer, sanitize(detail));
        Runnable delivery = () -> deliver(event);
        try {
            executor.execute(delivery);
        } catch (RejectedExecutionException e) {
            suppressed.run();
        }
    }

    private void deliver(DiagnosticEvent event) {
        try {
            if (listener != null) {
                listener.onEvent(event);
            } else {
                LOG.log(level(event.kind().severity()), "{0}{1}: {2}", event.kind(),
                        event.peer() != null ? " " + event.peer() : "", event.detail());
            }
        } catch (RuntimeException e) {
            listenerFailures.run();
        }
    }

    /** Called when a Flow subscriber throws. */
    public void callbackFailed(String where) {
        listenerFailures.run();
        emit(DiagnosticEvent.Kind.CALLBACK_FAILURE, null, where + " threw; its subscription was cancelled");
    }

    private static System.Logger.Level level(DiagnosticEvent.Severity s) {
        return switch (s) {
            case DEBUG -> System.Logger.Level.DEBUG;
            case INFO -> System.Logger.Level.INFO;
            case WARNING -> System.Logger.Level.WARNING;
            case ERROR -> System.Logger.Level.ERROR;
        };
    }

    /** Bounds the text and escapes control and format characters (log injection, terminal escapes). */
    public static String sanitize(String text) {
        if (text == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder(Math.min(text.length(), MAX_DETAIL) + 16);
        for (int i = 0; i < text.length() && sb.length() < MAX_DETAIL; i++) {
            char c = text.charAt(i);
            int type = Character.getType(c);
            if (c < 0x20 || c == 0x7F || type == Character.CONTROL || type == Character.FORMAT
                    || type == Character.SURROGATE || type == Character.LINE_SEPARATOR
                    || type == Character.PARAGRAPH_SEPARATOR) {
                sb.append(String.format("\\u%04x", (int) c));
            } else {
                sb.append(c);
            }
        }
        if (text.length() > MAX_DETAIL) {
            sb.append("...");
        }
        return sb.toString();
    }
}
