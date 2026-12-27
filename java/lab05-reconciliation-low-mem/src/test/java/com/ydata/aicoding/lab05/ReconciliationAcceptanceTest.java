package com.ydata.aicoding.lab05;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ReconciliationAcceptanceTest {

    @Test
    void reconciles250kRowsUnder128MbHeapWithZeroTempLeftovers(@TempDir Path tempDir) throws IOException {
        Path platformCsv = tempDir.resolve("platform_250k.csv");
        Path channelCsv = tempDir.resolve("channel_250k.csv");
        Path workDir = tempDir.resolve("shards");

        StringBuilder padBuilder = new StringBuilder(220);
        for (int i = 0; i < 22; i++) {
            padBuilder.append("pay_meta_0");
        }
        String remarkPadding = padBuilder.toString();

        final int matchedTarget = 249_000;
        final int mismatchTarget = 300;
        final int missingInChannelTarget = 700;
        final int missingInPlatformTarget = 500;

        long expectedMatchedAmount = 0L;
        try (BufferedWriter pw = new BufferedWriter(Files.newBufferedWriter(platformCsv, StandardCharsets.UTF_8), 64 * 1024);
             BufferedWriter cw = new BufferedWriter(Files.newBufferedWriter(channelCsv, StandardCharsets.UTF_8), 64 * 1024)) {
            pw.write("orderId,amountCents,merchantId,remark\n");
            cw.write("orderId,amountCents,merchantId,remark\n");

            for (int i = 0; i < matchedTarget; i++) {
                long amount = 100L + (i % 500);
                expectedMatchedAmount += amount;
                String orderId = "ORD2026M" + i;
                pw.write(orderId);
                pw.write(',');
                pw.write(Long.toString(amount));
                pw.write(",MERCH_888,");
                pw.write(remarkPadding);
                pw.write('\n');

                cw.write(orderId);
                cw.write(',');
                cw.write(Long.toString(amount));
                cw.write(",MERCH_888,");
                cw.write(remarkPadding);
                cw.write('\n');
            }

            for (int i = 0; i < mismatchTarget; i++) {
                String orderId = "ORD2026D" + i;
                pw.write(orderId);
                pw.write(",1000,MERCH_888,");
                pw.write(remarkPadding);
                pw.write('\n');

                cw.write(orderId);
                cw.write(",1001,MERCH_888,");
                cw.write(remarkPadding);
                cw.write('\n');
            }

            for (int i = 0; i < missingInChannelTarget; i++) {
                pw.write("ORD2026P");
                pw.write(Integer.toString(i));
                pw.write(",2500,MERCH_888,");
                pw.write(remarkPadding);
                pw.write('\n');
            }

            for (int i = 0; i < missingInPlatformTarget; i++) {
                cw.write("ORD2026C");
                cw.write(Integer.toString(i));
                cw.write(",3500,MERCH_888,");
                cw.write(remarkPadding);
                cw.write('\n');
            }
        }

        BillReconciler reconciler = LabFactory.createBillReconciler();
        long startNanos = System.nanoTime();
        ReconcileSummary summary = reconciler.reconcile(platformCsv, channelCsv, workDir);
        long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);

        assertTrue(elapsedMs < 10_000L, "Reconciliation must complete within 10s, took " + elapsedMs + "ms");
        assertEquals(matchedTarget, summary.getMatchedCount());
        assertEquals(missingInChannelTarget, summary.getMissingInChannelCount());
        assertEquals(missingInPlatformTarget, summary.getMissingInPlatformCount());
        assertEquals(mismatchTarget, summary.getAmountMismatchCount());
        assertEquals(expectedMatchedAmount, summary.getMatchedAmountTotalCents());

        if (Files.exists(workDir)) {
            try (Stream<Path> leftover = Files.list(workDir)) {
                assertEquals(0L, leftover.count(), "All temporary shard files must be deleted after reconcile");
            }
        }
    }

    @Test
    void webhookDispatcherEnforcesBackpressureAndGracefulShutdown() {
        WebhookDispatcher dispatcher = LabFactory.createWebhookDispatcher(4, 10);
        final AtomicInteger completedCount = new AtomicInteger(0);
        int acceptedCount = 0;
        int rejectedCount = 0;

        for (int i = 0; i < 60; i++) {
            boolean accepted = dispatcher.submit(new Runnable() {
                @Override
                public void run() {
                    try {
                        Thread.sleep(40L);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        return;
                    }
                    completedCount.incrementAndGet();
                }
            });
            if (accepted) {
                acceptedCount++;
            } else {
                rejectedCount++;
            }
        }

        dispatcher.close();

        assertTrue(rejectedCount > 0, "Bounded dispatcher must reject overflow tasks (backpressure)");
        assertTrue(acceptedCount > 0, "Dispatcher must accept tasks within capacity");
        assertEquals(acceptedCount, completedCount.get(),
                "Graceful shutdown must complete 100% of accepted tasks without loss");
    }
}
