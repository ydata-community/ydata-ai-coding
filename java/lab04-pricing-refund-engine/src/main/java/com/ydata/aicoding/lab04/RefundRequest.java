package com.ydata.aicoding.lab04;

import java.util.Objects;

public final class RefundRequest {
    private final String skuId;
    private final long requestCents;

    public RefundRequest(String skuId, long requestCents) {
        this.skuId = Objects.requireNonNull(skuId, "skuId must not be null");
        this.requestCents = requestCents;
    }

    public String getSkuId() {
        return skuId;
    }

    public long getRequestCents() {
        return requestCents;
    }
}
