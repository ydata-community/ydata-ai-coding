package com.ydata.aicoding.lab03.domain;

public class DispatchResult {

    private final String taskId;
    private final String observedTenantId;
    private final String enrichedResult;

    public DispatchResult(String taskId, String observedTenantId, String enrichedResult) {
        this.taskId = taskId;
        this.observedTenantId = observedTenantId;
        this.enrichedResult = enrichedResult;
    }

    public String getTaskId() {
        return taskId;
    }

    public String getObservedTenantId() {
        return observedTenantId;
    }

    public String getEnrichedResult() {
        return enrichedResult;
    }

    @Override
    public String toString() {
        return "DispatchResult{taskId='" + taskId + "', observedTenantId='" + observedTenantId
                + "', enrichedResult='" + enrichedResult + "'}";
    }
}
