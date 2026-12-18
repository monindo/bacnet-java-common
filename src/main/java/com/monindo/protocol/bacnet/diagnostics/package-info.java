/**
 * The diagnostic events of a client, a server or a node: what happened on the network or in the library, for logs,
 * metrics and audit.
 *
 * <p>Give a {@link com.monindo.protocol.bacnet.diagnostics.DiagnosticListener} to the builder to receive the events.
 * Without a listener, they go to the {@link java.lang.System.Logger} named {@code com.monindo.protocol.bacnet}, at the
 * level of their {@linkplain com.monindo.protocol.bacnet.diagnostics.DiagnosticEvent.Severity severity}.
 */
package com.monindo.protocol.bacnet.diagnostics;
