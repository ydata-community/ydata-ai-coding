package com.ydata.aicoding.lab02;

import com.ydata.aicoding.lab02.domain.SeckillResult;
import com.ydata.aicoding.lab02.domain.SeckillStatus;
import com.ydata.aicoding.lab02.service.SeckillService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

@SpringBootTest
class SeckillPublicTest {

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
    void singleThreadedSeckillSoldOutAndDuplicateRequest() {
        String skuId = "SKU-PUB-001";
        seckillService.initStock(skuId, 2);

        SeckillResult r1 = seckillService.seckill("req-1", "user-1", skuId);
        assertEquals(SeckillStatus.SUCCESS, r1.getStatus());
        assertNotNull(r1.getOrderId());

        SeckillResult dup = seckillService.seckill("req-1", "user-1", skuId);
        assertEquals(SeckillStatus.DUPLICATE_REQUEST, dup.getStatus());
        assertEquals(r1.getOrderId(), dup.getOrderId());

        SeckillResult r2 = seckillService.seckill("req-2", "user-2", skuId);
        assertEquals(SeckillStatus.SUCCESS, r2.getStatus());
        assertNotNull(r2.getOrderId());

        SeckillResult r3 = seckillService.seckill("req-3", "user-3", skuId);
        assertEquals(SeckillStatus.SOLD_OUT, r3.getStatus());

        assertEquals(0, seckillService.getAvailableStock(skuId));
        assertEquals(2, seckillService.countOrders(skuId));
    }
}
