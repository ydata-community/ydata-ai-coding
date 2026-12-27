package com.ydata.aicoding.lab06;

public final class GatewayConfig {
    private final long cacheTtlMillis;
    private final int rateLimitCapacity;
    private final double rateLimitRefillPerSec;
    private final long downstreamTimeoutMillis;

    public GatewayConfig(long cacheTtlMillis,
                         int rateLimitCapacity,
                         double rateLimitRefillPerSec,
                         long downstreamTimeoutMillis) {
        if (cacheTtlMillis < 0L) {
            throw new IllegalArgumentException("cacheTtlMillis must be non-negative");
        }
        if (rateLimitCapacity <= 0) {
            throw new IllegalArgumentException("rateLimitCapacity must be positive");
        }
        if (rateLimitRefillPerSec < 0.0) {
            throw new IllegalArgumentException("rateLimitRefillPerSec must be non-negative");
        }
        if (downstreamTimeoutMillis <= 0L) {
            throw new IllegalArgumentException("downstreamTimeoutMillis must be positive");
        }
        this.cacheTtlMillis = cacheTtlMillis;
        this.rateLimitCapacity = rateLimitCapacity;
        this.rateLimitRefillPerSec = rateLimitRefillPerSec;
        this.downstreamTimeoutMillis = downstreamTimeoutMillis;
    }

    public long getCacheTtlMillis() {
        return cacheTtlMillis;
    }

    public int getRateLimitCapacity() {
        return rateLimitCapacity;
    }

    public double getRateLimitRefillPerSec() {
        return rateLimitRefillPerSec;
    }

    public long getDownstreamTimeoutMillis() {
        return downstreamTimeoutMillis;
    }
}
