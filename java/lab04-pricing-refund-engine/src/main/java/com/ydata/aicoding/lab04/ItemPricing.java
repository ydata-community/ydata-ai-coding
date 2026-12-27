package com.ydata.aicoding.lab04;

import java.util.Objects;

public final class ItemPricing {
    private final String skuId;
    private final long originalCents;
    private final long payableCents;

    public ItemPricing(String skuId, long originalCents, long payableCents) {
        this.skuId = Objects.requireNonNull(skuId, "skuId must not be null");
        this.originalCents = originalCents;
        this.payableCents = payableCents;
    }

    public String getSkuId() {
        return skuId;
    }

    public long getOriginalCents() {
        return originalCents;
    }

    public long getPayableCents() {
        return payableCents;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof ItemPricing)) {
            return false;
        }
        ItemPricing that = (ItemPricing) o;
        return originalCents == that.originalCents
                && payableCents == that.payableCents
                && Objects.equals(skuId, that.skuId);
    }

    @Override
    public int hashCode() {
        return Objects.hash(skuId, originalCents, payableCents);
    }

    @Override
    public String toString() {
        return "ItemPricing{skuId='" + skuId + "', originalCents=" + originalCents
                + ", payableCents=" + payableCents + '}';
    }
}
