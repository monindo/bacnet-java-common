package com.monindo.protocol.bacnet.diagnostics;

import com.monindo.protocol.bacnet.BACnetAddress;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

/**
 * One diagnostic event: something that happened on the network or in the library, that an operator can want to know.
 *
 * <p>The library writes {@link #detail()}. It escapes each text from the network in it (a control character becomes
 * <code>&#92;u</code><i>XXXX</i>) and limits its length. The detail never holds a secret.
 *
 * @param time   when the event happened
 * @param kind   what happened
 * @param peer   the remote address of the event, or {@code null} if there is none
 * @param detail the detail, for a person to read
 */
public record DiagnosticEvent(Instant time, Kind kind, BACnetAddress peer, String detail) {

    /**
     * Checks the components.
     *
     * @throws NullPointerException if {@code time}, {@code kind} or {@code detail} is {@code null}
     */
    public DiagnosticEvent {
        Objects.requireNonNull(time, "time");
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(detail, "detail");
    }

    /**
     * The remote address of the event, as an {@code Optional}.
     *
     * @return the address, or empty if there is none
     */
    public Optional<BACnetAddress> optionalPeer() {
        return Optional.ofNullable(peer);
    }

    /** The severity of an event: the level of the log line, if the event goes to a log. */
    public enum Severity {
        /** Useful to find a problem; no action is necessary. */
        DEBUG,
        /** A normal change, such as a write that was accepted. */
        INFO,
        /** Something that can be an attack or a fault of a device. */
        WARNING,
        /** A failure of the local side, such as a socket error. */
        ERROR
    }

    /**
     * What happened. Each kind has a {@link #severity()}. {@link #securityRelevant()} marks the kinds to send to an
     * audit log or a SIEM. The kinds marked "Server" come only from a server.
     */
    public enum Kind {
        /** Lifecycle state change. */
        STATE_CHANGED(Severity.INFO, false),
        /** Datagram dropped: BVLC length differs from the datagram size. */
        BVLC_LENGTH_MISMATCH(Severity.WARNING, true),
        /** Datagram dropped: not BACnet/IP, oversized, or malformed BVLC/NPDU/APDU. */
        MALFORMED_DATAGRAM(Severity.WARNING, true),
        /** A Forwarded-NPDU from a sender that this node does not trust to forward; dropped. */
        UNTRUSTED_FORWARD(Severity.WARNING, true),
        /** A response that matches no pending transaction (late, duplicate or forged). */
        UNSOLICITED_RESPONSE(Severity.DEBUG, true),
        /** A response whose service choice differs from the request's; dropped. */
        SERVICE_MISMATCH(Severity.WARNING, true),
        /** A known device announced itself from a new address (possible spoofing, or a real move). */
        DEVICE_ADDRESS_CHANGED(Severity.WARNING, true),
        /** An I-Am contradicting a static registration; the registration is kept. */
        STATIC_BINDING_CONTRADICTED(Severity.WARNING, true),
        /** Inbound traffic dropped by a rate limit. */
        RATE_LIMITED(Severity.WARNING, true),
        /** A request or subscription refused by a resource bound. */
        OVERLOAD(Severity.WARNING, true),
        /** A device is skipped after repeated timeouts, or is tried again. */
        BREAKER(Severity.WARNING, false),
        /** A COV notification that matches no subscription of this client, or comes from an unexpected address. */
        UNEXPECTED_COV_NOTIFICATION(Severity.WARNING, true),
        /** COV subscription created, renewed, failed or cancelled. */
        COV_SUBSCRIPTION(Severity.INFO, false),
        /** A confirmed request this client does not serve was rejected. */
        REQUEST_REJECTED(Severity.DEBUG, false),
        /** Segmented response failed (window, size, order or time limit). */
        SEGMENTATION_FAILURE(Severity.WARNING, true),
        /** A router answered Reject-Message-To-Network: it could not deliver a message to that network. */
        NETWORK_REJECTED(Severity.WARNING, false),
        /** A socket error. */
        NETWORK_ERROR(Severity.ERROR, false),
        /** Server: a write from the network was committed (audit trail of every change made by a peer). */
        WRITE_ACCEPTED(Severity.INFO, true),
        /** Server: a write from the network was refused by the application's write policy. */
        WRITE_DENIED(Severity.WARNING, true),
        /**
         * Server: a DeviceCommunicationControl or ReinitializeDevice from the network was executed (or handed to the
         * application). Never carries the password.
         */
        DEVICE_CONTROL_ACCEPTED(Severity.INFO, true),
        /**
         * Server: a DeviceCommunicationControl or ReinitializeDevice was refused (policy, password or unsupported
         * state). Never carries the password.
         */
        DEVICE_CONTROL_DENIED(Severity.WARNING, true),
        /** Server: a service the application handles was executed (audit trail). */
        SERVICE_ACCEPTED(Severity.INFO, true),
        /** Server: a service was refused by the application's handler. */
        SERVICE_DENIED(Severity.WARNING, true),
        /** A layout that is not the standard's was accepted, or sent on request (see {@code WriteGroupLayout}). */
        NON_STANDARD_ENCODING(Severity.WARNING, true),
        /** Server: a CreateObject or DeleteObject from the network was executed (audit trail). */
        OBJECT_MANAGEMENT_ACCEPTED(Severity.INFO, true),
        /** Server: a CreateObject or DeleteObject was refused by the application's object-management policy. */
        OBJECT_MANAGEMENT_DENIED(Severity.WARNING, true),
        /** Server: an AtomicWriteFile from the network was committed (audit trail). */
        FILE_WRITE_ACCEPTED(Severity.INFO, true),
        /** Server: an AtomicWriteFile was refused by the application's file-write policy. */
        FILE_WRITE_DENIED(Severity.WARNING, true),
        /** Server: an AcknowledgeAlarm from the network was applied (audit trail). */
        ALARM_ACK_ACCEPTED(Severity.INFO, true),
        /** Server: an AcknowledgeAlarm was refused by the application's alarm-acknowledgement policy. */
        ALARM_ACK_DENIED(Severity.WARNING, true),
        /** Server: a TimeSynchronization or UTCTimeSynchronization was received. */
        TIME_SYNCHRONIZATION(Severity.INFO, false),
        /** A subscriber or listener threw; it was isolated. */
        CALLBACK_FAILURE(Severity.ERROR, false),
        /**
         * Server: the peer filter refused a request, without an answer. The detail says why: the address is not
         * allowed, or a routed request has no requester address. One event per peer and minute; the datagrams are
         * counted.
         */
        PEER_REFUSED(Severity.INFO, true),
        /**
         * The router of a gateway node discarded a message, without an answer: a loop or a forged source, hop count 0,
         * no such device, a full queue. The detail says why. One event per peer and reason and minute; the messages
         * are counted.
         */
        ROUTING_DISCARD(Severity.WARNING, true),
        /**
         * Server: an event notification, such as an alarm, did not reach a recipient. The detail names the recipient
         * and the event object, and says why: not acknowledged, no address found, communication disabled, too many
         * notifications wait. The server does not send this notification again.
         */
        NOTIFICATION_UNDELIVERED(Severity.WARNING, true),
        /**
         * Server: a Schedule object could not write its value to one of its members. The detail names the schedule and
         * the member, and says why. The server reports a failure of the same member again only after a write that
         * succeeded, or when the reason changes.
         */
        SCHEDULED_WRITE_FAILED(Severity.WARNING, true),
        /**
         * Server: a time synchronization of the time master did not go to a recipient. The detail names the recipient and
         * says why: no address found, an address of the server itself, communication disabled. The server reports the same
         * recipient again only after a time synchronization that it sent, or when the reason changes. A recipient never
         * answers, so an event is not possible when a time synchronization is lost on the network.
         */
        TIME_SYNCHRONIZATION_UNDELIVERED(Severity.WARNING, true);

        private final Severity severity;
        private final boolean securityRelevant;

        Kind(Severity severity, boolean securityRelevant) {
            this.severity = severity;
            this.securityRelevant = securityRelevant;
        }

        /**
         * The severity of this kind of event.
         *
         * @return the severity
         */
        public Severity severity() {
            return severity;
        }

        /**
         * Whether this kind of event is of interest for security: to send to an audit log or a SIEM.
         *
         * @return {@code true} for an event about trust, an attack, a refusal or a change made by a peer
         */
        public boolean securityRelevant() {
            return securityRelevant;
        }
    }
}
