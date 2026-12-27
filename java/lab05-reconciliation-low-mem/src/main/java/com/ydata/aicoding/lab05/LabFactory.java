package com.ydata.aicoding.lab05;

public final class LabFactory {
    private LabFactory() {
    }

    public static String mode() {
        return System.getProperty("lab.mode", "solution").trim().toLowerCase();
    }

    public static BillReconciler createBillReconciler() {
        if ("starter".equals(mode())) {
            return new StarterBillReconciler();
        }
        return new SolutionBillReconciler();
    }

    public static WebhookDispatcher createWebhookDispatcher(int workerCount, int queueCapacity) {
        if ("starter".equals(mode())) {
            return new StarterWebhookDispatcher(workerCount, queueCapacity);
        }
        return new SolutionWebhookDispatcher(workerCount, queueCapacity);
    }
}
