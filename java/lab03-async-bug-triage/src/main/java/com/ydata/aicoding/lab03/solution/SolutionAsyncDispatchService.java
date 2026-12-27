package com.ydata.aicoding.lab03.solution;

import com.ydata.aicoding.lab03.client.ExternalEnrichmentClient;
import com.ydata.aicoding.lab03.context.TenantContext;
import com.ydata.aicoding.lab03.domain.DispatchResult;
import com.ydata.aicoding.lab03.service.AsyncDispatchService;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionCallbackWithoutResult;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

/**
 * Fixed implementation resolving all 3 production incidents:
 * 1. Dedicated bounded parentPool and separate bounded subtaskPool (no shared-pool starvation).
 * 2. External enrichment RPC runs OUTSIDE DB transaction; TransactionTemplate wraps only the fast DB write.
 * 3. Explicit tenant propagation + try/finally TenantContext.clear() at every thread boundary.
 */
@Service
@ConditionalOnProperty(name = "lab.mode", havingValue = "solution", matchIfMissing = true)
public class SolutionAsyncDispatchService implements AsyncDispatchService, DisposableBean {

    private final ExecutorService parentPool;
    private final ExecutorService subtaskPool;
    private final ExternalEnrichmentClient enrichmentClient;
    private final JdbcTemplate jdbcTemplate;
    private final TransactionTemplate transactionTemplate;

    public SolutionAsyncDispatchService(ExternalEnrichmentClient enrichmentClient,
                                        JdbcTemplate jdbcTemplate,
                                        PlatformTransactionManager transactionManager) {
        this.enrichmentClient = enrichmentClient;
        this.jdbcTemplate = jdbcTemplate;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
        this.parentPool = new ThreadPoolExecutor(
                16,
                16,
                60L,
                TimeUnit.SECONDS,
                new LinkedBlockingQueue<Runnable>(128),
                namedThreadFactory("dispatch-parent-")
        );
        this.subtaskPool = new ThreadPoolExecutor(
                32,
                32,
                60L,
                TimeUnit.SECONDS,
                new LinkedBlockingQueue<Runnable>(256),
                namedThreadFactory("dispatch-subtask-")
        );
    }

    @Override
    public DispatchResult processBatch(final String tenantId, final String taskId, final String payload) {
        // Ensure clean caller thread boundary if TenantContext is touched
        TenantContext.set(tenantId);
        try {
            final String capturedTenant = TenantContext.get();

            CompletableFuture<DispatchResult> parentFuture = CompletableFuture.supplyAsync(
                    new Supplier<DispatchResult>() {
                        @Override
                        public DispatchResult get() {
                            TenantContext.set(capturedTenant);
                            try {
                                String observedTenant = TenantContext.get();

                                CompletableFuture<String> primarySubtask = CompletableFuture.supplyAsync(
                                        new Supplier<String>() {
                                            @Override
                                            public String get() {
                                                TenantContext.set(capturedTenant);
                                                try {
                                                    return enrichmentClient.enrich(payload);
                                                } finally {
                                                    TenantContext.clear();
                                                }
                                            }
                                        }, subtaskPool);

                                CompletableFuture<String> verifySubtask = CompletableFuture.supplyAsync(
                                        new Supplier<String>() {
                                            @Override
                                            public String get() {
                                                TenantContext.set(capturedTenant);
                                                try {
                                                    return enrichmentClient.enrich(payload + ":verify");
                                                } finally {
                                                    TenantContext.clear();
                                                }
                                            }
                                        }, subtaskPool);

                                String enriched = primarySubtask.join();
                                verifySubtask.join();
                                return new DispatchResult(taskId, observedTenant, enriched);
                            } finally {
                                TenantContext.clear();
                            }
                        }
                    }, parentPool);

            final DispatchResult result;
            try {
                result = parentFuture.get(5L, TimeUnit.SECONDS);
            } catch (Exception e) {
                throw new IllegalStateException("Dispatch failed for task " + taskId, e);
            }

            // Narrow DB transaction: ONLY wraps fast local DB write, never external RPC!
            transactionTemplate.execute(new TransactionCallbackWithoutResult() {
                @Override
                protected void doInTransactionWithoutResult(TransactionStatus status) {
                    jdbcTemplate.update(
                            "INSERT INTO dispatch_tasks (task_id, tenant_id, payload, enriched_result, status) "
                                    + "VALUES (?, ?, ?, ?, ?)",
                            taskId, result.getObservedTenantId(), payload, result.getEnrichedResult(), "COMPLETED"
                    );
                }
            });

            return result;
        } finally {
            TenantContext.clear();
        }
    }

    @Override
    public void destroy() {
        parentPool.shutdownNow();
        subtaskPool.shutdownNow();
    }

    private static ThreadFactory namedThreadFactory(final String prefix) {
        final AtomicInteger counter = new AtomicInteger(1);
        return new ThreadFactory() {
            @Override
            public Thread newThread(Runnable r) {
                Thread t = new Thread(r, prefix + counter.getAndIncrement());
                t.setDaemon(true);
                return t;
            }
        };
    }
}
