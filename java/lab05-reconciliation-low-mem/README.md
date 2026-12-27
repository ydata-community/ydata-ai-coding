# Lab 05: Low-Memory Bill Reconciliation & Bounded Webhook Dispatcher

## Problem Description

Implement two production-grade backend components under strict JVM heap constraints (`-Xmx128m`):

1. **`BillReconciler`** (`reconcile(Path platformCsv, Path channelCsv, Path workDir)`):
   - Reconciles two large payment CSV files with schema: `orderId,amountCents,merchantId,remark` (where `remark` contains ~220 bytes of metadata).
   - Must compute exact counts: `matchedCount`, `missingInChannelCount`, `missingInPlatformCount`, `amountMismatchCount`, and `matchedAmountTotalCents`.
   - Must handle 250,000+ rows per file comfortably within `-Xmx128m` heap and clean up all temporary shard files in `workDir`.
2. **`WebhookDispatcher`** (`AutoCloseable`):
   - `boolean submit(Runnable task)`: must apply bounded-queue **backpressure** and return `false` immediately when the queue is full (never unbounded queueing).
   - `void close()`: must perform a **graceful shutdown** (`shutdown()` + `awaitTermination(...)`) so 100% of accepted tasks finish without being dropped.

## Common AI Mistakes Demonstrated in `starter` Mode

- Calling `Files.readAllLines(...)` on both CSVs and retaining full raw lines inside `HashMap<String, String>` -> works on tiny unit tests (200 rows) but crashes with `OutOfMemoryError` on 250,000 rows under `-Xmx128m`.
- Using `Executors.newFixedThreadPool(...)` which backs the executor with an unbounded `LinkedBlockingQueue` (zero backpressure, risk of OOM under slow downstream webhooks).
- Calling `executor.shutdownNow()` inside `close()` which immediately discards all queued accepted tasks.

## Run Commands

Maven Surefire is configured with `<lab.jvm.args>-Xmx128m</lab.jvm.args>` in this module's `pom.xml`.

```bash
# Starter mode: PublicTest passes, AcceptanceTest fails (OOM + no backpressure + dropped tasks)
mvn test -Dlab.mode=starter

# Solution mode (default): Both PublicTest and AcceptanceTest pass under -Xmx128m
mvn test -Dlab.mode=solution
```

## Hints

- Use **External Hash Partitioning** (`SHARD_COUNT = 32`): stream each input CSV with `BufferedReader`, extract only `orderId,amountCents` (discarding bulky `merchantId` and `remark` fields), and hash-partition into `p_shard_{i}.csv` / `c_shard_{i}.csv`.
- Reconcile one shard at a time (`~8,000` rows per shard = `< 2MB` heap), clear the map, and delete shard temp files in a `finally` block.
- For `WebhookDispatcher`, construct `ThreadPoolExecutor` explicitly with a bounded `ArrayBlockingQueue<Runnable>(queueCapacity)` and `AbortPolicy`, catching `RejectedExecutionException` to return `false`.
