package com.monindo.protocol.bacnet.node.internal;

import com.monindo.protocol.bacnet.ForeignDeviceEntry;
import com.monindo.protocol.bacnet.diagnostics.DiagnosticEvent.Kind;
import com.monindo.protocol.bacnet.node.BbmdSettings;
import com.monindo.protocol.bacnet.support.RateLimiter;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.LongSupplier;

/**
 * What a BBMD keeps, on BACnet/IP and BACnet/IPv6: the Foreign Device Table and the rates it distributes at. Bounded:
 * the table, the rate of distribution and the senders it keeps a rate for. No timer: expired registrations are removed
 * when the table is used.
 */
final class BbmdTables {

    /** A BBMD keeps a registration this long after its time-to-live. */
    private static final Duration GRACE = Duration.ofSeconds(30);
    /** The most originators with a rate of their own; the least recently seen is forgotten. */
    private static final int MAX_TRACKED = 1024;

    interface Reports {
        void report(Kind kind, InetSocketAddress peer, String detail);
    }

    private record Registration(Duration timeToLive, long expiresAt) {
    }

    /** The rates of the originators seen last. */
    private static final class Rates extends LinkedHashMap<InetSocketAddress, RateLimiter> {
        private static final long serialVersionUID = 1L;

        Rates() {
            super(16, 0.75f, true);
        }

        @Override
        protected boolean removeEldestEntry(Map.Entry<InetSocketAddress, RateLimiter> eldest) {
            return size() > MAX_TRACKED;
        }
    }

    private final BbmdSettings settings;
    private final Reports reports;
    private final LongSupplier nanos;
    private final RateLimiter total;
    private final int perOriginator;

    // Guarded by this.
    private final Map<InetSocketAddress, Registration> foreign = new LinkedHashMap<>();
    private final Map<InetSocketAddress, RateLimiter> originators = new Rates();

    BbmdTables(BbmdSettings settings, Reports reports, LongSupplier nanos) {
        this.settings = settings;
        this.reports = reports;
        this.nanos = nanos;
        this.total = new RateLimiter(settings.maxBroadcastsPerSecond());
        this.perOriginator = Math.max(1, settings.maxBroadcastsPerSecond() / 4);
    }

    /** The registrations that have not expired. */
    synchronized List<ForeignDeviceEntry> foreignDevices() {
        long now = nanos.getAsLong();
        purge(now);
        List<ForeignDeviceEntry> out = new ArrayList<>(foreign.size());
        foreign.forEach((address, r) -> out.add(new ForeignDeviceEntry(address, r.timeToLive(),
                Duration.ofNanos(r.expiresAt() - now))));
        return List.copyOf(out);
    }

    /** Registers {@code source} for {@code seconds}, if the settings accept it and the table has room. */
    boolean register(InetSocketAddress source, int seconds) {
        return settings.maxForeignDevices() > 0 && permitted(source) && add(source, seconds);
    }

    private boolean permitted(InetSocketAddress source) {
        try {
            return settings.foreignDeviceFilter().test(source);
        } catch (RuntimeException e) {
            reports.report(Kind.CALLBACK_FAILURE, source, "foreign device filter threw "
                    + e.getClass().getSimpleName());
            return false;
        }
    }

    private synchronized boolean add(InetSocketAddress source, int seconds) {
        long now = nanos.getAsLong();
        purge(now);
        if (!foreign.containsKey(source) && foreign.size() >= settings.maxForeignDevices()) {
            reports.report(Kind.OVERLOAD, source, "foreign device table full");
            return false;
        }
        Duration ttl = Duration.ofSeconds(seconds);
        foreign.put(source, new Registration(ttl, now + ttl.plus(GRACE).toNanos()));
        return true;
    }

    synchronized boolean remove(InetSocketAddress entry) {
        purge(nanos.getAsLong());
        return foreign.remove(entry) != null;
    }

    synchronized boolean isRegistered(InetSocketAddress source) {
        purge(nanos.getAsLong());
        return foreign.containsKey(source);
    }

    /** Whether one more broadcast of {@code originator} may be distributed now. */
    synchronized boolean admit(InetSocketAddress originator) {
        boolean admitted = originators.computeIfAbsent(originator, a -> new RateLimiter(perOriginator)).tryAcquire()
                && total.tryAcquire();
        if (!admitted) {
            reports.report(Kind.RATE_LIMITED, originator, "broadcast not distributed");
        }
        return admitted;
    }

    private void purge(long now) {
        for (Iterator<Registration> i = foreign.values().iterator(); i.hasNext();) {
            if (i.next().expiresAt() - now <= 0) {
                i.remove();
            }
        }
    }
}
