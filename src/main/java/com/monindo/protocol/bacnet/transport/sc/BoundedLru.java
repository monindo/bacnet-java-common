package com.monindo.protocol.bacnet.transport.sc;

import java.util.LinkedHashMap;
import java.util.Map;

/** A map with a fixed bound that drops the least recently used entry when it grows past it. Not thread-safe. */
final class BoundedLru<V> extends LinkedHashMap<String, V> {

    private static final long serialVersionUID = 1L;

    private final int maxEntries;

    BoundedLru(int maxEntries) {
        super(16, 0.75f, true);
        if (maxEntries < 1) {
            throw new IllegalArgumentException("maxEntries must be positive");
        }
        this.maxEntries = maxEntries;
    }

    @Override
    protected boolean removeEldestEntry(Map.Entry<String, V> eldest) {
        return this.size() > maxEntries;
    }
}
