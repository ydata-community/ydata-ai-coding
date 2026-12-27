package com.ydata.aicoding.lab04;

public final class RefundResult {
    private final boolean approved;
    private final long approvedCents;
    private final long remainingOrderRefundableCents;
    private final String rejectReason;

    public RefundResult(boolean approved,
                        long approvedCents,
                        long remainingOrderRefundableCents,
                        String rejectReason) {
        this.approved = approved;
        this.approvedCents = approvedCents;
        this.remainingOrderRefundableCents = remainingOrderRefundableCents;
        this.rejectReason = rejectReason;
    }

    public static RefundResult approved(long approvedCents, long remainingOrderRefundableCents) {
        return new RefundResult(true, approvedCents, remainingOrderRefundableCents, null);
    }

    public static RefundResult rejected(long remainingOrderRefundableCents, String rejectReason) {
        return new RefundResult(false, 0L, remainingOrderRefundableCents, rejectReason);
    }

    public boolean isApproved() {
        return approved;
    }

    public long getApprovedCents() {
        return approvedCents;
    }

    public long getRemainingOrderRefundableCents() {
        return remainingOrderRefundableCents;
    }

    public String getRejectReason() {
        return rejectReason;
    }
}
