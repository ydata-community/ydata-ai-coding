# 附录 A · Java 8 / Spring Boot AI 十大生产级暗坑速查手册

> 面向 1–5 年 Java 后端工程师的 **AI 代码审校（Code Review）口袋手册**。
> 面试写完代码、提交前用 60 秒对照本表扫一遍，就能避开 90% 让面试官直接给「No Hire」的经典 AI 陷阱。

---

## 1. 十大暗坑全景速查表

| # | 暗坑名称 | AI 典型翻车写法 | Tech Lead 审校修正 | 对应实操讲次 |
|---|---|---|---|---|
| **01** | `@Transactional` 同类自调用失效 & 受检异常不回滚 | 同类 `this.doSave()` 调用带事务方法；只写 `@Transactional` 遇到受检 `Exception` 不回滚 | 拆独立 Bean 或注入代理调用；显式声明 `@Transactional(rollbackFor = Exception.class)` | [第 1 讲](01-order-state-machine.md) |
| **02** | 状态机无合法流转守卫 & 缺幂等控制 | `order.setStatus(target)` 直接覆盖；重复请求创建多条记录或重复扣款 | 维护显式合法状态跃迁表 + 幂等键唯一索引（`Idempotency-Key`）+ 数据库条件状态更新 | [第 1 讲](01-order-state-machine.md) |
| **03** | `synchronized` 套在 `@Transactional` 内部 | `@Transactional` 方法内部加 `synchronized(this)`，锁在事务提交前释放，下个线程读到旧库存 | 锁必须包在事务**外层**（或在事务外加分布式锁），或直接用数据库原子条件更新 | [第 2 讲](02-seckill-concurrency.md) |
| **04** | Check-Then-Act 并发超卖 | 先 `select stock`，`if (stock > 0)` 再 `update stock = stock - 1` | 改为单条原子 SQL：`UPDATE ... SET stock = stock - 1 WHERE id = ? AND stock > 0`（或乐观锁版本号） | [第 2 讲](02-seckill-concurrency.md) |
| **05** | `ForkJoinPool.commonPool()` 阻塞死锁 & 事务内慢 IO | `CompletableFuture.supplyAsync(fn)` 不传线程池做阻塞嵌套等待；在 `@Transactional` 内调远程 HTTP | 为 IO 任务显式指定隔离的自定义 `ThreadPoolExecutor`；将慢 HTTP 移出数据库事务 | [第 3 讲](03-async-bug-triage.md) |
| **06** | 线程池复用未清理 `ThreadLocal` 致数据串号 | 拦截器/异步任务 `ctx.set(userId)` 后未在 `finally` 中 `remove()` | 严格 `try { ... } finally { ctx.remove(); }`；跨线程显式传递上下文快照并在子线程 `finally` 清理 | [第 3 讲](03-async-bug-triage.md) |
| **07** | 浮点精度漂移、尾差不守恒 & 写死系统时间 | `double` / `new BigDecimal(double)` 算钱；逐项 `HALF_UP` 致 `33+33+33=99`；直接 `Instant.now()` | 金额统一 `long` 分 + `BigDecimal(String)`；最大余数法守恒分摊；构造器注入 `java.time.Clock` | [第 4 讲](04-pricing-refund-engine.md) |
| **08** | 多轮部分退款漏算累计已退上限 | 仅校验 `request <= orderPaid`，连续两次退 60% 导致超退资损 | 严格校验 `request <= paid - alreadyRefunded`；末次退尽剩余项直接退完 `remaining` | [第 4 讲](04-pricing-refund-engine.md) |
| **09** | `Files.readAllLines` OOM + 无界队列 + `shutdownNow()` 丢任务 | 整文件读进 `List<String>`；用 `Executors.newFixedThreadPool`；停机调 `shutdownNow()` | `BufferedReader` 流式 + 32 路外部哈希分片（`Math.floorMod`）；有界 `ThreadPoolExecutor` + `shutdown()` & `awaitTermination()` | [第 5 讲](05-reconciliation-low-mem.md) |
| **10** | 缺失 SingleFlight 缓存击穿 + `CompletableFuture.cancel(true)` 假取消 | `cache.get` 判空后并发穿透回源；超时后调 `CompletableFuture.cancel(true)` 以为能中断线程 | `ConcurrentHashMap<K, CompletableFuture<V>>` 合并回源 + `finally` 清理；改用 `ExecutorService.submit()` 的 `Future.cancel(true)` 真中断；降级结果不写长缓存 | [第 6 讲](06-resilient-gateway.md) |

---

## 2. 重点高危代码对比卡片

### 卡片 A：Spring 事务与并发锁（第 1–2 讲）

=== "AI 典型翻车写法"
    ```java
    @Transactional // 1. 缺 rollbackFor；2. 锁在事务里面，释放锁时事务还没提交！
    public void deduct(Long skuId) {
        synchronized (this) {
            Stock stock = repo.findById(skuId).get();
            if (stock.getCount() <= 0) throw new BizException("无库存");
            stock.setCount(stock.getCount() - 1);
            repo.save(stock);
        }
    }
    ```

=== "Tech Lead 审校修正"
    ```java
    @Transactional(rollbackFor = Exception.class)
    public void deduct(Long skuId) {
        // 利用数据库行锁 + 条件更新，单条 SQL 原子防超卖，无需 JVM 进程锁
        int updated = repo.deductIfEnough(skuId, 1);
        if (updated == 0) {
            throw new BizException("库存不足");
        }
    }
    ```

### 卡片 B：线程上下文与异步池（第 3 讲）

=== "AI 典型翻车写法"
    ```java
    // 1. 占用全局 commonPool 做阻塞等待；2. 复用线程未清理 ThreadLocal 造成跨用户串号
    CompletableFuture.supplyAsync(() -> {
        TenantContext.set(tenantId);
        return remoteCall();
    });
    ```

=== "Tech Lead 审校修正"
    ```java
    CompletableFuture.supplyAsync(() -> {
        TenantContext.set(tenantId);
        try {
            return remoteCall();
        } finally {
            TenantContext.clear(); // 必须 remove()，杜绝串号与内存泄漏
        }
    }, ioExecutor); // 必须显式指定隔离的 IO 线程池
    ```

### 卡片 C：金额计算与时间可测性（第 4 讲）

=== "AI 典型翻车写法"
    ```java
    // double 精度漂移 + 写死系统时间
    long pay = (long) (priceYuan * 0.85 * 100);
    boolean valid = Instant.now().isBefore(coupon.getEndAt());
    ```

=== "Tech Lead 审校修正"
    ```java
    // 全程 long 分 + 字符串构造 BigDecimal + 注入 Clock
    long pay = BigDecimal.valueOf(priceCents)
        .multiply(new BigDecimal("0.85"))
        .setScale(0, RoundingMode.HALF_UP)
        .longValueExact();
    boolean valid = Instant.now(clock).isBefore(coupon.getEndAt());
    ```

### 卡片 D：低内存流式与优雅停机（第 5 讲）

=== "AI 典型翻车写法"
    ```java
    List<String> lines = Files.readAllLines(csvPath); // -Xmx128m 直接 OOM
    ExecutorService pool = Executors.newFixedThreadPool(4); // 无界队列
    pool.shutdownNow(); // 强杀丢掉已入队任务
    ```

=== "Tech Lead 审校修正"
    ```java
    // 1. 流式读取 + 32 路 Math.floorMod 哈希分片
    try (BufferedReader br = Files.newBufferedReader(csvPath, StandardCharsets.UTF_8)) { ... }

    // 2. 有界线程池 + CallerRunsPolicy + 优雅排空停机
    ThreadPoolExecutor pool = new ThreadPoolExecutor(
        4, 4, 0L, TimeUnit.MILLISECONDS,
        new ArrayBlockingQueue<>(256),
        namedFactory,
        new ThreadPoolExecutor.CallerRunsPolicy()
    );
    pool.shutdown();
    pool.awaitTermination(30, TimeUnit.SECONDS);
    ```

### 卡片 E：缓存击穿与超时真取消（第 6 讲）

=== "AI 典型翻车写法"
    ```java
    CompletableFuture<List<Review>> f = CompletableFuture.supplyAsync(this::fetchReviews, pool);
    try {
        return f.get(150, TimeUnit.MILLISECONDS);
    } catch (TimeoutException e) {
        f.cancel(true); // 假取消！CompletableFuture.cancel 不会中断底层线程
        return Collections.emptyList();
    }
    ```

=== "Tech Lead 审校修正"
    ```java
    Future<List<Review>> f = pool.submit(this::fetchReviews);
    try {
        return f.get(150, TimeUnit.MILLISECONDS);
    } catch (TimeoutException e) {
        f.cancel(true); // FutureTask.cancel(true) 真正向工作线程发 interrupt()
        return Collections.emptyList();
    }
    ```

---

## 3. 交付前 60 秒关键字扫雷清单

面试写完代码、准备让面试官 Review 之前，直接在 IDE 里搜索以下 8 个高危关键词，命中即检查：

| 搜索关键词 | 重点检查项 |
|---|---|
| `@Transactional` | 是否存在同类自调用？是否补了 `rollbackFor = Exception.class`？内部有没有慢 HTTP 调用？ |
| `synchronized` | 是不是套在了 `@Transactional` 里面？锁对象是不是 `this` 或字符串常量？ |
| `double` / `BigDecimal(` | 金额计算里有没有浮点数？有没有误用 `new BigDecimal(double)`？ |
| `.now(` | 有没有无参 `Instant.now()` / `LocalDateTime.now()` 导致无法注入 `Clock`？ |
| `ThreadLocal` | 每个 `set()` 是否都有对应的 `try / finally { remove(); }`？ |
| `readAllLines` / `Executors.new` | 是否全量读大文件？是否创建了无界队列线程池？ |
| `shutdownNow` | 停机逻辑是不是直接强杀丢了未执行任务？ |
| `CompletableFuture` | 是否漏传自定义线程池？超时后是否误以为 `CompletableFuture.cancel(true)` 能中断线程？ |

---

## 4. 预告：跨语言同题库 AI 专属暗坑速览（Go / Python）

本课程的 6 道业务题与验收契约将复用到 Go 与 Python 语言栈。不同语言的运行时特性不同，AI 的翻车点也高度语言相关：

| 语言栈 | AI 高频翻车暗坑（后续专题覆盖） |
|---|---|
| **Go** | 1. Goroutine 泄漏（无 `context.Context` 超时取消、无缓冲 channel 永久阻塞）<br>2. 并发读写原生 `map` 直接 `fatal error`（无法 `recover`）<br>3. `for range` 闭包捕获循环变量（Go < 1.22）与 `sync.Mutex` 值拷贝<br>4. 忽略 `defer rows.Close()` 耗尽 DB 连接池，或 `defer` 放在循环内堆积释放 |
| **Python** | 1. `asyncio` 事件循环中混入同步阻塞调用（`requests.get` / `time.sleep` 卡死全协程）<br>2. 可变默认参数 `def calc(items=[]):` 跨请求状态串号<br>3. 金融计算直接用 `float` 而非 `Decimal(str)` / 整数分<br>4. ORM（SQLAlchemy / Django）默认懒加载引发隐式 N+1 查询与未关闭 Session |

---

> 讲师课堂执行指南：[附录 B · 讲师投屏与课堂 Demo 操作手册](appendix-instructor-guide.md)
