package com.ydata.aicoding.lab04;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.Collections;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PricingRefundPublicTest {

    @Test
    void evenPricesWithFullReductionCouponAndSingleFullRefund() {
        PricingEngine pricingEngine = LabFactory.createPricingEngine();
        RefundCalculator refundCalculator = LabFactory.createRefundCalculator();

        Instant now = Instant.now();
        Clock clock = Clock.fixed(now, ZoneOffset.UTC);

        OrderItem itemA = new OrderItem("SKU-A", "100.00", 1);
        OrderItem itemB = new OrderItem("SKU-B", "100.00", 1);
        FullReductionRule rule = new FullReductionRule(15000L, 2000L);
        Coupon coupon = new Coupon("WELCOME10", 1000L, now.minusSeconds(3600), now.plusSeconds(3600));

        PricingRequest request = new PricingRequest(
                Arrays.asList(itemA, itemB),
                "1.00",
                rule,
                coupon
        );

        OrderPricingResult result = pricingEngine.calculate(request, clock);

        assertEquals(20000L, result.getOriginalTotalCents());
        assertEquals(3000L, result.getDiscountTotalCents());
        assertEquals(17000L, result.getPayableTotalCents());
        assertTrue(result.isCouponApplied());
        assertEquals(2, result.getItemPricings().size());
        assertEquals(8500L, result.getItemPricings().get(0).getPayableCents());
        assertEquals(8500L, result.getItemPricings().get(1).getPayableCents());
        assertEquals(17000L, result.sumItemPayableCents());

        RefundResult refund = refundCalculator.calculateRefund(
                result,
                Collections.<String, Long>emptyMap(),
                new RefundRequest("SKU-A", 8500L)
        );
        assertTrue(refund.isApproved());
        assertEquals(8500L, refund.getApprovedCents());
        assertEquals(8500L, refund.getRemainingOrderRefundableCents());
    }
}
