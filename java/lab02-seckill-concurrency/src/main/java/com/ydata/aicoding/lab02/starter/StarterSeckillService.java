package com.ydata.aicoding.lab02.starter;

import com.ydata.aicoding.lab02.domain.SeckillResult;
import com.ydata.aicoding.lab02.service.SeckillService;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.PreparedStatementCreator;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;

/**
 * Starter implementation demonstrating the classic Java/Spring interview killer bug:
 * combining @Transactional and synchronized on the SAME Spring bean method!
 *
 * The synchronized monitor is released BEFORE Spring's AOP proxy commits the transaction.
 * Under READ_COMMITTED, the next thread enters synchronized and reads stale uncommitted rows,
 * causing overselling, duplicate orders on retried requestIds, and user quota bypass.
 */
@Service
@ConditionalOnProperty(name = "lab.mode", havingValue = "starter")
public class StarterSeckillService implements SeckillService {

    private final JdbcTemplate jdbcTemplate;

    public StarterSeckillService(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    @Transactional
    public void initStock(String skuId, int stock) {
        jdbcTemplate.update("DELETE FROM sku_stock WHERE sku_id = ?", skuId);
        jdbcTemplate.update("INSERT INTO sku_stock (sku_id, available) VALUES (?, ?)", skuId, stock);
    }

    @Override
    @Transactional
    public synchronized SeckillResult seckill(final String requestId, final String userId, final String skuId) {
        // Simulate realistic DB commit network RTT after exiting synchronized block
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void beforeCommit(boolean readOnly) {
                    try {
                        Thread.sleep(15L);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                }
            });
        }

        // BUG 1: Naive SELECT check misses uncommitted rows from concurrent threads
        List<Long> existingOrders = jdbcTemplate.queryForList(
                "SELECT id FROM seckill_orders WHERE request_id = ?",
                Long.class,
                requestId
        );
        if (!existingOrders.isEmpty()) {
            return SeckillResult.duplicate(existingOrders.get(0));
        }

        // BUG 2: Naive SELECT COUNT check misses uncommitted orders for the same user
        Integer userOrderCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM seckill_orders WHERE user_id = ? AND sku_id = ?",
                Integer.class,
                userId, skuId
        );
        if (userOrderCount != null && userOrderCount > 0) {
            return SeckillResult.userLimitExceeded();
        }

        // BUG 3: Check-then-set stock read using stale uncommitted value
        Integer available = jdbcTemplate.queryForObject(
                "SELECT available FROM sku_stock WHERE sku_id = ?",
                Integer.class,
                skuId
        );
        if (available == null || available <= 0) {
            return SeckillResult.soldOut();
        }

        // Simulate validation / GC pause
        try {
            Thread.sleep(5L);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }

        // Lost update: writes back (staleAvailable - 1) instead of atomic SQL decrement
        jdbcTemplate.update(
                "UPDATE sku_stock SET available = ? WHERE sku_id = ?",
                available - 1, skuId
        );

        Long orderId = insertOrder(requestId, userId, skuId);
        return SeckillResult.success(orderId);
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
