package com.ydata.aicoding.lab06;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * TTL cache with SingleFlight in-flight request coalescing:
 * Concurrent cache misses for the same key share a single leader execution,
 * preventing cache stampede while always cleaning up in-flight state on completion or failure.
 */
public class SingleFlightCache<V> {

    private static final class CacheEntry<V> {
        final V value;
        final long expireAtNanos;

        CacheEntry(V value, long expireAtNanos) {
            this.value = value;
            this.expireAtNanos = expireAtNanos;
        }
    }

    private final long ttlNanos;
    private final Predicate<V> cacheablePredicate;
    private final ConcurrentHashMap<String, CacheEntry<V>> cache = new ConcurrentHashMap<String, CacheEntry<V>>();
    private final ConcurrentHashMap<String, CompletableFuture<V>> inFlight =
            new ConcurrentHashMap<String, CompletableFuture<V>>();

    public SingleFlightCache(long ttlMillis, Predicate<V> cacheablePredicate) {
        this.ttlNanos = TimeUnit.MILLISECONDS.toNanos(Math.max(0L, ttlMillis));
        this.cacheablePredicate = cacheablePredicate;
    }

    public V getOrLoad(String key, Supplier<V> loader) {
        if (ttlNanos > 0L) {
            CacheEntry<V> cached = cache.get(key);
            if (cached != null && System.nanoTime() < cached.expireAtNanos) {
                return cached.value;
            }
        }

        CompletableFuture<V> newFuture = new CompletableFuture<V>();
        CompletableFuture<V> existing = inFlight.putIfAbsent(key, newFuture);
        if (existing != null) {
            return awaitFuture(existing);
        }

        try {
            // Double-check cache after winning leadership in case a previous leader just populated it
            if (ttlNanos > 0L) {
                CacheEntry<V> cached = cache.get(key);
                if (cached != null && System.nanoTime() < cached.expireAtNanos) {
                    newFuture.complete(cached.value);
                    return cached.value;
                }
            }

            V loaded = loader.get();
            if (ttlNanos > 0L && loaded != null && (cacheablePredicate == null || cacheablePredicate.test(loaded))) {
                cache.put(key, new CacheEntry<V>(loaded, System.nanoTime() + ttlNanos));
            }
            newFuture.complete(loaded);
            return loaded;
        } catch (Throwable t) {
            newFuture.completeExceptionally(t);
            if (t instanceof RuntimeException) {
                throw (RuntimeException) t;
            }
            if (t instanceof Error) {
                throw (Error) t;
            }
            throw new RuntimeException(t);
        } finally {
            inFlight.remove(key, newFuture);
        }
    }

    private V awaitFuture(CompletableFuture<V> future) {
        try {
            return future.get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RuntimeException("Interrupted while waiting for SingleFlight result", e);
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof RuntimeException) {
                throw (RuntimeException) cause;
            }
            if (cause instanceof Error) {
                throw (Error) cause;
            }
            throw new RuntimeException(cause);
        }
    }
}
