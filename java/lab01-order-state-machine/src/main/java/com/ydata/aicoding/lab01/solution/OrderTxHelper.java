package com.ydata.aicoding.lab01.solution;

import com.ydata.aicoding.lab01.domain.OrderAction;
import com.ydata.aicoding.lab01.domain.OrderStatus;
import com.ydata.aicoding.lab01.domain.WorkOrder;
import com.ydata.aicoding.lab01.exception.IllegalStateTransitionException;
import com.ydata.aicoding.lab01.exception.OrderAuditException;
import com.ydata.aicoding.lab01.exception.OrderNotFoundException;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Separate Spring bean holding @Transactional(rollbackFor = Exception.class) boundaries
 * so AOP proxies are always invoked externally and checked exceptions roll back cleanly.
 */
@Component
@ConditionalOnProperty(name = "lab.mode", havingValue = "solution", matchIfMissing = true)
public class OrderTxHelper {

    static final RowMapper<WorkOrder> WORK_ORDER_MAPPER = new RowMapper<WorkOrder>() {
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

    public OrderTxHelper(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Transactional(rollbackFor = Exception.class)
    public WorkOrder createInTransaction(String idempotencyKey, String title, String applicant)
            throws OrderAuditException {
        String orderId = "ORD-" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        Timestamp now = Timestamp.from(Instant.now());

        if (idempotencyKey != null && !idempotencyKey.trim().isEmpty()) {
            // Primary key constraint on idempotency_records atomically serializes concurrent duplicates
            jdbcTemplate.update(
                    "INSERT INTO idempotency_records (idempotency_key, order_id) VALUES (?, ?)",
                    idempotencyKey, orderId
            );
        }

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

    @Transactional(rollbackFor = Exception.class)
    public WorkOrder transitionInTransaction(String orderId, OrderAction action) {
        List<WorkOrder> orders = jdbcTemplate.query(
                "SELECT id, idempotency_key, title, applicant, status, created_at "
                        + "FROM work_orders WHERE id = ? FOR UPDATE",
                WORK_ORDER_MAPPER,
                orderId
        );
        if (orders.isEmpty()) {
            throw new OrderNotFoundException(orderId);
        }

        WorkOrder order = orders.get(0);
        OrderStatus current = order.getStatus();
        OrderStatus target = OrderStateMachine.nextStatus(current, action);

        int updated = jdbcTemplate.update(
                "UPDATE work_orders SET status = ? WHERE id = ? AND status = ?",
                target.name(), orderId, current.name()
        );
        if (updated == 0) {
            throw new IllegalStateTransitionException(current, action);
        }

        jdbcTemplate.update(
                "INSERT INTO order_audit_logs (order_id, action, from_status, to_status, created_at) "
                        + "VALUES (?, ?, ?, ?, ?)",
                orderId, action.name(), current.name(), target.name(), Timestamp.from(Instant.now())
        );

        order.setStatus(target);
        return order;
    }
}
