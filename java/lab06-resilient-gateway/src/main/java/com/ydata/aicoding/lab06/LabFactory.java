package com.ydata.aicoding.lab06;

public final class LabFactory {
    private LabFactory() {
    }

    public static String mode() {
        return System.getProperty("lab.mode", "solution").trim().toLowerCase();
    }

    public static ProductAggregationGateway createGateway(ProductInfoClient infoClient,
                                                          InventoryClient inventoryClient,
                                                          PriceClient priceClient,
                                                          GatewayConfig config) {
        if ("starter".equals(mode())) {
            return new StarterAggregationGateway(infoClient, inventoryClient, priceClient, config);
        }
        return new SolutionAggregationGateway(infoClient, inventoryClient, priceClient, config);
    }
}
