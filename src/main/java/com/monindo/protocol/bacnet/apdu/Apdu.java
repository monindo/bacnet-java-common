package com.monindo.protocol.bacnet.apdu;

/**
 * The eight APDU types (clause 20.1). Parameter arrays are owned by the record: internal code passes them on and never
 * shares them with the host application.
 */
public sealed interface Apdu {

    int CONFIRMED_REQUEST = 0;
    int UNCONFIRMED_REQUEST = 1;
    int SIMPLE_ACK = 2;
    int COMPLEX_ACK = 3;
    int SEGMENT_ACK = 4;
    int ERROR = 5;
    int REJECT = 6;
    int ABORT = 7;

    /** Invoke id of a PDU that belongs to a transaction, or -1. */
    default int invokeId() {
        return -1;
    }

    record ConfirmedRequest(boolean segmented, boolean moreFollows, boolean segmentedResponseAccepted,
                            int maxSegmentsCode, int maxApduCode, int invokeId, int sequenceNumber,
                            int proposedWindowSize, int serviceChoice, byte[] parameters) implements Apdu {
    }

    record UnconfirmedRequest(int serviceChoice, byte[] parameters) implements Apdu {
    }

    record SimpleAck(int invokeId, int serviceChoice) implements Apdu {
    }

    record ComplexAck(boolean segmented, boolean moreFollows, int invokeId, int sequenceNumber,
                      int proposedWindowSize, int serviceChoice, byte[] parameters) implements Apdu {
    }

    record SegmentAck(boolean negative, boolean fromServer, int invokeId, int sequenceNumber, int actualWindowSize)
            implements Apdu {
    }

    record Error(int invokeId, int serviceChoice, byte[] parameters) implements Apdu {
    }

    record Reject(int invokeId, int reason) implements Apdu {
    }

    record Abort(boolean fromServer, int invokeId, int reason) implements Apdu {
    }
}
