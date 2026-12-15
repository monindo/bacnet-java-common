package com.monindo.protocol.bacnet.transport.sc;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * The bounded list behind SC_Failed_Connection_Requests (12.56.Y23): one entry per peer IP address, a new failure from
 * the same address overwrites its entry, and when the list is full the oldest entry goes. Thread-safe.
 */
public final class ScFailedRequests {

    /** The bound of the list. */
    public static final int MAX_ENTRIES = 32;

    private final BoundedLru<ScFailedRequest> entries = new BoundedLru<>(MAX_ENTRIES);

    /** Records a failure; the details are bounded and must be fixed library text, never peer-supplied. */
    public synchronized void record(ScFailedRequest request) {
        entries.remove(request.peer().ipKey()); // an overwrite also refreshes the age of the entry
        entries.put(request.peer().ipKey(), request);
    }

    /** The entries, newest first. */
    public synchronized List<ScFailedRequest> snapshot() {
        List<ScFailedRequest> out = new ArrayList<>(entries.values());
        out.sort(Comparator.comparingLong(ScFailedRequest::atMillis).reversed());
        return out;
    }
}
