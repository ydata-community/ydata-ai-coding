package com.ydata.aicoding.lab04;

import java.time.Instant;
import java.util.Objects;

public final class Coupon {
    private final String code;
    private final long discountCents;
    private final Instant validFrom;
    private final Instant validTo;

    public Coupon(String code, long discountCents, Instant validFrom, Instant validTo) {
        this.code = Objects.requireNonNull(code, "code must not be null");
        if (discountCents < 0) {
            throw new IllegalArgumentException("discountCents must not be negative: " + discountCents);
        }
        this.discountCents = discountCents;
        this.validFrom = Objects.requireNonNull(validFrom, "validFrom must not be null");
        this.validTo = Objects.requireNonNull(validTo, "validTo must not be null");
    }

    public String getCode() {
        return code;
    }

    public long getDiscountCents() {
        return discountCents;
    }

    public Instant getValidFrom() {
        return validFrom;
    }

    public Instant getValidTo() {
        return validTo;
    }
}
