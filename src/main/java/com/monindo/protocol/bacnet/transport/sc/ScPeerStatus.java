package com.monindo.protocol.bacnet.transport.sc;

import java.util.Arrays;

/**
 * One direct or hub-function connection as the Network Port reports it. {@code uri}, {@code peer}, {@code vmac} and
 * {@code uuid} are {@code null} when not known (a failed dial knows only the URI).
 */
public record ScPeerStatus(ScConnectionStatus status, String uri, ScHostPort peer, byte[] vmac, byte[] uuid) {

    public ScPeerStatus {
        vmac = vmac == null ? null : vmac.clone();
        uuid = uuid == null ? null : uuid.clone();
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
        return o instanceof ScPeerStatus p && status.equals(p.status) && java.util.Objects.equals(uri, p.uri)
                && java.util.Objects.equals(peer, p.peer) && Arrays.equals(vmac, p.vmac)
                && Arrays.equals(uuid, p.uuid);
    }

    @Override
    public int hashCode() {
        return java.util.Objects.hash(status, uri, peer) * 31 + Arrays.hashCode(vmac) * 7 + Arrays.hashCode(uuid);
    }

    @Override
    public String toString() {
        return "ScPeerStatus[" + status + ", " + uri + ", " + peer + "]";
    }
}
