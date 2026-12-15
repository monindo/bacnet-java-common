package com.monindo.protocol.bacnet.support;

/** Token bucket: {@code ratePerSecond} tokens per second, burst of one second's worth. Thread-safe. Shared by the client and
 * the server (not exported). */
public final class RateLimiter {

    private final double ratePerNano;
    private final double capacity;
    private double tokens;
    private long last;

    public RateLimiter(int ratePerSecond) {
        if (ratePerSecond <= 0) {
            throw new IllegalArgumentException("rate must be positive");
        }
        this.ratePerNano = ratePerSecond / 1e9;
        this.capacity = ratePerSecond;
        this.tokens = capacity;
        this.last = System.nanoTime();
    }

    public synchronized boolean tryAcquire() {
        long now = System.nanoTime();
        tokens = Math.min(capacity, tokens + (now - last) * ratePerNano);
        last = now;
        if (tokens >= 1) {
            tokens -= 1;
            return true;
        }
        return false;
    }
}
