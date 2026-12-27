package com.ydata.aicoding.lab04;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

public final class PricingRequest {
    private final List<OrderItem> items;
    private final String discountRate;
    private final FullReductionRule fullReduction;
    private final Coupon coupon;

    public PricingRequest(List<OrderItem> items,
                          String discountRate,
                          FullReductionRule fullReduction,
                          Coupon coupon) {
        Objects.requireNonNull(items, "items must not be null");
        if (items.isEmpty()) {
            throw new IllegalArgumentException("items must not be empty");
        }
        this.items = Collections.unmodifiableList(new ArrayList<OrderItem>(items));
        this.discountRate = Objects.requireNonNull(discountRate, "discountRate must not be null");
        this.fullReduction = fullReduction;
        this.coupon = coupon;
    }

    public List<OrderItem> getItems() {
        return items;
    }

    public String getDiscountRate() {
        return discountRate;
    }

    public FullReductionRule getFullReduction() {
        return fullReduction;
    }

    public Coupon getCoupon() {
        return coupon;
    }
}
