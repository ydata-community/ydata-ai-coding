package com.ydata.aicoding.lab06;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/**
 * Naive AI-generated starter gateway:
 * BUG 1: No rate limiter (never rejects burst traffic).
 * BUG 2: Naive check-then-load ConcurrentHashMap cache (causes 50x cache stampede on concurrent misses).
 * BUG 3: Calls 3 downstream services sequentially without timeout, cancellation, or graceful degradation.
 */
public class StarterAggregationGateway implements ProductAggregationGateway {

    private static final class CacheEntry {
        final AggregatedProductView value;
        final long expireAtNanos;

        CacheEntry(AggregatedProductView value, long expireAtNanos) {
            this.value = value;
            this.expireAtNanos = expireAtNanos;
        }
    }

    private final ProductInfoClient infoClient;
    private final InventoryClient inventoryClient;
    private final PriceClient priceClient;
    private final GatewayConfig config;
    private final ConcurrentHashMap<String, CacheEntry> cache = new ConcurrentHashMap<String, CacheEntry>();

    public StarterAggregationGateway(ProductInfoClient infoClient,
                                     InventoryClient inventoryClient,
                                     PriceClient priceClient,
                                     GatewayConfig config) {
        this.infoClient = infoClient;
        this.inventoryClient = inventoryClient;
        this.priceClient = priceClient;
        this.config = config;
    }

    @Override
    public AggregatedProductView getProduct(String productId) {
        // BUG 1: No rate limiting check

        // BUG 2: Non-atomic check-then-load causes stampede when multiple threads miss simultaneously
        CacheEntry entry = cache.get(productId);
        if (entry != null && System.nanoTime() < entry.expireAtNanos) {
            return entry.value;
        }

        // BUG 3: Sequential blocking calls with no timeout, no cancellation, and no graceful degradation
        String name = infoClient.fetchProductName(productId);
        int stock = inventoryClient.fetchStock(productId);
        long priceCents = priceClient.fetchPriceCents(productId);

        AggregatedProductView view = new AggregatedProductView(
                productId,
                name,
                stock,
                Long.valueOf(priceCents),
                false,
                false
        );

        if (config.getCacheTtlMillis() > 0L) {
            long expireAt = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(config.getCacheTtlMillis());
            cache.put(productId, new CacheEntry(view, expireAt));
        }

        return view;
    }

    @Override
    public void close() {
        // No-op in naive starter
    }
}
