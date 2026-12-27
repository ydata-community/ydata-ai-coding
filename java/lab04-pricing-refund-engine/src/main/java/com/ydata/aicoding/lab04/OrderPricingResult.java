package com.ydata.aicoding.lab04;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

public final class OrderPricingResult {
    private final long originalTotalCents;
    private final long discountTotalCents;
    private final long payableTotalCents;
    private final boolean couponApplied;
    private final List<ItemPricing> itemPricings;

    public OrderPricingResult(long originalTotalCents,
                              long discountTotalCents,
                              long payableTotalCents,
                              boolean couponApplied,
                              List<ItemPricing> itemPricings) {
        this.originalTotalCents = originalTotalCents;
        this.discountTotalCents = discountTotalCents;
        this.payableTotalCents = payableTotalCents;
        this.couponApplied = couponApplied;
        this.itemPricings = Collections.unmodifiableList(
                new ArrayList<ItemPricing>(Objects.requireNonNull(itemPricings, "itemPricings must not be null")));
    }

    public long getOriginalTotalCents() {
        return originalTotalCents;
    }

    public long getDiscountTotalCents() {
        return discountTotalCents;
    }

    public long getPayableTotalCents() {
        return payableTotalCents;
    }

    public boolean isCouponApplied() {
        return couponApplied;
    }

    public List<ItemPricing> getItemPricings() {
        return itemPricings;
    }

    public long sumItemPayableCents() {
        long sum = 0L;
        for (ItemPricing item : itemPricings) {
            sum += item.getPayableCents();
        }
        return sum;
    }
}
