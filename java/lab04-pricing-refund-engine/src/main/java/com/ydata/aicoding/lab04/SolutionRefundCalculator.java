package com.ydata.aicoding.lab04;

import java.util.Collections;
import java.util.Map;
import java.util.Objects;

/**
 * Reference solution for Lab 04 RefundCalculator:
 * - Enforces positive refund request and valid SKU.
 * - Enforces per-SKU cumulative refund cap <= SKU payableCents.
 * - Enforces order-level cumulative refund cap <= order payableTotalCents.
 */
public class SolutionRefundCalculator implements RefundCalculator {

    @Override
    public RefundResult calculateRefund(OrderPricingResult order,
                                        Map<String, Long> alreadyRefundedBySku,
                                        RefundRequest request) {
        Objects.requireNonNull(order, "order must not be null");
        Map<String, Long> refundedMap = alreadyRefundedBySku == null
                ? Collections.<String, Long>emptyMap()
                : alreadyRefundedBySku;

        long totalAlreadyRefunded = 0L;
        for (Map.Entry<String, Long> entry : refundedMap.entrySet()) {
            long val = entry.getValue() == null ? 0L : entry.getValue();
            if (val < 0L) {
                throw new IllegalArgumentException("Already refunded amount cannot be negative for SKU: " + entry.getKey());
            }
            totalAlreadyRefunded += val;
        }

        long orderRemaining = Math.max(0L, order.getPayableTotalCents() - totalAlreadyRefunded);

        if (request == null || request.getRequestCents() <= 0L) {
            return RefundResult.rejected(orderRemaining, "Refund amount must be positive");
        }

        long skuPayable = -1L;
        for (ItemPricing item : order.getItemPricings()) {
            if (item.getSkuId().equals(request.getSkuId())) {
                skuPayable = (skuPayable < 0L ? 0L : skuPayable) + item.getPayableCents();
            }
        }
        if (skuPayable < 0L) {
            return RefundResult.rejected(orderRemaining, "Unknown SKU: " + request.getSkuId());
        }

        Long skuRefundedObj = refundedMap.get(request.getSkuId());
        long skuAlreadyRefunded = skuRefundedObj == null ? 0L : skuRefundedObj;
        long skuRemaining = Math.max(0L, skuPayable - skuAlreadyRefunded);
        long maxRefundable = Math.min(skuRemaining, orderRemaining);

        if (request.getRequestCents() > maxRefundable) {
            return RefundResult.rejected(
                    orderRemaining,
                    "Refund request " + request.getRequestCents()
                            + " exceeds remaining refundable " + maxRefundable
                            + " for SKU " + request.getSkuId());
        }

        long newOrderRemaining = orderRemaining - request.getRequestCents();
        return RefundResult.approved(request.getRequestCents(), newOrderRemaining);
    }
}
