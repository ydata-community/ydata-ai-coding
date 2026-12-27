package com.ydata.aicoding.lab05;

import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Reference solution for Lab 05 WebhookDispatcher:
 * - Bounded ThreadPoolExecutor with ArrayBlockingQueue providing non-blocking backpressure.
 * - Graceful close() calling shutdown() + awaitTermination() so 100% of accepted tasks complete.
 */
public class SolutionWebhookDispatcher implements WebhookDispatcher {

    private final ThreadPoolExecutor executor;
    private final AtomicBoolean closed = new AtomicBoolean(false);

    public SolutionWebhookDispatcher(int workerCount, int queueCapacity) {
        if (workerCount <= 0) {
            throw new IllegalArgumentException("workerCount must be positive: " + workerCount);
        }
        if (queueCapacity <= 0) {
            throw new IllegalArgumentException("queueCapacity must be positive: " + queueCapacity);
        }
        final AtomicInteger seq = new AtomicInteger(1);
        ThreadFactory factory = new ThreadFactory() {
            @Override
            public Thread newThread(Runnable r) {
                Thread t = new Thread(r, "webhook-worker-" + seq.getAndIncrement());
                t.setDaemon(false);
                return t;
            }
        };
        this.executor = new ThreadPoolExecutor(
                workerCount,
                workerCount,
                0L,
                TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<Runnable>(queueCapacity),
                factory,
                new ThreadPoolExecutor.AbortPolicy()
        );
    }

    @Override
    public boolean submit(Runnable task) {
        if (task == null || closed.get()) {
            return false;
        }
        try {
            executor.execute(task);
            return true;
        } catch (RejectedExecutionException e) {
            return false;
        }
    }

    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) {
            return;
        }
        executor.shutdown();
        try {
            if (!executor.awaitTermination(15L, TimeUnit.SECONDS)) {
                executor.shutdownNow();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            executor.shutdownNow();
        }
    }
}
