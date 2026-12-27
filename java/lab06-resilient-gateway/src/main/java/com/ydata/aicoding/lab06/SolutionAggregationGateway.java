package com.ydata.aicoding.lab06;

import java.util.Objects;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * Reference solution for Lab 06 ProductAggregationGateway:
 * 1. TokenBucketRateLimiter rejects excess burst traffic with RateLimitExceededException.
 * 2. SingleFlightCache coalesces concurrent misses for the same productId into a single downstream fan-out.
 * 3. Parallel downstream execution on a bounded ExecutorService with a shared deadline timeout,
 *    calling future.cancel(true) on timed-out calls and gracefully degrading price/inventory fields.
 */
public class SolutionAggregationGateway implements ProductAggregationGateway {

    private final ProductInfoClient infoClient;
    private final InventoryClient inventoryClient;
    private final PriceClient priceClient;
    private final GatewayConfig config;
    private final TokenBucketRateLimiter rateLimiter;
    private final SingleFlightCache<AggregatedProductView> singleFlightCache;
    private final ExecutorService downstreamExecutor;

    public SolutionAggregationGateway(ProductInfoClient infoClient,
                                      InventoryClient inventoryClient,
                                      PriceClient priceClient,
                                      GatewayConfig config) {
        this.infoClient = Objects.requireNonNull(infoClient, "infoClient must not be null");
        this.inventoryClient = Objects.requireNonNull(inventoryClient, "inventoryClient must not be null");
        this.priceClient = Objects.requireNonNull(priceClient, "priceClient must not be null");
        this.config = Objects.requireNonNull(config, "config must not be null");

        this.rateLimiter = new TokenBucketRateLimiter(
                config.getRateLimitCapacity(),
                config.getRateLimitRefillPerSec()
        );
        this.singleFlightCache = new SingleFlightCache<AggregatedProductView>(
                config.getCacheTtlMillis(),
                new Predicate<AggregatedProductView>() {
                    @Override
                    public boolean test(AggregatedProductView view) {
                        return !view.isPriceDegraded() && !view.isInventoryDegraded();
                    }
                }
        );

        final AtomicInteger seq = new AtomicInteger(1);
        ThreadFactory factory = new ThreadFactory() {
            @Override
            public Thread newThread(Runnable r) {
                Thread t = new Thread(r, "gateway-downstream-" + seq.getAndIncrement());
                t.setDaemon(true);
                return t;
            }
        };
        this.downstreamExecutor = new ThreadPoolExecutor(
                8,
                32,
                30L,
                TimeUnit.SECONDS,
                new ArrayBlockingQueue<Runnable>(256),
                factory,
                new ThreadPoolExecutor.AbortPolicy()
        );
    }

    @Override
    public AggregatedProductView getProduct(final String productId) {
        Objects.requireNonNull(productId, "productId must not be null");
        if (!rateLimiter.tryAcquire()) {
            throw new RateLimitExceededException("Rate limit exceeded for product: " + productId);
        }

        return singleFlightCache.getOrLoad(productId, new Supplier<AggregatedProductView>() {
            @Override
            public AggregatedProductView get() {
                return fetchAggregated(productId);
            }
        });
    }

    private AggregatedProductView fetchAggregated(final String productId) {
        long deadlineNanos = System.nanoTime()
                + TimeUnit.MILLISECONDS.toNanos(config.getDownstreamTimeoutMillis());

        Future<String> infoFuture = downstreamExecutor.submit(new Callable<String>() {
            @Override
            public String call() {
                return infoClient.fetchProductName(productId);
            }
        });
        Future<Integer> invFuture = downstreamExecutor.submit(new Callable<Integer>() {
            @Override
            public Integer call() {
                return Integer.valueOf(inventoryClient.fetchStock(productId));
            }
        });
        Future<Long> priceFuture = downstreamExecutor.submit(new Callable<Long>() {
            @Override
            public Long call() {
                return Long.valueOf(priceClient.fetchPriceCents(productId));
            }
        });

        String productName;
        try {
            productName = awaitWithDeadline(infoFuture, deadlineNanos);
        } catch (TimeoutException e) {
            infoFuture.cancel(true);
            invFuture.cancel(true);
            priceFuture.cancel(true);
            throw new RuntimeException("Product info timed out for " + productId, e);
        } catch (ExecutionException e) {
            invFuture.cancel(true);
            priceFuture.cancel(true);
            throw new RuntimeException("Product info failed for " + productId, e.getCause());
        } catch (InterruptedException e) {
            infoFuture.cancel(true);
            invFuture.cancel(true);
            priceFuture.cancel(true);
            Thread.currentThread().interrupt();
            throw new RuntimeException("Interrupted while fetching product info for " + productId, e);
        }

        int stock = 0;
        boolean inventoryDegraded = false;
        try {
            stock = awaitWithDeadline(invFuture, deadlineNanos).intValue();
        } catch (TimeoutException e) {
            invFuture.cancel(true);
            inventoryDegraded = true;
        } catch (ExecutionException e) {
            invFuture.cancel(true);
            inventoryDegraded = true;
        } catch (InterruptedException e) {
            invFuture.cancel(true);
            priceFuture.cancel(true);
            Thread.currentThread().interrupt();
            throw new RuntimeException("Interrupted while fetching inventory for " + productId, e);
        }

        Long priceCents = null;
        boolean priceDegraded = false;
        try {
            priceCents = awaitWithDeadline(priceFuture, deadlineNanos);
        } catch (TimeoutException e) {
            priceFuture.cancel(true);
            priceDegraded = true;
        } catch (ExecutionException e) {
            priceFuture.cancel(true);
            priceDegraded = true;
        } catch (InterruptedException e) {
            priceFuture.cancel(true);
            Thread.currentThread().interrupt();
            throw new RuntimeException("Interrupted while fetching price for " + productId, e);
        }

        return new AggregatedProductView(
                productId,
                productName,
                stock,
                priceCents,
                priceDegraded,
                inventoryDegraded
        );
    }

    private <T> T awaitWithDeadline(Future<T> future, long deadlineNanos)
            throws InterruptedException, ExecutionException, TimeoutException {
        if (future.isDone()) {
            return future.get();
        }
        long remainingNanos = deadlineNanos - System.nanoTime();
        if (remainingNanos <= 0L) {
            throw new TimeoutException("Downstream deadline exceeded");
        }
        return future.get(remainingNanos, TimeUnit.NANOSECONDS);
    }

    @Override
    public void close() {
        downstreamExecutor.shutdownNow();
        try {
            downstreamExecutor.awaitTermination(3L, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
