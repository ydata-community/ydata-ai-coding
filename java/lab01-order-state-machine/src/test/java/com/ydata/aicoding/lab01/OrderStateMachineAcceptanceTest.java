package com.ydata.aicoding.lab01;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ydata.aicoding.lab01.domain.CreateOrderRequest;
import com.ydata.aicoding.lab01.domain.OrderAction;
import com.ydata.aicoding.lab01.domain.OrderStatus;
import com.ydata.aicoding.lab01.domain.TransitionRequest;
import com.ydata.aicoding.lab01.domain.WorkOrder;
import com.ydata.aicoding.lab01.service.OrderService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class OrderStateMachineAcceptanceTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private OrderService orderService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @BeforeEach
    void setUp() {
        jdbcTemplate.execute("DELETE FROM order_audit_logs");
        jdbcTemplate.execute("DELETE FROM idempotency_records");
        jdbcTemplate.execute("DELETE FROM work_orders");
    }

    @Test
    void illegalTransitionsCreatedToCompletedAndCompletedToCancelledMustBeRejectedWith409() throws Exception {
        // 1. CREATED -> COMPLETE must fail with HTTP 409
        WorkOrder order1 = createViaHttp("idem-illegal-1", "Direct Complete Attempt", "alice");
        mockMvc.perform(post("/api/orders/" + order1.getId() + "/transition")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new TransitionRequest(OrderAction.COMPLETE))))
                .andExpect(status().isConflict());
        assertEquals(OrderStatus.CREATED, orderService.getOrder(order1.getId()).getStatus());

        // 2. COMPLETED -> CANCEL must fail with HTTP 409
        WorkOrder order2 = createViaHttp("idem-illegal-2", "Cancel Completed Attempt", "bob");
        orderService.transition(order2.getId(), OrderAction.APPROVE);
        orderService.transition(order2.getId(), OrderAction.START);
        orderService.transition(order2.getId(), OrderAction.COMPLETE);

        mockMvc.perform(post("/api/orders/" + order2.getId() + "/transition")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new TransitionRequest(OrderAction.CANCEL))))
                .andExpect(status().isConflict());
        assertEquals(OrderStatus.COMPLETED, orderService.getOrder(order2.getId()).getStatus());
    }

    @Test
    void checkedAuditExceptionMustRollbackWorkOrdersRow() throws Exception {
        CreateOrderRequest failReq = new CreateOrderRequest("Release FAIL_AUDIT", "charlie");
        mockMvc.perform(post("/api/orders")
                        .header("Idempotency-Key", "idem-fail-audit")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(failReq)))
                .andExpect(status().isInternalServerError());

        Integer persistedOrders = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM work_orders", Integer.class);
        assertEquals(Integer.valueOf(0), persistedOrders,
                "Checked OrderAuditException must roll back work_orders insert (0 rows expected)");
    }

    @Test
    void twentyConcurrentRequestsWithSameIdempotencyKeyMustPersistSingleOrder() throws Exception {
        final int threads = 20;
        final String idemKey = "idem-concurrent-20";
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        final CountDownLatch ready = new CountDownLatch(threads);
        final CountDownLatch start = new CountDownLatch(1);
        List<Future<WorkOrder>> futures = new ArrayList<Future<WorkOrder>>();

        try {
            for (int i = 0; i < threads; i++) {
                futures.add(pool.submit(new Callable<WorkOrder>() {
                    @Override
                    public WorkOrder call() throws Exception {
                        ready.countDown();
                        start.await();
                        return orderService.createOrder(idemKey, "Concurrent Release", "dave");
                    }
                }));
            }

            assertTrue(ready.await(3, TimeUnit.SECONDS));
            start.countDown();

            Set<String> returnedIds = new HashSet<String>();
            for (Future<WorkOrder> future : futures) {
                WorkOrder result = future.get(5, TimeUnit.SECONDS);
                returnedIds.add(result.getId());
            }

            assertEquals(1, returnedIds.size(),
                    "All 20 concurrent calls with same Idempotency-Key must return the exact same orderId, got: " + returnedIds);

            Integer rowCount = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM work_orders WHERE idempotency_key = ?",
                    Integer.class,
                    idemKey
            );
            assertEquals(Integer.valueOf(1), rowCount,
                    "Exactly 1 row must be persisted in work_orders for the idempotency key");
        } finally {
            pool.shutdownNow();
        }
    }

    private WorkOrder createViaHttp(String idemKey, String title, String applicant) throws Exception {
        CreateOrderRequest req = new CreateOrderRequest(title, applicant);
        MvcResult result = mockMvc.perform(post("/api/orders")
                        .header("Idempotency-Key", idemKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readValue(result.getResponse().getContentAsString(), WorkOrder.class);
    }
}
