package com.monindo.protocol.bacnet.transport.sc;

import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Map;

/**
 * What Address-Resolution taught a node about its peers: per peer VMAC the
 * {@code wss://} URIs to dial, or a negative entry when the peer does not accept direct connections or did not answer, so
 * that the peer is not asked again until the entry expires. Bounded (least recently used out first) and expiring; the
 * clock is passed in. Thread-safe.
 */
final class AddressCache {

    /** One peer: {@code uris} is empty exactly when {@code negative}. */
    record Resolved(List<URI> uris, boolean negative, long expiresNanos) {
    }

    private final Duration positiveTtl;
    private final Duration negativeTtl;
    private final Map<String, Resolved> entries;

    AddressCache(int maxEntries, Duration positiveTtl, Duration negativeTtl) {
        this.positiveTtl = positiveTtl;
        this.negativeTtl = negativeTtl;
        this.entries = new BoundedLru<>(maxEntries);
    }

    /** The live entry of {@code key}, or {@code null} when there is none or it expired (an expired one is dropped). */
    synchronized Resolved get(String key, long nowNanos) {
        Resolved e = entries.get(key);
        if (e != null && e.expiresNanos() - nowNanos <= 0) {
            entries.remove(key);
            return null;
        }
        return e;
    }

    synchronized void putPositive(String key, List<URI> uris, long nowNanos) {
        entries.put(key, new Resolved(List.copyOf(uris), false, nowNanos + positiveTtl.toNanos()));
    }

    synchronized void putNegative(String key, long nowNanos) {
        entries.put(key, new Resolved(List.of(), true, nowNanos + negativeTtl.toNanos()));
    }

    synchronized void remove(String key) {
        entries.remove(key);
    }

    synchronized int size() {
        return entries.size();
    }
}
