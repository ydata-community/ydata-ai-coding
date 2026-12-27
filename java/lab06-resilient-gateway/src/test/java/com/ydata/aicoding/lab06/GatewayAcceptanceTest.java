package com.ydata.aicoding.lab06;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GatewayAcceptanceTest {

    @Test
    void singleFlightPreventsCacheStampedeUnder50ConcurrentMisses() throws Exception {
        final AtomicInteger infoCalls = new AtomicInteger(0);
        final AtomicInteger invCalls = new AtomicInteger(0);
        final AtomicInteger priceCalls = new AtomicInteger(0);

        ProductInfoClient infoClient = new ProductInfoClient() {
            @Override
            public String fetchProductName(String productId) {
                infoCalls.incrementAndGet();
                sleepQuietly(120L);
                return "Hot Item " + productId;
            }
        };
        InventoryClient inventoryClient = new InventoryClient() {
            @Override
            public int fetchStock(String productId) {
                invCalls.incrementAndGet();
                sleepQuietly(80L);
                return 500;
            }
        };
        PriceClient priceClient = new PriceClient() {
            @Override
            public long fetchPriceCents(String productId) {
                priceCalls.incrementAndGet();
                sleepQuietly(80L);
                return 9900L;
            }
        };

        GatewayConfig config = new GatewayConfig(10_000L, 1000, 100.0, 1_000L);
        final int concurrency = 50;
        ExecutorService callers = Executors.newFixedThreadPool(concurrency);

        try (final ProductAggregationGateway gateway = LabFactory.createGateway(
                infoClient, inventoryClient, priceClient, config)) {
            final CountDownLatch ready = new CountDownLatch(concurrency);
            final CountDownLatch start = new CountDownLatch(1);
            List<Future<AggregatedProductView>> futures = new ArrayList<Future<AggregatedProductView>>(concurrency);

            for (int i = 0; i < concurrency; i++) {
                futures.add(callers.submit(new Callable<AggregatedProductView>() {
                    @Override
                    public AggregatedProductView call() throws Exception {
                        ready.countDown();
                        start.await();
                        return gateway.getProduct("SKU-HOT-1");
                    }
                }));
            }

            assertTrue(ready.await(3L, TimeUnit.SECONDS));
            start.countDown();

            for (Future<AggregatedProductView> future : futures) {
                AggregatedProductView view = future.get(5L, TimeUnit.SECONDS);
                assertEquals("Hot Item SKU-HOT-1", view.getProductName());
                assertEquals(500, view.getStock());
                assertEquals(Long.valueOf(9900L), view.getPriceCents());
                assertFalse(view.isPriceDegraded());
                assertFalse(view.isInventoryDegraded());
            }

            assertEquals(1, infoCalls.get(), "SingleFlight must coalesce 50 concurrent cache misses into 1 downstream call");
            assertEquals(1, invCalls.get(), "InventoryClient should only be invoked once");
            assertEquals(1, priceCalls.get(), "PriceClient should only be invoked once");
        } finally {
            callers.shutdownNow();
        }
    }

    @Test
    void tokenBucketRateLimiterRejectsBurstAboveCapacity() {
        ProductInfoClient infoClient = new ProductInfoClient() {
            @Override
            public String fetchProductName(String productId) {
                return "Item " + productId;
            }
        };
        InventoryClient inventoryClient = new InventoryClient() {
            @Override
            public int fetchStock(String productId) {
                return 10;
            }
        };
        PriceClient priceClient = new PriceClient() {
            @Override
            public long fetchPriceCents(String productId) {
                return 1000L;
            }
        };

        GatewayConfig config = new GatewayConfig(5_000L, 10, 1.0, 500L);
        int succeeded = 0;
        int rateLimited = 0;

        try (ProductAggregationGateway gateway = LabFactory.createGateway(
                infoClient, inventoryClient, priceClient, config)) {
            for (int i = 0; i < 25; i++) {
                try {
                    AggregatedProductView view = gateway.getProduct("BURST-SKU-" + i);
                    assertEquals("Item BURST-SKU-" + i, view.getProductName());
                    succeeded++;
                } catch (RateLimitExceededException expected) {
                    rateLimited++;
                }
            }
        }

        assertTrue(succeeded >= 9 && succeeded <= 12,
                "Expected ~10 requests to succeed under capacity=10, got " + succeeded);
        assertTrue(rateLimited >= 13,
                "Expected excess burst requests to throw RateLimitExceededException, got " + rateLimited);
    }

    @Test
    void slowPriceClientTimesOutGracefullyDegradesAndCancelsHungThread() throws Exception {
        final CountDownLatch priceInterrupted = new CountDownLatch(1);

        ProductInfoClient infoClient = new ProductInfoClient() {
            @Override
            public String fetchProductName(String productId) {
                sleepQuietly(20L);
                return "Mechanical Keyboard";
            }
        };
        InventoryClient inventoryClient = new InventoryClient() {
            @Override
            public int fetchStock(String productId) {
                sleepQuietly(20L);
                return 42;
            }
        };
        PriceClient priceClient = new PriceClient() {
            @Override
            public long fetchPriceCents(String productId) {
                try {
                    Thread.sleep(3_000L);
                    return 49900L;
                } catch (InterruptedException e) {
                    priceInterrupted.countDown();
                    Thread.currentThread().interrupt();
                    throw new RuntimeException("Price fetch interrupted", e);
                }
            }
        };

        GatewayConfig config = new GatewayConfig(5_000L, 100, 10.0, 200L);
        try (ProductAggregationGateway gateway = LabFactory.createGateway(
                infoClient, inventoryClient, priceClient, config)) {
            long startNanos = System.nanoTime();
            AggregatedProductView view = gateway.getProduct("SKU-SLOW-PRICE");
            long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);

            assertTrue(elapsedMs < 600L,
                    "Gateway must degrade within timeout SLA (<600ms), took " + elapsedMs + "ms");
            assertEquals("Mechanical Keyboard", view.getProductName());
            assertEquals(42, view.getStock());
            assertFalse(view.isInventoryDegraded());
            assertTrue(view.isPriceDegraded(), "Timed-out price call must be marked priceDegraded=true");
            assertNull(view.getPriceCents(), "Degraded priceCents must be null");
            assertTrue(priceInterrupted.await(1L, TimeUnit.SECONDS),
                    "Timed-out downstream task must be cancelled via future.cancel(true)");
        }
    }

    private static void sleepQuietly(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
