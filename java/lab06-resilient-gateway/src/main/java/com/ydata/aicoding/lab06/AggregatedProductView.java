package com.ydata.aicoding.lab06;

import java.util.Objects;

public final class AggregatedProductView {
    private final String productId;
    private final String productName;
    private final int stock;
    private final Long priceCents;
    private final boolean priceDegraded;
    private final boolean inventoryDegraded;

    public AggregatedProductView(String productId,
                                 String productName,
                                 int stock,
                                 Long priceCents,
                                 boolean priceDegraded,
                                 boolean inventoryDegraded) {
        this.productId = Objects.requireNonNull(productId, "productId must not be null");
        this.productName = productName;
        this.stock = stock;
        this.priceCents = priceCents;
        this.priceDegraded = priceDegraded;
        this.inventoryDegraded = inventoryDegraded;
    }

    public String getProductId() {
        return productId;
    }

    public String getProductName() {
        return productName;
    }

    public int getStock() {
        return stock;
    }

    public Long getPriceCents() {
        return priceCents;
    }

    public boolean isPriceDegraded() {
        return priceDegraded;
    }

    public boolean isInventoryDegraded() {
        return inventoryDegraded;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof AggregatedProductView)) {
            return false;
        }
        AggregatedProductView that = (AggregatedProductView) o;
        return stock == that.stock
                && priceDegraded == that.priceDegraded
                && inventoryDegraded == that.inventoryDegraded
                && Objects.equals(productId, that.productId)
                && Objects.equals(productName, that.productName)
                && Objects.equals(priceCents, that.priceCents);
    }

    @Override
    public int hashCode() {
        return Objects.hash(productId, productName, stock, priceCents, priceDegraded, inventoryDegraded);
    }

    @Override
    public String toString() {
        return "AggregatedProductView{productId='" + productId
                + "', productName='" + productName
                + "', stock=" + stock
                + ", priceCents=" + priceCents
                + ", priceDegraded=" + priceDegraded
                + ", inventoryDegraded=" + inventoryDegraded + '}';
    }
}
