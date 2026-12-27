package com.ydata.aicoding.lab03.client;

import org.springframework.stereotype.Component;

/**
 * Simulates an external HTTP RPC taking ~250ms per call.
 */
@Component
public class ExternalEnrichmentClient {

    private static final long SIMULATED_RPC_LATENCY_MS = 250L;

    public String enrich(String payload) {
        try {
            Thread.sleep(SIMULATED_RPC_LATENCY_MS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("External enrichment RPC interrupted", e);
        }
        return "enriched:" + payload;
    }
}
