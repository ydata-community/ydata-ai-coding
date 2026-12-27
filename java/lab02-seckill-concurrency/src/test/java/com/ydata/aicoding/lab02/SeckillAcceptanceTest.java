package com.ydata.aicoding.lab02;

import com.ydata.aicoding.lab02.domain.SeckillResult;
import com.ydata.aicoding.lab02.domain.SeckillStatus;
import com.ydata.aicoding.lab02.service.SeckillService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest
class SeckillAcceptanceTest {

    @Autowired
    private SeckillService seckillService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @BeforeEach
    void setUp() {
        jdbcTemplate.execute("DELETE FROM seckill_orders");
        jdbcTemplate.execute("DELETE FROM seckill_idempotency");
        jdbcTemplate.execute("DELETE FROM seckill_user_quota");
        jdbcTemplate.execute("DELETE FROM sku_stock");
    }

    @Test
    void sixtyConcurrentDistinctUsersFightingForTenStockMustNotOversell() throws Exception {
        final String skuId = "SKU-FLASH-10";
        final int initialStock = 10;
        final int threads = 60;
        seckillService.initStock(skuId, initialStock);

        List<SeckillResult> results = runConcurrently(threads, new TaskFactory() {
            @Override
            public SeckillResult execute(int index) {
                return seckillService.seckill("req-distinct-" + index, "user-" + index, skuId);
            }
        });

        int successCount = countByStatus(results, SeckillStatus.SUCCESS);
        int soldOutCount = countByStatus(results, SeckillStatus.SOLD_OUT);

        assertEquals(initialStock, successCount,
                "Expected exactly 10 SUCCESS orders for stock=10, got " + successCount);
        assertEquals(threads - initialStock, soldOutCount,
                "Expected exactly 50 SOLD_OUT responses, got " + soldOutCount);
        assertEquals(0, seckillService.getAvailableStock(skuId),
                "Remaining available stock must be 0");
        assertEquals(initialStock, seckillService.countOrders(skuId),
                "Persisted order count must be exactly 10");
    }

    @Test
    void twentyConcurrentRequestsWithSameRequestIdMustDecrementStockOnce() throws Exception {
        final String skuId = "SKU-IDEM-10";
        final int threads = 20;
        seckillService.initStock(skuId, 10);

        List<SeckillResult> results = runConcurrently(threads, new TaskFactory() {
            @Override
            public SeckillResult execute(int index) {
                return seckillService.seckill("req-same-001", "user-same-001", skuId);
            }
        });

        int successCount = countByStatus(results, SeckillStatus.SUCCESS);
        int duplicateCount = countByStatus(results, SeckillStatus.DUPLICATE_REQUEST);

        assertEquals(1, successCount, "Expected exactly 1 SUCCESS for 20 identical requestIds");
        assertEquals(threads - 1, duplicateCount, "Expected 19 DUPLICATE_REQUEST responses");
        assertEquals(9, seckillService.getAvailableStock(skuId), "Stock must decrement by exactly 1 (to 9)");
        assertEquals(1, seckillService.countOrders(skuId), "Exactly 1 order must be created");
    }

    @Test
    void twentyConcurrentRequestsForSameUserMustEnforceSingleItemQuota() throws Exception {
        final String skuId = "SKU-QUOTA-10";
        final int threads = 20;
        seckillService.initStock(skuId, 10);

        List<SeckillResult> results = runConcurrently(threads, new TaskFactory() {
            @Override
            public SeckillResult execute(int index) {
                return seckillService.seckill("req-quota-" + index, "user-vip-1", skuId);
            }
        });

        int successCount = countByStatus(results, SeckillStatus.SUCCESS);
        int limitExceededCount = countByStatus(results, SeckillStatus.USER_LIMIT_EXCEEDED);

        assertEquals(1, successCount, "Expected exactly 1 SUCCESS for same user with 20 requestIds");
        assertEquals(threads - 1, limitExceededCount, "Expected 19 USER_LIMIT_EXCEEDED responses");
        assertEquals(9, seckillService.getAvailableStock(skuId), "Stock must decrement by exactly 1 (to 9)");
        assertEquals(1, seckillService.countOrders(skuId), "Exactly 1 order must be created for the user");
    }

    private interface TaskFactory {
        SeckillResult execute(int index);
    }

    private List<SeckillResult> runConcurrently(int threads, final TaskFactory factory) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        final CountDownLatch ready = new CountDownLatch(threads);
        final CountDownLatch start = new CountDownLatch(1);
        List<Future<SeckillResult>> futures = new ArrayList<Future<SeckillResult>>();
        try {
            for (int i = 0; i < threads; i++) {
                final int idx = i;
                futures.add(pool.submit(new Callable<SeckillResult>() {
                    @Override
                    public SeckillResult call() throws Exception {
                        ready.countDown();
                        start.await();
                        return factory.execute(idx);
                    }
                }));
            }
            assertTrue(ready.await(5, TimeUnit.SECONDS));
            start.countDown();

            List<SeckillResult> results = new ArrayList<SeckillResult>(threads);
            for (Future<SeckillResult> future : futures) {
                results.add(future.get(10, TimeUnit.SECONDS));
            }
            return results;
        } finally {
            pool.shutdownNow();
        }
    }

    private int countByStatus(List<SeckillResult> results, SeckillStatus target) {
        int count = 0;
        for (SeckillResult result : results) {
            if (result != null && result.getStatus() == target) {
                count++;
            }
        }
        return count;
    }
}
