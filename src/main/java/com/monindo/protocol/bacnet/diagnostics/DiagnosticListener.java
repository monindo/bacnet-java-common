package com.monindo.protocol.bacnet.diagnostics;

/**
 * Receives the client's diagnostic events, for example to bridge them to SLF4J, Micrometer or an audit trail in the
 * host application.
 *
 * <p>Events are delivered on the client's callback executor, never on the receive thread. A listener that throws is
 * isolated: the exception is counted ({@code StatisticsSnapshot#listenerFailures()}) and processing continues.
 * Events are rate-limited per kind; suppressed events are counted ({@code StatisticsSnapshot#eventsSuppressed()}).
 */
@FunctionalInterface
public interface DiagnosticListener {

    void onEvent(DiagnosticEvent event);
}
