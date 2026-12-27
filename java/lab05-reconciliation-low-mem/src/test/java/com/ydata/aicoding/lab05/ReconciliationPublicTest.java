package com.ydata.aicoding.lab05;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ReconciliationPublicTest {

    @Test
    void smallDatasetReconcilesAccurately(@TempDir Path tempDir) throws IOException {
        Path platformCsv = tempDir.resolve("platform.csv");
        Path channelCsv = tempDir.resolve("channel.csv");
        Path workDir = tempDir.resolve("work");

        long expectedMatchedAmount = 0L;
        try (BufferedWriter pw = Files.newBufferedWriter(platformCsv, StandardCharsets.UTF_8);
             BufferedWriter cw = Files.newBufferedWriter(channelCsv, StandardCharsets.UTF_8)) {
            pw.write("orderId,amountCents,merchantId,remark\n");
            cw.write("orderId,amountCents,merchantId,remark\n");

            // 180 matched
            for (int i = 0; i < 180; i++) {
                long amount = 1000L + i;
                expectedMatchedAmount += amount;
                String row = "ORD-M-" + i + "," + amount + ",M001,normal-order-meta\n";
                pw.write(row);
                cw.write(row);
            }
            // 5 amount mismatch
            for (int i = 0; i < 5; i++) {
                pw.write("ORD-DIFF-" + i + ",2000,M001,platform-meta\n");
                cw.write("ORD-DIFF-" + i + ",2001,M001,channel-meta\n");
            }
            // 8 missing in channel
            for (int i = 0; i < 8; i++) {
                pw.write("ORD-PONLY-" + i + ",500,M001,platform-only\n");
            }
            // 7 missing in platform
            for (int i = 0; i < 7; i++) {
                cw.write("ORD-CONLY-" + i + ",700,M001,channel-only\n");
            }
        }

        BillReconciler reconciler = LabFactory.createBillReconciler();
        ReconcileSummary summary = reconciler.reconcile(platformCsv, channelCsv, workDir);

        assertEquals(180L, summary.getMatchedCount());
        assertEquals(8L, summary.getMissingInChannelCount());
        assertEquals(7L, summary.getMissingInPlatformCount());
        assertEquals(5L, summary.getAmountMismatchCount());
        assertEquals(expectedMatchedAmount, summary.getMatchedAmountTotalCents());
    }

    @Test
    void basicWebhookDispatcherExecutesSubmittedTasks() throws InterruptedException {
        WebhookDispatcher dispatcher = LabFactory.createWebhookDispatcher(4, 16);
        final CountDownLatch latch = new CountDownLatch(4);
        final AtomicInteger done = new AtomicInteger(0);

        for (int i = 0; i < 4; i++) {
            boolean accepted = dispatcher.submit(new Runnable() {
                @Override
                public void run() {
                    done.incrementAndGet();
                    latch.countDown();
                }
            });
            assertTrue(accepted);
        }

        assertTrue(latch.await(3L, TimeUnit.SECONDS));
        dispatcher.close();
        assertEquals(4, done.get());
    }
}
