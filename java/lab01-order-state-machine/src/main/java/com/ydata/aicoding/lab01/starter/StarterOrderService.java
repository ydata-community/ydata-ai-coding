package com.ydata.aicoding.lab01.starter;

import com.ydata.aicoding.lab01.domain.OrderAction;
import com.ydata.aicoding.lab01.domain.OrderStatus;
import com.ydata.aicoding.lab01.domain.WorkOrder;
import com.ydata.aicoding.lab01.exception.IllegalStateTransitionException;
import com.ydata.aicoding.lab01.exception.OrderAuditException;
import com.ydata.aicoding.lab01.exception.OrderNotFoundException;
import com.ydata.aicoding.lab01.service.OrderService;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Starter implementation intentionally containing 3 classic AI-generated Java/Spring bugs:
 * 1. Self-invocation of @Transactional method + missing rollbackFor = Exception.class (checked exception leaks DB rows).
 * 2. Sloppy if-else transition logic forgetting to reject CREATED -> COMPLETED and COMPLETED -> CANCELLED.
 * 3. Non-atomic check-then-insert idempotency causing duplicate orders under concurrency.
 */
@Service
@ConditionalOnProperty(name = "lab.mode", havingValue = "starter")
public class StarterOrderService implements OrderService {

    private static final RowMapper<WorkOrder> WORK_ORDER_MAPPER = new RowMapper<WorkOrder>() {
        @Override
        public WorkOrder mapRow(ResultSet rs, int rowNum) throws SQLException {
            return new WorkOrder(
                    rs.getString("id"),
                    rs.getString("idempotency_key"),
                    rs.getString("title"),
                    rs.getString("applicant"),
                    OrderStatus.valueOf(rs.getString("status")),
                    rs.getTimestamp("created_at")
            );
        }
    };

    private final JdbcTemplate jdbcTemplate;

    public StarterOrderService(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    public WorkOrder createOrder(String idempotencyKey, String title, String applicant) throws OrderAuditException {
        // BUG 3: Non-atomic check-then-insert idempotency race condition
        if (idempotencyKey != null && !idempotencyKey.trim().isEmpty()) {
            List<String> existingIds = jdbcTemplate.queryForList(
                    "SELECT id FROM work_orders WHERE idempotency_key = ?",
                    String.class,
                    idempotencyKey
            );
            if (!existingIds.isEmpty()) {
                return getOrder(existingIds.get(0));
            }
            try {
                Thread.sleep(20L);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        // BUG 1a: Self-invocation bypasses Spring AOP @Transactional proxy!
        return this.saveOrderAndAudit(idempotencyKey, title, applicant);
    }

    // BUG 1b: Default @Transactional only rolls back RuntimeException/Error, NOT checked OrderAuditException!
    @Transactional
    public WorkOrder saveOrderAndAudit(String idempotencyKey, String title, String applicant)
            throws OrderAuditException {
        String orderId = "ORD-" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        Timestamp now = Timestamp.from(Instant.now());

        jdbcTemplate.update(
                "INSERT INTO work_orders (id, idempotency_key, title, applicant, status, created_at) "
                        + "VALUES (?, ?, ?, ?, ?, ?)",
                orderId, idempotencyKey, title, applicant, OrderStatus.CREATED.name(), now
        );

        if (title != null && title.contains("FAIL_AUDIT")) {
            throw new OrderAuditException("Audit check rejected order: " + title);
        }

        jdbcTemplate.update(
                "INSERT INTO order_audit_logs (order_id, action, from_status, to_status, created_at) "
                        + "VALUES (?, ?, ?, ?, ?)",
                orderId, "CREATE", null, OrderStatus.CREATED.name(), now
        );

        return new WorkOrder(orderId, idempotencyKey, title, applicant, OrderStatus.CREATED, now);
    }

    @Override
    @Transactional
    public WorkOrder transition(String orderId, OrderAction action) {
        WorkOrder order = getOrder(orderId);
        OrderStatus current = order.getStatus();
        OrderStatus target;

        // BUG 2: Sloppy if-else misses CREATED -> COMPLETED and COMPLETED -> CANCELLED checks
        if (action == OrderAction.APPROVE) {
            if (current != OrderStatus.CREATED) {
                throw new IllegalStateTransitionException(current, action);
            }
            target = OrderStatus.APPROVED;
        } else if (action == OrderAction.REJECT) {
            if (current != OrderStatus.CREATED) {
                throw new IllegalStateTransitionException(current, action);
            }
            target = OrderStatus.REJECTED;
        } else if (action == OrderAction.START) {
            if (current != OrderStatus.APPROVED) {
                throw new IllegalStateTransitionException(current, action);
            }
            target = OrderStatus.PROCESSING;
        } else if (action == OrderAction.COMPLETE) {
            // BUG: forgot to enforce current == OrderStatus.PROCESSING
            target = OrderStatus.COMPLETED;
        } else if (action == OrderAction.CANCEL) {
            // BUG: forgot to reject COMPLETED -> CANCELLED
            if (current == OrderStatus.REJECTED || current == OrderStatus.CANCELLED) {
                throw new IllegalStateTransitionException(current, action);
            }
            target = OrderStatus.CANCELLED;
        } else {
            throw new IllegalStateTransitionException(current, action);
        }

        jdbcTemplate.update(
                "UPDATE work_orders SET status = ? WHERE id = ?",
                target.name(), orderId
        );
        jdbcTemplate.update(
                "INSERT INTO order_audit_logs (order_id, action, from_status, to_status, created_at) "
                        + "VALUES (?, ?, ?, ?, ?)",
                orderId, action.name(), current.name(), target.name(), Timestamp.from(Instant.now())
        );

        order.setStatus(target);
        return order;
    }

    @Override
    public WorkOrder getOrder(String orderId) {
        List<WorkOrder> orders = jdbcTemplate.query(
                "SELECT id, idempotency_key, title, applicant, status, created_at FROM work_orders WHERE id = ?",
                WORK_ORDER_MAPPER,
                orderId
        );
        if (orders.isEmpty()) {
            throw new OrderNotFoundException(orderId);
        }
        return orders.get(0);
    }
}
