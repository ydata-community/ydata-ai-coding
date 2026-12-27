package com.ydata.aicoding.lab05;

import java.util.Objects;

public final class ReconcileSummary {
    private final long matchedCount;
    private final long missingInChannelCount;
    private final long missingInPlatformCount;
    private final long amountMismatchCount;
    private final long matchedAmountTotalCents;

    public ReconcileSummary(long matchedCount,
                            long missingInChannelCount,
                            long missingInPlatformCount,
                            long amountMismatchCount,
                            long matchedAmountTotalCents) {
        this.matchedCount = matchedCount;
        this.missingInChannelCount = missingInChannelCount;
        this.missingInPlatformCount = missingInPlatformCount;
        this.amountMismatchCount = amountMismatchCount;
        this.matchedAmountTotalCents = matchedAmountTotalCents;
    }

    public long getMatchedCount() {
        return matchedCount;
    }

    public long getMissingInChannelCount() {
        return missingInChannelCount;
    }

    public long getMissingInPlatformCount() {
        return missingInPlatformCount;
    }

    public long getAmountMismatchCount() {
        return amountMismatchCount;
    }

    public long getMatchedAmountTotalCents() {
        return matchedAmountTotalCents;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof ReconcileSummary)) {
            return false;
        }
        ReconcileSummary that = (ReconcileSummary) o;
        return matchedCount == that.matchedCount
                && missingInChannelCount == that.missingInChannelCount
                && missingInPlatformCount == that.missingInPlatformCount
                && amountMismatchCount == that.amountMismatchCount
                && matchedAmountTotalCents == that.matchedAmountTotalCents;
    }

    @Override
    public int hashCode() {
        return Objects.hash(matchedCount, missingInChannelCount, missingInPlatformCount,
                amountMismatchCount, matchedAmountTotalCents);
    }

    @Override
    public String toString() {
        return "ReconcileSummary{matchedCount=" + matchedCount
                + ", missingInChannelCount=" + missingInChannelCount
                + ", missingInPlatformCount=" + missingInPlatformCount
                + ", amountMismatchCount=" + amountMismatchCount
                + ", matchedAmountTotalCents=" + matchedAmountTotalCents + '}';
    }
}
