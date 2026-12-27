package com.ydata.aicoding.lab05;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Naive AI-generated starter webhook dispatcher:
 * BUG 1: Uses Executors.newFixedThreadPool which has an unbounded LinkedBlockingQueue (no backpressure!).
 * BUG 2: Calls shutdownNow() in close(), dropping queued accepted tasks!
 */
public class StarterWebhookDispatcher implements WebhookDispatcher {

    private final ExecutorService executor;

    public StarterWebhookDispatcher(int workerCount, int queueCapacity) {
        // BUG 1: Ignores queueCapacity; unbounded LinkedBlockingQueue never applies backpressure
        this.executor = Executors.newFixedThreadPool(workerCount);
    }

    @Override
    public boolean submit(Runnable task) {
        if (task == null) {
            return false;
        }
        executor.execute(task);
        return true;
    }

    @Override
    public void close() {
        // BUG 2: Abruptly cancels and discards all queued tasks!
        executor.shutdownNow();
    }
}
