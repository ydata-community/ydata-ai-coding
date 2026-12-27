package com.ydata.aicoding.lab03;

import com.ydata.aicoding.lab03.context.TenantContext;
import com.ydata.aicoding.lab03.domain.DispatchResult;
import com.ydata.aicoding.lab03.service.AsyncDispatchService;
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
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest
class AsyncDispatchAcceptanceTest {

    @Autowired
    private AsyncDispatchService asyncDispatchService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @BeforeEach
    void setUp() {
        TenantContext.clear();
        jdbcTemplate.execute("DELETE FROM dispatch_tasks");
    }

    @Test
    void bug1FourConcurrentRequestsMustCompleteWithinThreeSecondsWithoutDeadlock() throws Exception {
        final int concurrency = 4;
        ExecutorService callers = Executors.newFixedThreadPool(concurrency);
        final CountDownLatch ready = new CountDownLatch(concurrency);
        final CountDownLatch start = new CountDownLatch(1);
        List<Future<DispatchResult>> futures = new ArrayList<Future<DispatchResult>>();

        try {
            long beginNs = System.nanoTime();
            for (int i = 0; i < concurrency; i++) {
                final int idx = i;
                futures.add(callers.submit(new Callable<DispatchResult>() {
                    @Override
                    public DispatchResult call() throws Exception {
                        ready.countDown();
                        start.await();
                        return asyncDispatchService.processBatch("tenant-d-" + idx, "task-deadlock-" + idx, "p-" + idx);
                    }
                }));
            }

            assertTrue(ready.await(3, TimeUnit.SECONDS));
            start.countDown();

            List<Throwable> errors = new ArrayList<Throwable>();
            for (int i = 0; i < concurrency; i++) {
                try {
                    DispatchResult result = futures.get(i).get(3, TimeUnit.SECONDS);
                    assertEquals("enriched:p-" + i, result.getEnrichedResult());
                } catch (Throwable t) {
                    errors.add(t);
                }
            }

            assertTrue(errors.isEmpty(),
                    "4 concurrent requests must complete without thread-pool starvation deadlock, errors: " + errors);

            long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - beginNs);
            assertTrue(elapsedMs < 3000L,
                    "4 concurrent requests must finish within 3000ms without pool starvation, took " + elapsedMs + "ms");
        } finally {
            callers.shutdown();
            callers.awaitTermination(3, TimeUnit.SECONDS);
            callers.shutdownNow();
        }
    }

    @Test
    void bug2SixteenConcurrentRequestsMustNotExhaustHikariConnectionPool() throws Exception {
        final int concurrency = 16;
        ExecutorService callers = Executors.newFixedThreadPool(concurrency);
        final CountDownLatch ready = new CountDownLatch(concurrency);
        final CountDownLatch start = new CountDownLatch(1);
        List<Future<DispatchResult>> futures = new ArrayList<Future<DispatchResult>>();

        try {
            for (int i = 0; i < concurrency; i++) {
                final int idx = i;
                futures.add(callers.submit(new Callable<DispatchResult>() {
                    @Override
                    public DispatchResult call() throws Exception {
                        ready.countDown();
                        start.await();
                        return asyncDispatchService.processBatch("tenant-pool-" + idx, "task-pool-" + idx, "msg-" + idx);
                    }
                }));
            }

            assertTrue(ready.await(3, TimeUnit.SECONDS));
            start.countDown();

            List<Throwable> errors = new ArrayList<Throwable>();
            for (Future<DispatchResult> future : futures) {
                try {
                    DispatchResult res = future.get(5, TimeUnit.SECONDS);
                    assertTrue(res.getEnrichedResult().startsWith("enriched:msg-"));
                } catch (Throwable t) {
                    errors.add(t);
                }
            }

            assertTrue(errors.isEmpty(),
                    "Expected 0 HikariCP / pool timeout errors across 16 concurrent requests, but got "
                            + errors.size() + " errors; first: " + (errors.isEmpty() ? "none" : errors.get(0)));

            Integer persisted = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM dispatch_tasks", Integer.class);
            assertEquals(Integer.valueOf(concurrency), persisted);
        } finally {
            callers.shutdownNow();
        }
    }

    @Test
    void bug3AlternatingTenantsAcrossTwentyFourInvocationsMustNotLeakThreadLocal() throws Exception {
        final String[] tenants = new String[]{"tenant-A", "tenant-B", null};

        // Phase 1: 3 sequential calls isolate ThreadLocal pollution cleanly even without high concurrency
        for (int i = 0; i < 3; i++) {
            String expectedTenant = tenants[i];
            DispatchResult result = asyncDispatchService.processBatch(expectedTenant, "task-tl-seq-" + i, "seq-" + i);
            assertEquals(expectedTenant, result.getObservedTenantId(),
                    "Cross-tenant ThreadLocal leak detected on invocation " + i
                            + ": expected=" + expectedTenant + ", observed=" + result.getObservedTenantId());
            assertNull(TenantContext.get(),
                    "Caller ThreadLocal TenantContext must be cleared (null) after processBatch returns");
        }

        // Phase 2: remaining 21 invocations across pooled threads (total 24 invocations)
        final int remaining = 21;
        ExecutorService callers = Executors.newFixedThreadPool(7);
        List<Future<String>> futures = new ArrayList<Future<String>>();
        try {
            for (int i = 0; i < remaining; i++) {
                final int idx = i + 3;
                final String expectedTenant = tenants[idx % tenants.length];
                futures.add(callers.submit(new Callable<String>() {
                    @Override
                    public String call() {
                        DispatchResult res = asyncDispatchService.processBatch(
                                expectedTenant, "task-tl-par-" + idx, "par-" + idx);
                        if (expectedTenant == null ? res.getObservedTenantId() != null
                                : !expectedTenant.equals(res.getObservedTenantId())) {
                            return "Leak on task " + idx + ": expected=" + expectedTenant
                                    + ", observed=" + res.getObservedTenantId();
                        }
                        if (TenantContext.get() != null) {
                            return "Caller ThreadLocal not cleared on task " + idx + ": left=" + TenantContext.get();
                        }
                        return null;
                    }
                }));
            }

            List<String> leaks = new ArrayList<String>();
            for (Future<String> future : futures) {
                String error = future.get(5, TimeUnit.SECONDS);
                if (error != null) {
                    leaks.add(error);
                }
            }
            assertTrue(leaks.isEmpty(), "Detected ThreadLocal tenant leaks: " + leaks);
        } finally {
            callers.shutdownNow();
        }
    }
}
