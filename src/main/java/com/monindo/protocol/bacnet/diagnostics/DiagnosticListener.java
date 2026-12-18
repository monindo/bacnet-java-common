package com.monindo.protocol.bacnet.diagnostics;

/**
 * Receives the diagnostic events of a client, a server or a node: for example, to send them to SLF4J, to metrics, or
 * to an audit log of the application. Without a listener, the events go to the {@link System.Logger} named
 * {@code com.monindo.protocol.bacnet}.
 *
 * {@snippet class=JavadocSnippetsTest region=listener}
 *
 * <p>The events arrive on the callback executor, never on the receive thread. A listener that throws an exception
 * does not stop the others: the statistics count the failure, and the events continue. Each kind of event has a
 * rate limit; the statistics count the events that the limit drops.
 */
@FunctionalInterface
public interface DiagnosticListener {

    /**
     * Takes one event. Return quickly: a slow listener delays the next callbacks.
     *
     * @param event the event
     */
    void onEvent(DiagnosticEvent event);
}
