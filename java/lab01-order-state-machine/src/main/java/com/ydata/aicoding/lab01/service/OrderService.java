package com.ydata.aicoding.lab01.service;

import com.ydata.aicoding.lab01.domain.OrderAction;
import com.ydata.aicoding.lab01.domain.WorkOrder;
import com.ydata.aicoding.lab01.exception.OrderAuditException;

public interface OrderService {

    WorkOrder createOrder(String idempotencyKey, String title, String applicant) throws OrderAuditException;

    WorkOrder transition(String orderId, OrderAction action);

    WorkOrder getOrder(String orderId);
}
