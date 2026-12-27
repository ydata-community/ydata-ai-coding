package com.ydata.aicoding.lab02.solution;

import com.ydata.aicoding.lab02.domain.SeckillResult;
import com.ydata.aicoding.lab02.domain.SeckillStatus;
import com.ydata.aicoding.lab02.service.SeckillService;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.PreparedStatementCreator;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;

/**
 * Concurrency-safe seckill service using:
 * 1. Primary-key table seckill_idempotency for atomic request deduplication.
 * 2. Composite PK table seckill_user_quota for atomic per-user per-SKU limit.
 * 3. Atomic SQL conditional update: UPDATE sku_stock SET available = available - 1 WHERE sku_id = ? AND available > 0.
 * 4. Strict lock ordering (idempotency -> user_quota -> sku_stock -> orders) inside TransactionTemplate.
 */
@Service
@ConditionalOnProperty(name = "lab.mode", havingValue = "solution", matchIfMissing = true)
public class SolutionSeckillService implements SeckillService {

    private final JdbcTemplate jdbcTemplate;
    private final TransactionTemplate transactionTemplate;

    public SolutionSeckillService(JdbcTemplate jdbcTemplate, PlatformTransactionManager transactionManager) {
        this.jdbcTemplate = jdbcTemplate;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
    }

    @Override
    public void initStock(final String skuId, final int stock) {
        transactionTemplate.execute(new TransactionCallback<Void>() {
            @Override
            public Void doInTransaction(TransactionStatus status) {
                jdbcTemplate.update("DELETE FROM sku_stock WHERE sku_id = ?", skuId);
                jdbcTemplate.update("INSERT INTO sku_stock (sku_id, available) VALUES (?, ?)", skuId, stock);
                return null;
            }
        });
    }

    @Override
    public SeckillResult seckill(final String requestId, final String userId, final String skuId) {
        // Fast-path check for already-committed duplicate request
        Long existingOrderId = findIdempotentOrderId(requestId);
        if (existingOrderId != null) {
            return SeckillResult.duplicate(existingOrderId);
        }

        SeckillResult txResult = transactionTemplate.execute(new TransactionCallback<SeckillResult>() {
            @Override
            public SeckillResult doInTransaction(TransactionStatus status) {
                // 1. Atomically claim request_id in seckill_idempotency
                try {
                    jdbcTemplate.update(
                            "INSERT INTO seckill_idempotency (request_id, order_id) VALUES (?, ?)",
                            requestId, 0L
                    );
                } catch (DuplicateKeyException ex) {
                    status.setRollbackOnly();
                    return SeckillResult.duplicate(null);
                }

                // 2. Atomically claim (user_id, sku_id) quota
                try {
                    jdbcTemplate.update(
                            "INSERT INTO seckill_user_quota (user_id, sku_id) VALUES (?, ?)",
                            userId, skuId
                    );
                } catch (DuplicateKeyException ex) {
                    status.setRollbackOnly();
                    return SeckillResult.userLimitExceeded();
                }

                // 3. Atomic conditional stock decrement (never goes below 0)
                int updated = jdbcTemplate.update(
                        "UPDATE sku_stock SET available = available - 1 WHERE sku_id = ? AND available > 0",
                        skuId
                );
                if (updated == 0) {
                    status.setRollbackOnly();
                    return SeckillResult.soldOut();
                }

                // 4. Create order and record final order_id in idempotency table
                Long orderId = insertOrder(requestId, userId, skuId);
                jdbcTemplate.update(
                        "UPDATE seckill_idempotency SET order_id = ? WHERE request_id = ?",
                        orderId, requestId
                );

                return SeckillResult.success(orderId);
            }
        });

        // If a concurrent duplicate occurred, fetch the committed orderId outside the rolled-back transaction
        if (txResult != null && txResult.getStatus() == SeckillStatus.DUPLICATE_REQUEST && txResult.getOrderId() == null) {
            return SeckillResult.duplicate(findIdempotentOrderId(requestId));
        }
        return txResult;
    }

    @Override
    public int getAvailableStock(String skuId) {
        Integer available = jdbcTemplate.queryForObject(
                "SELECT available FROM sku_stock WHERE sku_id = ?",
                Integer.class,
                skuId
        );
        return available == null ? 0 : available;
    }

    @Override
    public int countOrders(String skuId) {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM seckill_orders WHERE sku_id = ?",
                Integer.class,
                skuId
        );
        return count == null ? 0 : count;
    }

    private Long findIdempotentOrderId(String requestId) {
        List<Long> ids = jdbcTemplate.queryForList(
                "SELECT order_id FROM seckill_idempotency WHERE request_id = ?",
                Long.class,
                requestId
        );
        return ids.isEmpty() ? null : ids.get(0);
    }

    private Long insertOrder(final String requestId, final String userId, final String skuId) {
        final Timestamp now = Timestamp.from(Instant.now());
        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbcTemplate.update(new PreparedStatementCreator() {
            @Override
            public PreparedStatement createPreparedStatement(Connection con) throws SQLException {
                PreparedStatement ps = con.prepareStatement(
                        "INSERT INTO seckill_orders (request_id, user_id, sku_id, created_at) VALUES (?, ?, ?, ?)",
                        Statement.RETURN_GENERATED_KEYS
                );
                ps.setString(1, requestId);
                ps.setString(2, userId);
                ps.setString(3, skuId);
                ps.setTimestamp(4, now);
                return ps;
            }
        }, keyHolder);
        Number key = keyHolder.getKey();
        return key == null ? null : key.longValue();
    }
}
