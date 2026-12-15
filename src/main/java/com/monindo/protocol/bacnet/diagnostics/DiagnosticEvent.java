package com.monindo.protocol.bacnet.diagnostics;

import com.monindo.protocol.bacnet.BACnetAddress;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

/**
 * One diagnostic event. {@link #detail()} is written by the library; any text that came from the network in it is
 * escaped (control characters as {@code \\uXXXX}) and bounded, and it never contains a secret.
 *
 * @param time   when the event occurred
 * @param kind   what happened
 * @param peer   the remote address involved, or {@code null}
 * @param detail human-readable detail
 */
public record DiagnosticEvent(Instant time, Kind kind, BACnetAddress peer, String detail) {

    public DiagnosticEvent {
        Objects.requireNonNull(time, "time");
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(detail, "detail");
    }

    public Optional<BACnetAddress> optionalPeer() {
        return Optional.ofNullable(peer);
    }

    /** Event severity, for mapping to log levels. */
    public enum Severity {
        DEBUG, INFO, WARNING, ERROR
    }

    /** What happened. {@link #securityRelevant()} marks the events to forward to an audit or SIEM pipeline (FR6). */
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
        CALLBACK_FAILURE(Severity.ERROR, false);

        private final Severity severity;
        private final boolean securityRelevant;

        Kind(Severity severity, boolean securityRelevant) {
            this.severity = severity;
            this.securityRelevant = securityRelevant;
        }

        public Severity severity() {
            return severity;
        }

        public boolean securityRelevant() {
            return securityRelevant;
        }
    }
}
