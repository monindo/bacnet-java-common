package com.monindo.protocol.bacnet.node.internal;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * Lets one event per key and period through, so that a peer that keeps sending what is refused or discarded gives
 * one event a minute and not one per datagram. Bounded: the oldest keys go first. Thread-safe.
 */
final class RepeatGate {

    /** Keys remembered. */
    static final int CAPACITY = 256;
    /** One event per key in this period. */
    static final long PERIOD_NANOS = TimeUnit.MINUTES.toNanos(1);

    private final Map<String, Long> last = new Bounded();

    /** Whether an event for {@code key} is due at {@code now} (nanoseconds); if so, the period starts again. */
    synchronized boolean due(String key, long now) {
        Long previous = last.get(key);
        if (previous != null && now - previous < PERIOD_NANOS) {
            return false;
        }
        last.put(key, now);
        return true;
    }

    /** The keys in the order of their last use; the least recently used goes past {@link #CAPACITY}. */
    private static final class Bounded extends LinkedHashMap<String, Long> {
        private static final long serialVersionUID = 1L;

        private Bounded() {
            super(64, 0.75f, true);
        }

        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Long> eldest) {
            return size() > CAPACITY;
        }
    }
}
