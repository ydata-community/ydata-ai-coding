package com.ydata.aicoding.lab06;

/**
 * Thread-safe token bucket rate limiter backed by monotonic System.nanoTime().
 */
public class TokenBucketRateLimiter {

    private final double capacity;
    private final double refillPerNano;
    private double tokens;
    private long lastRefillNanos;

    public TokenBucketRateLimiter(int capacity, double refillPerSec) {
        if (capacity <= 0) {
            throw new IllegalArgumentException("capacity must be positive: " + capacity);
        }
        if (refillPerSec < 0.0) {
            throw new IllegalArgumentException("refillPerSec must be non-negative: " + refillPerSec);
        }
        this.capacity = capacity;
        this.refillPerNano = refillPerSec / 1_000_000_000.0;
        this.tokens = capacity;
        this.lastRefillNanos = System.nanoTime();
    }

    public synchronized boolean tryAcquire() {
        long now = System.nanoTime();
        long elapsed = now - lastRefillNanos;
        if (elapsed > 0L) {
            double added = elapsed * refillPerNano;
            if (added > 0.0) {
                tokens = Math.min(capacity, tokens + added);
                lastRefillNanos = now;
            }
        }
        if (tokens >= 1.0) {
            tokens -= 1.0;
            return true;
        }
        return false;
    }
}
