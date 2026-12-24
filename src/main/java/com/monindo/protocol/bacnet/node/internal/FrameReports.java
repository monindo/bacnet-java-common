package com.monindo.protocol.bacnet.node.internal;

import com.monindo.protocol.bacnet.BACnetAddress;
import com.monindo.protocol.bacnet.diagnostics.DiagnosticEvent.Kind;
import com.monindo.protocol.bacnet.support.AnomalyReports;
import com.monindo.protocol.bacnet.support.FrameRedaction;

/**
 * The frame that each receive thread of a node handles, so that an anomaly report can quote it. With anomaly reports
 * off, it holds nothing and leaves every detail as it is.
 */
final class FrameReports {

    /** {@code null} unless the settings ask for anomaly reports. */
    private final AnomalyReports anomalies;
    /** The frame that this receive thread handles. */
    private final ThreadLocal<Received> receiving = new ThreadLocal<>();

    FrameReports(AnomalyReports anomalies) {
        this.anomalies = anomalies;
    }

    /** The anomaly reports, or {@code null} when they are off. */
    AnomalyReports anomalyReports() {
        return anomalies;
    }

    /**
     * Makes {@code data} the frame of this thread, until {@link #leave}. Returns what to give to {@code leave}. Does
     * nothing when the reports are off.
     */
    Received enter(byte[] data, int length, FrameRedaction.Layer layer, String dataLink) {
        if (anomalies == null) {
            return null;
        }
        Received previous = receiving.get();
        receiving.set(new Received(data, length, layer, dataLink));
        return previous;
    }

    /** Gives this thread the frame it had before {@link #enter}. */
    void leave(Received previous) {
        if (anomalies == null) {
            return;
        }
        if (previous == null) {
            receiving.remove();
        } else {
            receiving.set(previous);
        }
    }

    /**
     * The detail of a diagnostic event: an anomaly in the frame that this thread receives is reported, once per frame,
     * and the detail names the report. {@code unexpected}: the unchecked exception that escaped a decoder, or
     * {@code null}.
     */
    String reported(Kind kind, String role, BACnetAddress peer, String detail, RuntimeException unexpected) {
        AnomalyReports a = anomalies;
        if (a == null || !anomaly(kind)) {
            return detail;
        }
        Received r = receiving.get();
        if (r == null || r.done) {
            return detail;
        }
        r.done = true;
        return a.report(kind, role, peer, detail, unexpected, r.data, r.length, r.layer, r.dataLink);
    }

    /**
     * The detail of a diagnostic event or exception about the parameters of one service, decoded where the frame may
     * be gone or be only the last segment (an answer, a request run by a worker): with anomaly reports on, the
     * parameters are reported, and the detail names the report. On a receive thread, the frame then counts as
     * reported.
     */
    String reportedParameters(Kind kind, String role, BACnetAddress peer, String detail,
                              FrameRedaction.ServicePdu pdu, int service, byte[] parameters, String dataLink) {
        AnomalyReports a = anomalies;
        if (a == null || !anomaly(kind)) {
            return detail;
        }
        Received r = receiving.get();
        if (r != null) {
            if (r.done) {
                return detail;
            }
            r.done = true;
        }
        return a.reportParameters(kind, role, peer, detail, null, pdu, service, parameters, dataLink);
    }

    /**
     * The frame a receive thread handles. Holds the receive buffer itself, not a copy: a report copies and redacts it
     * before the buffer is overwritten.
     */
    static final class Received {
        private final byte[] data;
        private final int length;
        private final FrameRedaction.Layer layer;
        private final String dataLink;
        /** Whether an event about this frame already went to the reports: one report per frame. */
        private boolean done;

        private Received(byte[] data, int length, FrameRedaction.Layer layer, String dataLink) {
            this.data = data;
            this.length = length;
            this.layer = layer;
            this.dataLink = dataLink;
        }
    }

    /** The kinds of diagnostic event that are protocol anomalies of a peer. */
    private static boolean anomaly(Kind kind) {
        return kind == Kind.MALFORMED_DATAGRAM || kind == Kind.BVLC_LENGTH_MISMATCH || kind == Kind.SERVICE_MISMATCH
                || kind == Kind.SEGMENTATION_FAILURE;
    }
}
