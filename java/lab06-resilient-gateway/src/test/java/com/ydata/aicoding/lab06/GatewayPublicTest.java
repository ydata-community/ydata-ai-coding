package com.ydata.aicoding.lab06;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

class GatewayPublicTest {

    @Test
    void fastDownstreamsReturnCompleteProductViewWithoutDegradation() {
        ProductInfoClient infoClient = new ProductInfoClient() {
            @Override
            public String fetchProductName(String productId) {
                return "Wireless Mouse " + productId;
            }
        };
        InventoryClient inventoryClient = new InventoryClient() {
            @Override
            public int fetchStock(String productId) {
                return 88;
            }
        };
        PriceClient priceClient = new PriceClient() {
            @Override
            public long fetchPriceCents(String productId) {
                return 12900L;
            }
        };

        GatewayConfig config = new GatewayConfig(5_000L, 100, 10.0, 500L);
        try (ProductAggregationGateway gateway = LabFactory.createGateway(
                infoClient, inventoryClient, priceClient, config)) {
            AggregatedProductView view = gateway.getProduct("SKU-100");

            assertEquals("SKU-100", view.getProductId());
            assertEquals("Wireless Mouse SKU-100", view.getProductName());
            assertEquals(88, view.getStock());
            assertEquals(Long.valueOf(12900L), view.getPriceCents());
            assertFalse(view.isPriceDegraded());
            assertFalse(view.isInventoryDegraded());
        }
    }
}
