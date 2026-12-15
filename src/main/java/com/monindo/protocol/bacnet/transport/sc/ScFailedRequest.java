package com.monindo.protocol.bacnet.transport.sc;

import java.util.Arrays;

/** One failed connection request received by a hub function or a direct-connection acceptor (12.56.Y23). */
public record ScFailedRequest(long atMillis, ScHostPort peer, byte[] vmac, byte[] uuid, int errorCode,
                              String errorDetails) {

    public ScFailedRequest {
        vmac = vmac == null ? null : vmac.clone();
        uuid = uuid == null ? null : uuid.clone();
        errorDetails = errorDetails == null ? "" : ScErrors.bounded(errorDetails);
    }

    @Override
    public byte[] vmac() {
        return vmac == null ? null : vmac.clone();
    }

    @Override
    public byte[] uuid() {
        return uuid == null ? null : uuid.clone();
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof ScFailedRequest f && atMillis == f.atMillis && peer.equals(f.peer)
                && Arrays.equals(vmac, f.vmac) && Arrays.equals(uuid, f.uuid) && errorCode == f.errorCode
                && errorDetails.equals(f.errorDetails);
    }

    @Override
    public int hashCode() {
        return java.util.Objects.hash(atMillis, peer, errorCode, errorDetails) * 31 + Arrays.hashCode(vmac) * 7
                + Arrays.hashCode(uuid);
    }

    @Override
    public String toString() {
        return "ScFailedRequest[" + atMillis + ", " + peer + ", code " + errorCode + "]";
    }
}
