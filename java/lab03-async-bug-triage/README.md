# Lab 03: 异步任务排障实战（线程池饥饿死锁、大事务打满连接池、ThreadLocal 串租户）

## 背景与问题说明

本实验模拟异步任务分发与数据富化服务（`AsyncDispatchService.processBatch`），在 `HikariCP` 连接池上限 `4`、超时 `1500ms` 以及下游外部 RPC 耗时 `250ms` 的约束下，排查并修复 `StarterAsyncDispatchService` 中埋藏的 3 个高频线上故障：

1. **线程池饥饿死锁（Thread Starvation Deadlock）**：父任务与 2 个子任务共用同一个 `Executors.newFixedThreadPool(2)`。当 2 个及以上请求并发进入时，2 个线程全部被父任务占满并阻塞等待队列中的子任务，发生经典同池死锁。
2. **大事务包裹慢 RPC 耗尽数据库连接池**：`@Transactional` 直接包裹了耗时的 `ExternalEnrichmentClient` 外部调用与落库操作。在 HikariCP 仅 4 个连接时，16 个并发请求持续占用数据库连接等待外部 IO，触发 `SQLTransientConnectionException` 连接超时。
3. **`ThreadLocal` 未清理导致跨租户污染**：仅在 `tenantId != null` 时调用 `TenantContext.set(tenantId)`，且未在 `finally` 中调用 `TenantContext.clear()`。线程池复用后，后续 `tenantId == null` 的请求会错误读取到上一位租户的上下文（串租户安全事故）。

## 运行命令

在 `java/` 目录下执行：

```bash
# 1. Starter 模式（PublicTest 单线程通过，AcceptanceTest 精准暴露 3 个线上故障）
mvn test -pl lab03-async-bug-triage -Dlab.mode=starter

# 2. Solution 模式（全部测试 100% 通过）
mvn test -pl lab03-async-bug-triage -Dlab.mode=solution
```

## 修复提示

- **隔离父子线程池**：父任务与子任务使用独立的有界 `ThreadPoolExecutor`，杜绝同池相互等待，并在 Spring 容器销毁时（`DisposableBean`）优雅关闭线程池。
- **缩小事务边界**：将外部 RPC 调用移出数据库事务，仅用 `TransactionTemplate` 包裹极短的 `INSERT` 落库操作，做到“连接池绝不等待远程 IO”。
- **严格清理 `ThreadLocal`**：在每个线程边界显式透传 `tenantId`，并在 `try { TenantContext.set(tenantId); ... } finally { TenantContext.clear(); }` 中强制清理。
