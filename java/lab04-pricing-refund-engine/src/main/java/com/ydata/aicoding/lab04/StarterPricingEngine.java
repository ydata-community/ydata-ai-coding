package com.ydata.aicoding.lab04;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * Naive AI-generated starter implementation containing classic financial bugs:
 * 1. Uses IEEE-754 double arithmetic and truncation instead of exact BigDecimal(String).
 * 2. Allocates item payable independently via rounding without residual adjustment (breaks conservation).
 * 3. Uses Instant.now() directly instead of the injected Clock for coupon validity checks.
 * 4. Fails to floor payableTotalCents at 0 when discounts exceed subtotal.
 */
public class StarterPricingEngine implements PricingEngine {

    @Override
    public OrderPricingResult calculate(PricingRequest req, Clock clock) {
        List<OrderItem> items = req.getItems();
        double rate = Double.parseDouble(req.getDiscountRate());

        long[] originalByItem = new long[items.size()];
        long[] discountedByItem = new long[items.size()];
        long originalTotal = 0L;
        long discountedTotal = 0L;

        for (int i = 0; i < items.size(); i++) {
            OrderItem item = items.get(i);
            // BUG 1: double arithmetic & truncation causes drift (e.g. 0.29 * 100 = 28.999999999999996 -> 28)
            long origCents = (long) (Double.parseDouble(item.getUnitPriceYuan()) * 100.0 * item.getQuantity());
            long discCents = (long) (origCents * rate);
            originalByItem[i] = origCents;
            discountedByItem[i] = discCents;
            originalTotal += origCents;
            discountedTotal += discCents;
        }

        long payable = discountedTotal;

        FullReductionRule fullReduction = req.getFullReduction();
        if (fullReduction != null && discountedTotal >= fullReduction.getThresholdCents()) {
            payable -= fullReduction.getReductionCents();
        }

        boolean couponApplied = false;
        Coupon coupon = req.getCoupon();
        if (coupon != null) {
            // BUG 3: Ignores injected Clock and calls system Instant.now()
            Instant now = Instant.now();
            if (!now.isBefore(coupon.getValidFrom()) && now.isBefore(coupon.getValidTo())) {
                payable -= coupon.getDiscountCents();
                couponApplied = true;
            }
        }

        // BUG 4: Missing floor at 0 (payable can become negative)
        long discountTotal = originalTotal - payable;

        List<ItemPricing> itemPricings = new ArrayList<ItemPricing>(items.size());
        for (int i = 0; i < items.size(); i++) {
            long itemPayable;
            if (discountedTotal == 0L) {
                itemPayable = 0L;
            } else {
                // BUG 2: Independent rounding without last-item residual adjustment (e.g. 33 + 33 + 33 = 99 != 100)
                itemPayable = Math.round(((double) discountedByItem[i] / (double) discountedTotal) * payable);
            }
            itemPricings.add(new ItemPricing(items.get(i).getSkuId(), originalByItem[i], itemPayable));
        }

        return new OrderPricingResult(originalTotal, discountTotal, payable, couponApplied, itemPricings);
    }
}
