package com.ydata.aicoding.lab03.starter;

import com.ydata.aicoding.lab03.client.ExternalEnrichmentClient;
import com.ydata.aicoding.lab03.context.TenantContext;
import com.ydata.aicoding.lab03.domain.DispatchResult;
import com.ydata.aicoding.lab03.service.AsyncDispatchService;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/**
 * Starter implementation intentionally reproducing 3 real-world async/Spring production incidents:
 * 1. Thread starvation deadlock: parent task and its 2 child tasks share the same 2-thread pool.
 * 2. Long transaction exhausting HikariCP (max 4 connections): @Transactional wraps slow 250ms external RPCs.
 * 3. ThreadLocal leak: TenantContext.set(...) is called only when tenantId != null and never cleared in finally.
 */
@Service
@ConditionalOnProperty(name = "lab.mode", havingValue = "starter")
public class StarterAsyncDispatchService implements AsyncDispatchService, DisposableBean {

    // BUG 1: Single 2-thread pool shared by BOTH parent tasks and child subtasks -> deadlock at concurrency >= 2!
    private final ExecutorService sharedPool = Executors.newFixedThreadPool(2);

    private final ExternalEnrichmentClient enrichmentClient;
    private final JdbcTemplate jdbcTemplate;

    public StarterAsyncDispatchService(ExternalEnrichmentClient enrichmentClient, JdbcTemplate jdbcTemplate) {
        this.enrichmentClient = enrichmentClient;
        this.jdbcTemplate = jdbcTemplate;
    }

    // BUG 2: @Transactional holds a HikariCP connection across slow external RPC calls!
    @Override
    @Transactional
    public DispatchResult processBatch(final String tenantId, final String taskId, final String payload) {
        // BUG 3a: Sets ThreadLocal only when non-null and NEVER clears it on the caller thread
        if (tenantId != null) {
            TenantContext.set(tenantId);
        }

        CompletableFuture<DispatchResult> parentFuture = CompletableFuture.supplyAsync(new Supplier<DispatchResult>() {
            @Override
            public DispatchResult get() {
                // BUG 3b: Pooled worker thread never clears TenantContext -> cross-tenant leak on reuse!
                if (tenantId != null) {
                    TenantContext.set(tenantId);
                }
                String observedTenant = TenantContext.get();

                CompletableFuture<String> primarySubtask = CompletableFuture.supplyAsync(new Supplier<String>() {
                    @Override
                    public String get() {
                        return enrichmentClient.enrich(payload);
                    }
                }, sharedPool);

                CompletableFuture<String> verifySubtask = CompletableFuture.supplyAsync(new Supplier<String>() {
                    @Override
                    public String get() {
                        return enrichmentClient.enrich(payload + ":verify");
                    }
                }, sharedPool);

                try {
                    // Blocking parent thread inside sharedPool while subtasks are queued on the same pool!
                    String enriched = primarySubtask.get(1700L, TimeUnit.MILLISECONDS);
                    verifySubtask.get(1700L, TimeUnit.MILLISECONDS);
                    return new DispatchResult(taskId, observedTenant, enriched);
                } catch (Exception e) {
                    throw new IllegalStateException("Parent task timed out waiting for subtasks on sharedPool", e);
                } finally {
                    primarySubtask.cancel(true);
                    verifySubtask.cancel(true);
                }
            }
        }, sharedPool);

        DispatchResult result;
        try {
            result = parentFuture.get(1600L, TimeUnit.MILLISECONDS);
        } catch (Exception e) {
            parentFuture.cancel(true);
            throw new IllegalStateException("Dispatch failed for task " + taskId, e);
        }

        // Additional post-RPC pause inside @Transactional simulating response assembly before DB write
        try {
            Thread.sleep(60L);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }

        jdbcTemplate.update(
                "INSERT INTO dispatch_tasks (task_id, tenant_id, payload, enriched_result, status) "
                        + "VALUES (?, ?, ?, ?, ?)",
                taskId, result.getObservedTenantId(), payload, result.getEnrichedResult(), "COMPLETED"
        );

        return result;
    }

    @Override
    public void destroy() {
        sharedPool.shutdownNow();
    }
}
