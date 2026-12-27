package com.ydata.aicoding.lab06;

public interface ProductAggregationGateway extends AutoCloseable {
    AggregatedProductView getProduct(String productId);

    @Override
    void close();
}
