package com.ydata.aicoding.lab01.solution;

import com.ydata.aicoding.lab01.domain.OrderAction;
import com.ydata.aicoding.lab01.domain.WorkOrder;
import com.ydata.aicoding.lab01.exception.OrderAuditException;
import com.ydata.aicoding.lab01.exception.OrderNotFoundException;
import com.ydata.aicoding.lab01.service.OrderService;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
@ConditionalOnProperty(name = "lab.mode", havingValue = "solution", matchIfMissing = true)
public class SolutionOrderService implements OrderService {

    private final JdbcTemplate jdbcTemplate;
    private final OrderTxHelper txHelper;

    public SolutionOrderService(JdbcTemplate jdbcTemplate, OrderTxHelper txHelper) {
        this.jdbcTemplate = jdbcTemplate;
        this.txHelper = txHelper;
    }

    @Override
    public WorkOrder createOrder(String idempotencyKey, String title, String applicant) throws OrderAuditException {
        String normalizedKey = (idempotencyKey != null && !idempotencyKey.trim().isEmpty())
                ? idempotencyKey.trim()
                : null;

        if (normalizedKey != null) {
            WorkOrder existing = findByIdempotencyKey(normalizedKey);
            if (existing != null) {
                return existing;
            }
        }

        try {
            return txHelper.createInTransaction(normalizedKey, title, applicant);
        } catch (DuplicateKeyException ex) {
            if (normalizedKey != null) {
                WorkOrder existing = findByIdempotencyKey(normalizedKey);
                if (existing != null) {
                    return existing;
                }
            }
            throw ex;
        }
    }

    @Override
    public WorkOrder transition(String orderId, OrderAction action) {
        return txHelper.transitionInTransaction(orderId, action);
    }

    @Override
    public WorkOrder getOrder(String orderId) {
        List<WorkOrder> orders = jdbcTemplate.query(
                "SELECT id, idempotency_key, title, applicant, status, created_at FROM work_orders WHERE id = ?",
                OrderTxHelper.WORK_ORDER_MAPPER,
                orderId
        );
        if (orders.isEmpty()) {
            throw new OrderNotFoundException(orderId);
        }
        return orders.get(0);
    }

    private WorkOrder findByIdempotencyKey(String idempotencyKey) {
        List<String> orderIds = jdbcTemplate.queryForList(
                "SELECT order_id FROM idempotency_records WHERE idempotency_key = ?",
                String.class,
                idempotencyKey
        );
        if (orderIds.isEmpty()) {
            return null;
        }
        return getOrder(orderIds.get(0));
    }
}
