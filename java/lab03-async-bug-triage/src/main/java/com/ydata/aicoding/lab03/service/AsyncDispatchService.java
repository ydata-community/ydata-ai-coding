package com.ydata.aicoding.lab03.service;

import com.ydata.aicoding.lab03.domain.DispatchResult;

public interface AsyncDispatchService {

    DispatchResult processBatch(String tenantId, String taskId, String payload);
}
