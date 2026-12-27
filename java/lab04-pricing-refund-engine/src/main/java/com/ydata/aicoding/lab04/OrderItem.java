package com.ydata.aicoding.lab04;

import java.util.Objects;

public final class OrderItem {
    private final String skuId;
    private final String unitPriceYuan;
    private final int quantity;

    public OrderItem(String skuId, String unitPriceYuan, int quantity) {
        this.skuId = Objects.requireNonNull(skuId, "skuId must not be null");
        this.unitPriceYuan = Objects.requireNonNull(unitPriceYuan, "unitPriceYuan must not be null");
        if (quantity <= 0) {
            throw new IllegalArgumentException("quantity must be positive: " + quantity);
        }
        this.quantity = quantity;
    }

    public String getSkuId() {
        return skuId;
    }

    public String getUnitPriceYuan() {
        return unitPriceYuan;
    }

    public int getQuantity() {
        return quantity;
    }
}
