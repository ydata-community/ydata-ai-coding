package com.ydata.aicoding.lab04;

import java.util.Map;

/**
 * Naive AI-generated starter refund calculator:
 * BUG: Checks requestCents <= item.payableCents without subtracting alreadyRefundedBySku,
 * allowing multiple partial refund rounds to exceed actual paid amount.
 */
public class StarterRefundCalculator implements RefundCalculator {

    @Override
    public RefundResult calculateRefund(OrderPricingResult order,
                                        Map<String, Long> alreadyRefundedBySku,
                                        RefundRequest request) {
        if (request == null || request.getRequestCents() <= 0L) {
            return RefundResult.rejected(order.getPayableTotalCents(), "Refund amount must be positive");
        }

        long skuPayable = -1L;
        for (ItemPricing item : order.getItemPricings()) {
            if (item.getSkuId().equals(request.getSkuId())) {
                skuPayable = (skuPayable < 0L ? 0L : skuPayable) + item.getPayableCents();
            }
        }
        if (skuPayable < 0L) {
            return RefundResult.rejected(order.getPayableTotalCents(), "Unknown SKU: " + request.getSkuId());
        }

        // BUG: Ignores alreadyRefundedBySku when validating per-SKU and order-level caps!
        if (request.getRequestCents() > skuPayable) {
            return RefundResult.rejected(order.getPayableTotalCents(), "Exceeds SKU payable amount");
        }

        long remaining = order.getPayableTotalCents() - request.getRequestCents();
        return RefundResult.approved(request.getRequestCents(), Math.max(0L, remaining));
    }
}
