# Lab 06: Resilient Product Aggregation Gateway

## Problem Description

Build a resilient **Product Aggregation Gateway** (`ProductAggregationGateway`) that fans out to three downstream services (`ProductInfoClient`, `InventoryClient`, `PriceClient`) and returns an `AggregatedProductView` while enforcing production resilience guarantees:

1. **Token Bucket Rate Limiting** (`TokenBucketRateLimiter`):
   - Protect the gateway against burst overload using a thread-safe token bucket (`rateLimitCapacity`, `rateLimitRefillPerSec`).
   - Reject excess traffic immediately with `RateLimitExceededException`.
2. **SingleFlight Cache Stampede Protection** (`SingleFlightCache`):
   - Cache successful non-degraded responses for `cacheTtlMillis`.
   - Deduplicate concurrent cache misses for the same `productId` using an in-flight `CompletableFuture` map so 50 simultaneous misses invoke downstream **only once**, and always clean up the in-flight entry on completion or exception.
3. **Parallel Downstream Fan-Out, Strict Timeout, Real Cancellation & Graceful Degradation**:
   - Execute `ProductInfoClient`, `InventoryClient`, and `PriceClient` in parallel on a bounded `ExecutorService` with a shared `downstreamTimeoutMillis` deadline.
   - When `PriceClient` or `InventoryClient` times out or fails, call `future.cancel(true)` (actually interrupting the hung downstream thread!) and return a graceful degraded `AggregatedProductView` (`priceDegraded=true`, `priceCents=null` or `inventoryDegraded=true`).

## Common AI Mistakes Demonstrated in `starter` Mode

- Sequential blocking downstream calls with no timeout (a slow `PriceClient` sleeping 3s blocks the entire request for 3s).
- Naive `ConcurrentHashMap` check-then-load caching without in-flight deduplication -> 50 concurrent cache misses hammer downstream 50 times (cache stampede).
- Missing rate limiter -> burst traffic is never shed.
- Missing `future.cancel(true)` -> leaked worker threads piling up when downstream hangs.

## Run Commands

Run from the module directory (`java/lab06-resilient-gateway`) or from `java/` with `-pl lab06-resilient-gateway`:

```bash
# Starter mode: PublicTest passes, AcceptanceTest fails (stampede, no rate limit, timeout/no cancellation)
mvn test -Dlab.mode=starter

# Solution mode (default): Both PublicTest and AcceptanceTest pass
mvn test -Dlab.mode=solution
```

## Hints

- Use `ConcurrentHashMap.putIfAbsent(key, newFuture)` to elect a single leader thread per cache-miss key, populate the TTL cache *before* removing the in-flight future in `finally`, and call `completeExceptionally(t)` on failure so waiting followers never hang.
- Always pass `true` to `future.cancel(true)` on timeout so `Thread.sleep` / blocking I/O in downstream clients receives `InterruptedException`.
- Bound the total aggregation wait with a shared deadline (`System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis)`).
