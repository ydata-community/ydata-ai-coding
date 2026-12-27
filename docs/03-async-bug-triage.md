# 第 3 讲 · 存量异步服务排障（死锁、连接池耗尽与串号）

---

## 1. 本讲目标 & 面试定位

| 项目 | 说明 |
|---|---|
| **题型分类** | 存量代码 Bug Triage 与线上故障修复（大厂社招极高频题型，专杀“只会用 AI 生成新项目”的候选人） |
| **建议限时** | 45–60 分钟 |
| **考察核心** | 假设驱动排障能力、线程池饥饿死锁、事务与数据库连接池耗尽、`ThreadLocal` 跨线程/复用污染、最小化 Diff 修复 |
| **代码模块** | `java/lab03-async-bug-triage` |
| **核心类** | `AsyncDispatchService`、`DispatchResult`、`TenantContext`、`ExternalEnrichmentClient`、`StarterAsyncDispatchService`、`SolutionAsyncDispatchService` |
| **测试套件** | `AsyncDispatchPublicTest`（单请求低并发冒烟测试）、`AsyncDispatchAcceptanceTest`（并发死锁/连接池/串号复现验收测试） |

!!! important "排障题和 0→1 题最大的区别"
    存量排障题**绝对禁止让 AI 推倒重写**！面试官重点看你是否具备线上 P0 应急的工程素养：**先复现 → 找证据定位根因 → 做最小化精准 Diff → 补回归测试防复发**。

---

## 2. 题目说明（投屏给学生看）

### 业务背景

你刚接手一个存量的多租户异步派单增强服务 `AsyncDispatchService.processBatch(String tenantId, String taskId, String payload)`：每次请求进来后，会绑定当前租户上下文 `TenantContext`，调用外部慢接口 `ExternalEnrichmentClient.enrich(payload)`（模拟外部 HTTP RPC，单次耗时约 **250ms**），结合异步子任务完成处理，并将结果写入 `dispatch_tasks` 表、返回 `DispatchResult`。

上线放量后，在生产同款连接池配置（`spring.datasource.hikari.maximum-pool-size=4`、`connection-timeout=1500ms`）下，监控瞬间炸出 **三大线上故障**：

1. **故障一（接口卡死）**：并发刚到 2 个请求以上，服务既不报错也不返回，CPU 几乎为 0，线程全部挂死直到超时。
2. **故障二（数据库连接池打满）**：连接池配置 `HikariCP maximum-pool-size=4`，并发请求一上来就频发 `Connection is not available, request timed out`。
3. **故障三（P0 安全事故：跨租户串号）**：低峰期单请求正常，并发压测后租户 A 的派单记录里偶尔出现了租户 B 的 `tenantId`！

### 排查与修复要求

- 保持 `AsyncDispatchService` 对外接口签名与核心业务语义不变。
- 用尽可能小、清晰、可解释的改动同时根治上述三个故障。
- 保证并发吞吐正常、数据库连接占用时间极短、绝对不发生跨租户上下文串号。

---

## 3. 现场翻车演示（Starter 复现）

先运行单请求基础冒烟测试：

```bash
cd java
mvn test -pl lab03-async-bug-triage -Dtest=AsyncDispatchPublicTest -Dlab.mode=starter
```

> **现象**：`AsyncDispatchPublicTest` **全绿**！这就是为什么存量 Bug 能一路逃过开发自测和 QA 冒烟，直到上线高并发才引爆。

接着运行包含三大故障复现用例的验收测试：

```bash
mvn test -pl lab03-async-bug-triage -Dlab.mode=starter
```

> **现象**：`AsyncDispatchAcceptanceTest` 精准复现全部三类线上事故：
>
> 1. 并发派单测试触发**超时失败**（线程饥饿死锁，父子任务互相卡死在固定 2 线程共享池里）。
> 2. 并发 DB 压力测试爆出 **HikariCP 连接池耗尽 / 等待超时**。
> 3. 多租户并发交错测试检出 **`tenantId` 串号或丢失（`null` / 错租户）**。

---

## 4. 三大 Java 专属暗坑拆解

> 课堂投屏先带学员看 `StarterAsyncDispatchService` 和失败日志，让学员用“假设-验证”法先猜出 3 个根因，再依次展开揭晓。

??? danger "暗坑 1：固定 2 线程共享池中父任务 join() 等待子任务，导致线程饥饿死锁"
    **故障代码模式：**

    `StarterAsyncDispatchService` 使用了一个只有 **2 个线程** 的共享 `ExecutorService`。父任务提交到这个池里执行后，内部又往**同一个线程池**提交了子任务，并同步调用 `childFuture.join()` 阻塞等待结果！

    **死锁形成过程：**

    ```mermaid
    flowchart TD
        R1["并发请求 1"] --> T1["Pool-Thread-1 执行父任务 1"]
        R2["并发请求 2"] --> T2["Pool-Thread-2 执行父任务 2"]
        T1 -->|"提交子任务 1 并 join() 阻塞"| Q["共享任务队列: 子任务 1, 子任务 2"]
        T2 -->|"提交子任务 2 并 join() 阻塞"| Q
        Q -.->|"等待空闲线程执行"| T1
        Q -.->|"等待空闲线程执行"| T2
        Note["池容量=2 已全部占满且阻塞, 队列子任务永无执行机会 -> 永久死锁!"]
    ```

    **真实生产延伸：**

    不仅是固定大小线程池，线上代码如果滥用 `CompletableFuture.supplyAsync(...)`（默认共用 `ForkJoinPool.commonPool()`）并在回调里嵌套 `join()` 或做阻塞 IO，高并发下同样会引发全局线程池饥饿雪崩！

    **正确修复手段：**

    - **彻底消除同池父等子阻塞**：
      - 方案 A（推荐）：**父/子线程池严格隔离**（如外层编排池与下游 IO 增强池分离，或使用 `CompletableFuture.thenCompose` 纯异步编排不阻塞工作线程）。
      - 方案 B：若任务本身就在独立调用线程中，不要把阻塞 `join()` 的父任务和被等待的子任务放进同一个有界线程池。
    - 为每个自定义线程池配置**有界队列、明确线程名前缀（方便 `jstack` 排查）、合理拒绝策略**，并实现优雅关闭（`@PreDestroy`）。

??? danger "暗坑 2：@Transactional 包裹 250ms 慢 HTTP 调用，瞬间耗尽 HikariCP（pool-size=4）"
    **故障代码模式：**

    ```java
    @Transactional
    public DispatchResult processBatch(String tenantId, String taskId, String payload) {
        // 1. 事务已经开启，并从 HikariCP 占用了一条宝贵的 JDBC 连接！
        String enriched = externalEnrichmentClient.enrich(payload); // 慢 HTTP 阻塞 250ms!
        // 2. 真正写入 dispatch_tasks 表耗时其实不到 2ms...
        jdbcTemplate.update("INSERT INTO dispatch_tasks ...", taskId, tenantId, payload, enriched, "DONE");
        return new DispatchResult(taskId, TenantContext.get(), enriched);
    }
    ```

    **根因拆解（算一笔小学数学题就懂了）：**

    - 数据库连接池 `maximum-pool-size = 4`。
    - 正常纯 DB 写入耗时 ~2ms，4 条连接理论可撑 **2000 TPS**。
    - 一旦 `@Transactional` 把 `250ms` 的慢 HTTP 调用包进事务里，每条连接被白白占着等网络 IO 250ms，整个服务的数据库吞吐瞬间暴跌到 **`4 / 0.25s = 16 TPS`**！只要并发超过 4 且持续几波，后续请求全部卡死在 `HikariPool.getConnection()`，触发 `Connection is not available` 级联雪崩。

    ```mermaid
    flowchart LR
        subgraph Bad["错误: 事务包裹慢 HTTP (连接白占 252ms)"]
            B1["获取 DB 连接"] --> B2["等待 HTTP 250ms"] --> B3["DB 写 2ms"] --> B4["释放连接"]
        end
        subgraph Good["正确: 缩小事务边界 (连接仅占 2ms)"]
            G1["无事务执行 HTTP 250ms"] --> G2["TransactionTemplate 获取连接"] --> G3["DB 写 2ms 并提交释放"]
        end
    ```

    **正确修复手段：**

    - **坚决将外部 RPC/HTTP/文件 IO 移出事务边界！**
    - 去掉方法级粗粒度 `@Transactional`，先在事务外并发完成 `ExternalEnrichmentClient` 调用，再用 **`TransactionTemplate`**（或独立小事务 Bean）**只包裹真正的数据库读写操作**。

??? danger "暗坑 3：ThreadLocal（TenantContext）未 clear() 且未透传子线程，引发跨租户串号"
    **故障代码模式：**

    1. **忘记清理**：请求入口调用 `TenantContext.set(tenantId)`，但未放在 `try { ... } finally { TenantContext.clear(); }` 中。由于 Tomcat/业务线程池的线程会被**反复复用**，当前请求结束后（尤其是抛异常提前退出时），旧的 `tenantId` 依然粘在线程上，下一个未覆盖上下文的任务就会读到上一个租户的数据！
    2. **异步丢上下文**：`ThreadLocal` 绑定在当前线程上，一旦把任务提交到异步线程池执行，子线程里 `TenantContext.get()` 要么拿到 `null`，要么拿到该工作线程**上一次执行别的租户任务残留的脏值**！

    **正确修复手段：**

    - **入口严格 `try-finally` 清理**：谁 `set`，谁在 `finally` 里 `clear()`（或者恢复旧快照 `previous`）。
    - **异步显式捕获与透传上下文快照**：提交到线程池之前，在主线程先捕获 `final String tenantId = TenantContext.get();`，包装子任务：

    ```java
    private <T> Supplier<T> wrapWithTenant(Supplier<T> task) {
        final String capturedTenant = TenantContext.get();
        return () -> {
            String previous = TenantContext.get();
            try {
                if (capturedTenant != null) {
                    TenantContext.set(capturedTenant);
                } else {
                    TenantContext.clear();
                }
                return task.get();
            } finally {
                if (previous != null) {
                    TenantContext.set(previous);
                } else {
                    TenantContext.clear();
                }
            }
        };
    }
    ```

---

## 5. AI 协作四步排障实战（假设驱动 Debug 工作流）

遇到存量代码故障，切忌直接把整个类和报错粘贴给 AI 说“帮我修好”。高级后端的排障节奏是：

```mermaid
flowchart LR
    D1["1. 复现并隔离故障"] --> D2["2. 采集证据定位根因"]
    D2 --> D3["3. 约束最小化 Diff 修复"]
    D3 --> D4["4. 回归测试锁死防复发"]
```

### Prompt 实战对比

=== "翻车 Prompt（直接丢报错让 AI 瞎改）"

    ```text
    AsyncDispatchAcceptanceTest 报超时、连接池不足和租户不对，请把 StarterAsyncDispatchService 全部重写一遍让测试通过。
    ```

    **为什么会翻车？**

    - AI 可能会把并发异步直接改回同步串行来“绕过”死锁和串号，性能直接垮掉；
    - AI 可能会把 `hikari.maximum-pool-size` 偷偷调大到 100 来掩盖事务包慢 IO 的根因（典型的治标不治本，面试官一眼识破直接挂！）。

=== "Tech Lead Prompt（证据驱动 + 最小改动约束）"

    ```text
    我们正在排查 java/lab03-async-bug-triage 中的 3 个线上故障，已知根因证据如下：
    1. 死锁：固定 2 线程共享池中父任务调用子任务并 join() 阻塞，导致池内线程全部等待队列子任务。
    2. 连接池打满：@Transactional 包裹了 250ms 的 ExternalEnrichmentClient 慢 HTTP 调用，
       在 HikariCP maximum-pool-size=4 下连接被 IO 长期占满。严禁通过调大连接池配置绕过问题！
    3. 租户串号：TenantContext(ThreadLocal) 既未显式透传到异步子线程，也未在 finally 中 clear/恢复。

    请在保持 AsyncDispatchService 接口签名和 HikariCP=4 配置不变的前提下，实现 SolutionAsyncDispatchService：
    - 隔离父/子线程池（或消除同池阻塞嵌套），确保并发派单无死锁且支持超时控制；
    - 将 ExternalEnrichmentClient 调用移出事务，使用 TransactionTemplate 仅包裹 DB 落库；
    - 封装上下文透传包装器，并在所有入口与子任务中严格使用 try-finally 清理/恢复 TenantContext。

    要求改动最小化、清晰可读，不要修改测试配置。
    ```

---

## 6. 验收参考实现（Solution 验证）

运行参考实现，验证三大故障回归验收测试 100% 全绿：

```bash
cd java
mvn test -pl lab03-async-bug-triage -Dlab.mode=solution
```

??? example "SolutionAsyncDispatchService 核心设计亮点（点击展开）"
    1. **线程池隔离 + 合理参数**：将编排与外部 IO 增强拆分到独立的命名线程池，杜绝同池父等子死锁；给外部调用加上明确超时上限，避免下游慢响应拖死全服务。
    2. **`TransactionTemplate` 精准缩窄事务边界**：250ms 的 `ExternalEnrichmentClient` 调用完全在事务外并发执行，只有在所有外部数据齐备后，才进入 `TransactionTemplate` 占用 HikariCP 连接完成毫秒级 DB 落库，在 `maximum-pool-size=4` 下也能轻松扛住高并发。
    3. **租户上下文零泄漏**：统一通过 `wrapWithTenant(...)` 捕获并恢复 `TenantContext`，并在方法退出 `finally` 块强制清理，彻底根绝线程池复用带来的跨租户串号。

---

## 7. 面试官高频连环追问（1–5 年社招必考）

### Q1：线上服务 CPU 很低但接口大面积超时卡死，你怎么在 5 分钟内区分是「线程池饥饿死锁」还是「数据库连接池打满」？

??? success "参考回答要点（点击展开）"
    直接拿 **Thread Dump（`jstack <pid>` 或 Arthas `thread -b` / `thread --state WAITING`）+ 监控指标** 交叉验证：
    1. **看线程栈帧**：
       - 若大量业务线程停在 `CompletableFuture.waitingGet` / `FutureTask.get` 且目标业务线程池所有工作线程都在等待同一类 Future，队列长度持续飙升 → **线程池饥饿死锁**。
       - 若大量线程停在 `com.zaxxer.hikari.pool.HikariPool.getConnection`，且部分持有连接的线程停在 `SocketInputStream.socketRead0`（外部 HTTP 客户端栈帧）→ **长事务/事务内慢 IO 导致连接池打满**。
    2. **看指标**：看 HikariCP 的 `active / pending / idle` 曲线：若 `active == maxPoolSize` 且 `pending > 0`，立刻查持有连接的慢 SQL 或事务内外部调用。

### Q2：为什么生产业务代码不建议直接用 `ForkJoinPool.commonPool()` 执行阻塞 IO 任务？自定义线程池怎么设计？

??? success "参考回答要点（点击展开）"
    - `ForkJoinPool.commonPool()` 是整个 JVM 共享的公共池，默认并行度仅为 `CPU 核数 - 1`（在 2 核容器里甚至只有 1 个线程！），且专为 **CPU 密集型计算** 设计。一旦里面混入慢 HTTP/DB 阻塞调用，会拖垮同 JVM 内所有 `parallelStream()` 和默认 `CompletableFuture` 任务。
    - **生产线程池设计 4 要素**：
      1. **按业务/IO 隔离**：核心链路与非核心链路、父编排与子 IO 分别建池，互不影响。
      2. **必须有界队列**：拒绝 `Executors.newFixedThreadPool`（默认无界 `LinkedBlockingQueue` 会 OOM）和 `newCachedThreadPool`（线程数无上限会打爆内存/CPU）。
      3. **自定义线程工厂命名**：带上池名（如 `enrichment-io-1`），`jstack` 排查一眼定位。
      4. **明确拒绝策略与优雅停机**：根据场景选 `AbortPolicy`（快速失败告警）或 `CallerRunsPolicy`（谨慎使用，避免反压打死上游 Tomcat 线程），并在容器销毁时 `shutdown` + `awaitTermination`。

### Q3：`InheritableThreadLocal` 能不能直接解决线程池里的 `TenantContext` 串号问题？

??? success "参考回答要点（点击展开）"
    **不能！这是社招超高频陷阱题。**
    - `InheritableThreadLocal` 只在 **`new Thread()` 创建子线程的那一瞬间**，把父线程的 `inheritableThreadLocals` 浅拷贝给子线程。
    - 而**线程池的核心机制就是线程复用**：线程一旦创建好之后，后续提交的新任务不会再触发 `new Thread()`，子线程里拿到的永远是**第一次创建该线程时的老租户**，反而会造成更隐蔽的串号事故！
    - **正确工程方案**：
      1. 自己封装 `Runnable`/`Callable`/`Supplier` 装饰器，在提交任务时显式捕获快照，执行完在 `finally` 中恢复原值（如本讲做法）。
      2. 接入成熟的上下文透传库（如阿里开源的 **TTL `TransmittableThreadLocal`** + `TtlExecutors` 修饰线程池），或在 Spring 中配置 `TaskDecorator`。

### Q4：把 `ExternalEnrichmentClient` 移出 `@Transactional` 之后，如果远程调用有副作用（比如扣费/扣积分）且后面 DB 落库失败了怎么办？

??? success "参考回答要点（点击展开）"
    - **如果是纯查询类外部接口**（如本讲的风控/画像增强）：无副作用，移出事务零风险，只需要做好超时、重试与降级即可。
    - **如果是写操作/有副作用的外部调用**：绝不能靠把 RPC 塞回本地 DB 事务来“假装原子”（网络抖动时远程可能已成功但本地超时回滚，数据照样不一致）。正确做法是：
      1. **先本地事务落库为 `INIT / PENDING` 状态**，事务提交后再调外部接口（带幂等键）；
      2. 根据外部响应再推进状态为 `SUCCESS / FAILED`；
      3. 异常未知态交由**定时扫表对账 + 幂等重试 / 冲正补偿**实现最终一致性（TCC / Saga / 本地消息表）。

---

接下来，我们将进入精准金融计算与边界测试矩阵的实战：**[第 4 讲 · 复杂计费与部分退款分摊](04-pricing-refund-engine.md)**。
