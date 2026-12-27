package com.ydata.aicoding.lab04;

public final class LabFactory {
    private LabFactory() {
    }

    public static String mode() {
        return System.getProperty("lab.mode", "solution").trim().toLowerCase();
    }

    public static PricingEngine createPricingEngine() {
        if ("starter".equals(mode())) {
            return new StarterPricingEngine();
        }
        return new SolutionPricingEngine();
    }

    public static RefundCalculator createRefundCalculator() {
        if ("starter".equals(mode())) {
            return new StarterRefundCalculator();
        }
        return new SolutionRefundCalculator();
    }
}
