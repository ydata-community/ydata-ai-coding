package com.ydata.aicoding.lab02.domain;

public class SeckillResult {
    private final SeckillStatus status;
    private final Long orderId;
    private final String message;

    public SeckillResult(SeckillStatus status, Long orderId, String message) {
        this.status = status;
        this.orderId = orderId;
        this.message = message;
    }

    public static SeckillResult success(Long orderId) {
        return new SeckillResult(SeckillStatus.SUCCESS, orderId, "Order placed successfully");
    }

    public static SeckillResult soldOut() {
        return new SeckillResult(SeckillStatus.SOLD_OUT, null, "SKU sold out");
    }

    public static SeckillResult duplicate(Long existingOrderId) {
        return new SeckillResult(SeckillStatus.DUPLICATE_REQUEST, existingOrderId, "Duplicate request");
    }

    public static SeckillResult userLimitExceeded() {
        return new SeckillResult(SeckillStatus.USER_LIMIT_EXCEEDED, null, "User purchase limit exceeded");
    }

    public SeckillStatus getStatus() {
        return status;
    }

    public Long getOrderId() {
        return orderId;
    }

    public String getMessage() {
        return message;
    }

    @Override
    public String toString() {
        return "SeckillResult{status=" + status + ", orderId=" + orderId + ", message='" + message + "'}";
    }
}
