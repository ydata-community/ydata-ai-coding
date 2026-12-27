# Lab 04: Pricing & Refund Engine

## Problem Description

Build a financially accurate e-commerce **Pricing & Refund Engine** (`PricingEngine` and `RefundCalculator`) in Java 8 that handles:

1. **Discount Stacking Order**:
   - Step 1: Item percentage discount (`BigDecimal(String)` with `RoundingMode.HALF_UP` to integer cents).
   - Step 2: Full reduction rule applied once if post-discount subtotal `>= thresholdCents`.
   - Step 3: Coupon applied if valid at `clock.instant()` (`validFrom <= now < validTo`).
   - Total payable is floored at `0` cents (never negative).
2. **Proportional Allocation with Strict Conservation**:
   - Allocate `payableTotalCents` proportionally across items by each item's post-discount subtotal.
   - Apply **last-item residual adjustment** (capping each item at its post-discount amount) so `sum(item.payableCents) == payableTotalCents` ALWAYS holds strictly.
3. **Multi-Round Partial Refunds**:
   - Reject non-positive refund requests (`requestCents <= 0`) or unknown SKUs.
   - Enforce cumulative refunded cents per SKU `<= item.payableCents` and total cumulative refunded cents `<= order.payableTotalCents`.

## Common AI Mistakes Demonstrated in `starter` Mode

- Using `double` arithmetic (`0.29 * 100`, `19.99 * 0.85`, etc.) causing IEEE-754 floating-point drift and truncation errors.
- Independent per-item rounding without residual balancing (e.g., 3 equal items splitting 100 cents produce `33 + 33 + 33 = 99 != 100`).
- Calling `Instant.now()` directly instead of the injected `Clock`, breaking deterministic boundary testing.
- Forgetting to floor payable total at `0` when coupon exceeds order total.
- Checking `requestCents <= item.payableCents` without subtracting already-refunded amounts across multiple partial refund rounds.

## Run Commands

Run from the module directory (`java/lab04-pricing-refund-engine`) or from `java/` with `-pl lab04-pricing-refund-engine`:

```bash
# Starter mode: PublicTest passes, AcceptanceTest fails exposing AI bugs
mvn test -Dlab.mode=starter

# Solution mode (default): Both PublicTest and AcceptanceTest pass
mvn test -Dlab.mode=solution
```

## Hints

- Never construct `BigDecimal` from a `double` (`new BigDecimal(double)`); always parse from `String` (`new BigDecimal(String)`) or `BigDecimal.valueOf(long)`.
- Use `long` cents for all monetary outputs and intermediate totals once rounded.
- Keep `Clock` injected for every time-sensitive validity check: `!now.isBefore(validFrom) && now.isBefore(validTo)`.
- For allocation conservation, compute floored shares first and distribute the remaining residual cents onto the last eligible item (spilling backward if capped).
