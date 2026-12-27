package com.ydata.aicoding.lab04;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PricingRefundAcceptanceTest {

    @ParameterizedTest(name = "price={0} x qty={1} @ rate={2} -> payable={3} cents")
    @CsvSource({
            "0.29, 1, 1.00, 29",
            "19.99, 5, 0.85, 8496",
            "19.99, 1, 0.50, 1000",
            "33.33, 1, 0.75, 2500",
            "19.99, 1, 0.85, 1699"
    })
    void exactDecimalPrecisionWithoutFloatingPointDrift(String unitPriceYuan,
                                                        int quantity,
                                                        String discountRate,
                                                        long expectedPayableCents) {
        PricingEngine engine = LabFactory.createPricingEngine();
        Clock clock = Clock.fixed(Instant.parse("2025-06-01T12:00:00Z"), ZoneOffset.UTC);

        PricingRequest req = new PricingRequest(
                Collections.singletonList(new OrderItem("SKU-FP", unitPriceYuan, quantity)),
                discountRate,
                null,
                null
        );

        OrderPricingResult result = engine.calculate(req, clock);
        assertEquals(expectedPayableCents, result.getPayableTotalCents());
        assertEquals(expectedPayableCents, result.getItemPricings().get(0).getPayableCents());
        assertEquals(result.getPayableTotalCents(), result.sumItemPayableCents());
    }

    @Test
    void threeEqualItemsAllocationStrictlyConservesTotalViaLastItemResidual() {
        PricingEngine engine = LabFactory.createPricingEngine();
        Instant now = Instant.parse("2025-06-01T12:00:00Z");
        Clock clock = Clock.fixed(now, ZoneOffset.UTC);

        // 3 equal items of 100 cents each = 300 cents; full reduction 200 cents -> payable = 100 cents
        // Must allocate 33 + 33 + 34 = 100 (NOT 33 + 33 + 33 = 99!)
        PricingRequest req = new PricingRequest(
                Arrays.asList(
                        new OrderItem("SKU-1", "1.00", 1),
                        new OrderItem("SKU-2", "1.00", 1),
                        new OrderItem("SKU-3", "1.00", 1)
                ),
                "1.00",
                new FullReductionRule(300L, 200L),
                null
        );

        OrderPricingResult result = engine.calculate(req, clock);
        assertEquals(300L, result.getOriginalTotalCents());
        assertEquals(200L, result.getDiscountTotalCents());
        assertEquals(100L, result.getPayableTotalCents());
        assertEquals(100L, result.sumItemPayableCents(), "Sum of item payables must strictly equal order payable");
        assertEquals(33L, result.getItemPricings().get(0).getPayableCents());
        assertEquals(33L, result.getItemPricings().get(1).getPayableCents());
        assertEquals(34L, result.getItemPricings().get(2).getPayableCents());
    }

    @Test
    void oneCentOrderWithHugeCouponFloorsPayableAtZero() {
        PricingEngine engine = LabFactory.createPricingEngine();
        // Use a window around Instant.now() so this test isolates the floor-at-zero invariant
        Instant now = Instant.now();
        Clock clock = Clock.fixed(now, ZoneOffset.UTC);

        Coupon hugeCoupon = new Coupon("BIG100", 10000L, now.minusSeconds(3600), now.plusSeconds(3600));
        PricingRequest req = new PricingRequest(
                Collections.singletonList(new OrderItem("SKU-PENNY", "0.01", 1)),
                "1.00",
                null,
                hugeCoupon
        );

        OrderPricingResult result = engine.calculate(req, clock);
        assertTrue(result.isCouponApplied());
        assertEquals(0L, result.getPayableTotalCents(), "Payable total must never be negative");
        assertEquals(1L, result.getDiscountTotalCents());
        assertEquals(0L, result.getItemPricings().get(0).getPayableCents());
    }

    @Test
    void multiRoundPartialRefundsEnforceCumulativeCap() {
        PricingEngine engine = LabFactory.createPricingEngine();
        RefundCalculator refundCalculator = LabFactory.createRefundCalculator();
        Clock clock = Clock.fixed(Instant.parse("2025-06-01T12:00:00Z"), ZoneOffset.UTC);

        PricingRequest req = new PricingRequest(
                Arrays.asList(
                        new OrderItem("SKU-A", "10.00", 1),
                        new OrderItem("SKU-B", "20.00", 1)
                ),
                "1.00",
                null,
                null
        );
        OrderPricingResult order = engine.calculate(req, clock);
        assertEquals(3000L, order.getPayableTotalCents());

        Map<String, Long> alreadyRefunded = new HashMap<String, Long>();

        // Round 1: refund 400 cents on SKU-A (payable 1000)
        RefundResult r1 = refundCalculator.calculateRefund(order, alreadyRefunded, new RefundRequest("SKU-A", 400L));
        assertTrue(r1.isApproved());
        assertEquals(400L, r1.getApprovedCents());
        assertEquals(2600L, r1.getRemainingOrderRefundableCents());
        alreadyRefunded.put("SKU-A", 400L);

        // Round 2: refund remaining 600 cents on SKU-A (cumulative = 1000 == payable)
        RefundResult r2 = refundCalculator.calculateRefund(order, alreadyRefunded, new RefundRequest("SKU-A", 600L));
        assertTrue(r2.isApproved());
        assertEquals(600L, r2.getApprovedCents());
        assertEquals(2000L, r2.getRemainingOrderRefundableCents());
        alreadyRefunded.put("SKU-A", 1000L);

        // Round 3: even 1 cent more on SKU-A must be rejected!
        RefundResult r3 = refundCalculator.calculateRefund(order, alreadyRefunded, new RefundRequest("SKU-A", 1L));
        assertFalse(r3.isApproved(), "Cumulative refunds must not exceed SKU payable amount");
        assertEquals(0L, r3.getApprovedCents());
        assertEquals(2000L, r3.getRemainingOrderRefundableCents());

        // Non-positive refund must be rejected
        RefundResult invalid = refundCalculator.calculateRefund(order, alreadyRefunded, new RefundRequest("SKU-B", 0L));
        assertFalse(invalid.isApproved());
    }

    @Test
    void couponValidityRespectsInjectedClockAtExactBoundaries() {
        PricingEngine engine = LabFactory.createPricingEngine();
        // Use a historical midnight window so Instant.now() is strictly outside
        Instant validFrom = Instant.parse("2020-01-01T00:00:00Z");
        Instant validTo = Instant.parse("2020-01-02T00:00:00Z");
        Coupon coupon = new Coupon("NEWYEAR", 500L, validFrom, validTo);

        PricingRequest req = new PricingRequest(
                Collections.singletonList(new OrderItem("SKU-1", "20.00", 1)),
                "1.00",
                null,
                coupon
        );

        // 1ms before validFrom -> invalid
        OrderPricingResult before = engine.calculate(req, Clock.fixed(validFrom.minusMillis(1), ZoneOffset.UTC));
        assertFalse(before.isCouponApplied());
        assertEquals(2000L, before.getPayableTotalCents());

        // Exactly at validFrom -> valid
        OrderPricingResult atStart = engine.calculate(req, Clock.fixed(validFrom, ZoneOffset.UTC));
        assertTrue(atStart.isCouponApplied(), "Coupon must be valid at exact validFrom");
        assertEquals(1500L, atStart.getPayableTotalCents());

        // 1ms before validTo -> valid
        OrderPricingResult justBeforeEnd = engine.calculate(req, Clock.fixed(validTo.minusMillis(1), ZoneOffset.UTC));
        assertTrue(justBeforeEnd.isCouponApplied(), "Coupon must be valid at validTo - 1ms");
        assertEquals(1500L, justBeforeEnd.getPayableTotalCents());

        // Exactly at validTo -> expired (half-open [validFrom, validTo))
        OrderPricingResult atEnd = engine.calculate(req, Clock.fixed(validTo, ZoneOffset.UTC));
        assertFalse(atEnd.isCouponApplied(), "Coupon must be expired at exact validTo");
        assertEquals(2000L, atEnd.getPayableTotalCents());
    }
}
