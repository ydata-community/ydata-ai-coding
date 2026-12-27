package com.ydata.aicoding.lab04;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Reference solution for Lab 04 PricingEngine:
 * - Exact BigDecimal(String) parsing and HALF_UP rounding to integer cents.
 * - Deterministic stacking: percentage discount -> full reduction -> coupon (using injected Clock).
 * - Payable total strictly floored at 0.
 * - Proportional item allocation with last-item residual adjustment guaranteeing
 *   sum(item.payableCents) == payableTotalCents and 0 <= item.payableCents <= itemPostDiscountCents.
 */
public class SolutionPricingEngine implements PricingEngine {

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100L);

    @Override
    public OrderPricingResult calculate(PricingRequest req, Clock clock) {
        Objects.requireNonNull(req, "req must not be null");
        Objects.requireNonNull(clock, "clock must not be null");

        List<OrderItem> items = req.getItems();
        BigDecimal discountRate = new BigDecimal(req.getDiscountRate());
        if (discountRate.compareTo(BigDecimal.ZERO) < 0 || discountRate.compareTo(BigDecimal.ONE) > 0) {
            throw new IllegalArgumentException("discountRate must be within [0, 1]: " + req.getDiscountRate());
        }

        int n = items.size();
        long[] originalByItem = new long[n];
        long[] postDiscountByItem = new long[n];
        long originalTotal = 0L;
        long postDiscountTotal = 0L;

        for (int i = 0; i < n; i++) {
            OrderItem item = items.get(i);
            BigDecimal unitYuan = new BigDecimal(item.getUnitPriceYuan());
            long origCents = unitYuan
                    .multiply(HUNDRED)
                    .multiply(BigDecimal.valueOf(item.getQuantity()))
                    .setScale(0, RoundingMode.HALF_UP)
                    .longValueExact();

            long discountedCents = BigDecimal.valueOf(origCents)
                    .multiply(discountRate)
                    .setScale(0, RoundingMode.HALF_UP)
                    .longValueExact();

            originalByItem[i] = origCents;
            postDiscountByItem[i] = discountedCents;
            originalTotal += origCents;
            postDiscountTotal += discountedCents;
        }

        long payable = postDiscountTotal;

        FullReductionRule fullReduction = req.getFullReduction();
        if (fullReduction != null && postDiscountTotal >= fullReduction.getThresholdCents()) {
            payable = Math.max(0L, payable - fullReduction.getReductionCents());
        }

        boolean couponApplied = false;
        Coupon coupon = req.getCoupon();
        if (coupon != null) {
            Instant now = clock.instant();
            if (!now.isBefore(coupon.getValidFrom()) && now.isBefore(coupon.getValidTo())) {
                payable = Math.max(0L, payable - coupon.getDiscountCents());
                couponApplied = true;
            }
        }

        long payableTotal = Math.max(0L, payable);
        long discountTotal = originalTotal - payableTotal;

        long[] allocated = allocateWithResidual(postDiscountByItem, postDiscountTotal, payableTotal);
        List<ItemPricing> itemPricings = new ArrayList<ItemPricing>(n);
        for (int i = 0; i < n; i++) {
            itemPricings.add(new ItemPricing(items.get(i).getSkuId(), originalByItem[i], allocated[i]));
        }

        return new OrderPricingResult(originalTotal, discountTotal, payableTotal, couponApplied, itemPricings);
    }

    private long[] allocateWithResidual(long[] weights, long totalWeight, long payableTotal) {
        int n = weights.length;
        long[] allocated = new long[n];
        if (payableTotal <= 0L || totalWeight <= 0L) {
            return allocated;
        }

        BigDecimal payableDec = BigDecimal.valueOf(payableTotal);
        BigDecimal totalWeightDec = BigDecimal.valueOf(totalWeight);

        long assignedSum = 0L;
        for (int i = 0; i < n; i++) {
            if (weights[i] <= 0L) {
                allocated[i] = 0L;
                continue;
            }
            long floorShare = payableDec
                    .multiply(BigDecimal.valueOf(weights[i]))
                    .divide(totalWeightDec, 0, RoundingMode.DOWN)
                    .longValueExact();
            allocated[i] = floorShare;
            assignedSum += floorShare;
        }

        long residual = payableTotal - assignedSum;
        // Apply residual to the last eligible item; spill backward only if an item hits its weight cap.
        for (int i = n - 1; i >= 0 && residual > 0L; i--) {
            long headroom = weights[i] - allocated[i];
            if (headroom > 0L) {
                long add = Math.min(headroom, residual);
                allocated[i] += add;
                residual -= add;
            }
        }

        return allocated;
    }
}
