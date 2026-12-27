package com.ydata.aicoding.lab04;

public final class FullReductionRule {
    private final long thresholdCents;
    private final long reductionCents;

    public FullReductionRule(long thresholdCents, long reductionCents) {
        if (thresholdCents < 0 || reductionCents < 0) {
            throw new IllegalArgumentException("thresholdCents and reductionCents must be non-negative");
        }
        this.thresholdCents = thresholdCents;
        this.reductionCents = reductionCents;
    }

    public long getThresholdCents() {
        return thresholdCents;
    }

    public long getReductionCents() {
        return reductionCents;
    }
}
