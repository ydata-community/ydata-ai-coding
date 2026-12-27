package com.ydata.aicoding.lab05;

public interface WebhookDispatcher extends AutoCloseable {
    boolean submit(Runnable task);

    @Override
    void close();
}
