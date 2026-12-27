# 第 6 讲 · 需求演进与高可用聚合网关（3–5 年进阶）

## 1. 本讲目标 & 面试定位

| 维度 | 说明 |
|---|---|
| **建议限时** | 75–90 分钟（模拟真实 3–5 年社招高阶面：现场 4 轮连续加需求） |
| **目标岗位** | 3–5 年高级 Java 后端 / 业务架构 / 网关与高可用平台工程师 |
| **考察核心** | 多轮需求演进下的架构控制力、SingleFlight 防缓存击穿、令牌桶限流、超时取消与降级、防止 AI 生成面条代码 |
| **对应模块** | `java/lab06-resilient-gateway` |
| **核心类清单** | `ProductAggregationGateway`、`StarterAggregationGateway`、`SolutionAggregationGateway`、`SingleFlightCache`、`TokenBucketRateLimiter`、`GatewayPublicTest`、`GatewayAcceptanceTest` |

!!! note "为什么这题专杀 3–5 年「只会用 AI 写单文件」的候选人？"
    3–5 年社招 AI Coding 面试很少只给一份静态需求，面试官通常会**每 15 分钟加一个新需求**：先让你聚合下游，再加缓存，再加防击穿，再加限流，最后加超时取消与降级。
    如果你直接把新需求不断丢给 AI 往同一个类里追加，第 3 轮开始代码就会腐化成 **300 行嵌套地狱的「面条 Service」**，改一个新需求把上一轮的逻辑改崩。本题核心考察的是：**你能否像 Tech Lead 一样控制模块边界，指挥 AI 做干净的增量演进。**

---

## 2. 题目说明（投屏给学生看）

### 业务背景

实现一个高并发商品详情页聚合网关 `ProductAggregationGateway`，聚合多个下游微服务：

- **核心下游（不可降级）**：商品基础信息服务、价格/库存服务 —— 任一失败或超时，整体请求必须明确失败；
- **非核心下游（可优雅降级）**：商品评价 / 推荐服务 —— 超时或异常时，降级返回兜底默认值（如空评价/空推荐），主接口依然正常返回商品核心信息。

### 真实面试 4 轮需求演进脚本

| 演进轮次 | 面试官新增需求 | 核心验收标准 |
|---|---|---|
| **V1 · 基础聚合** | 并发调用核心与非核心下游，组装统一的商品详情响应 | 并行耗时 ≈ 最慢下游耗时（非串行累加），正常路径全绿 |
| **V2 · TTL 缓存 + SingleFlight** | 引入带 TTL 的热点缓存，并解决缓存失效瞬间的**热点 Key 击穿** | 50 个并发请求同时打中同一个未命中 `productId`，下游回源**只允许被调用 1 次** |
| **V3 · 令牌桶入口限流** | 引入 `TokenBucketRateLimiter`，限制入口 QPS 与最大突发容量 | 超过桶容量的突发流量在入口直接快速失败（Fail-Fast），**不消耗下游线程与配额** |
| **V4 · 超时隔离 + 任务取消 + 优雅降级** | 每个下游配置独立超时预算；非核心超时降级；超时必须主动取消慢任务 | 非核心下游 Hang 住 5 秒时，网关在超时预算内快速返回降级结果，且通过 `future.cancel(true)` 中断慢任务，防止工作线程池被僵尸任务耗尽 |

!!! warning "刻意留白点（3–5 年候选人必问的架构边界问题）"
    1. **缓存污染问题**：当非核心下游超时触发了**降级响应（残缺数据）**，这份降级结果能不能写入长 TTL 缓存？（如果写入，后续所有用户 60 秒内都会看到没有评价的残缺页面！）
    2. **SingleFlight 异常清理**：如果领头回源请求抛了异常，正在等待的其余 49 个请求怎么处理？`inFlight` Map 会不会残留失败的 `Future` 导致后续永远失败？
    3. **限流位置与时钟源**：限流是在查缓存之前还是之后？令牌桶补充时间用 `System.nanoTime()` 还是 `System.currentTimeMillis()`？

---

## 3. 现场翻车演示（Starter 复现）

在 `java/` 目录下执行 Maven 命令，观察 AI 堆出来的初版网关 `StarterAggregationGateway` 如何在高并发验收测试中全线失守：

```bash
cd java

# 1. 只跑公开功能测试 —— 单线程正常请求一切正常（绿）
mvn test -pl lab06-resilient-gateway -Dlab.mode=starter -Dtest=GatewayPublicTest

# 2. 跑全套验收测试（50 并发防击穿 + 突发限流 + 慢下游超时取消与降级）—— 全面翻车（红）
mvn test -pl lab06-resilient-gateway -Dlab.mode=starter
```

| 验收场景 | Starter 翻车表现 | 生产线上后果 |
|---|---|---|
| 50 并发热点 Key 失效 | 下游被穿透调用 **50 次**（期望 `1` 次） | 热点商品缓存过期瞬间打挂底层 DB / 商品服务 |
| 突发大流量冲关 | 无入口令牌桶限流，全部放行冲向下游 | 流量洪峰直接击穿网关与下游线程池 |
| 非核心下游 Hang 住 5 秒 | 主接口跟着傻等 5 秒，或超时后慢任务仍在后台空跑 | 线程池被僵尸任务迅速耗尽，引发全站雪崩 |
| 降级响应回写缓存 | 残缺数据污染缓存，下游恢复后仍持续返回空评价 | 线上「假故障」持续至整个 TTL 周期 |

---

## 4. Java 专属暗坑与架构演进拆解

### 请求流水线架构图（三层正交解耦）

```mermaid
flowchart LR
    REQ["客户端并发请求"] --> RL["TokenBucketRateLimiter (V3 入口令牌桶限流)"]
    RL -- "无令牌" --> REJ["快速拒绝 Fail-Fast"]
    RL -- "通过" --> SF["SingleFlightCache (V2 TTL 缓存 + 合并回源)"]
    SF -- "缓存命中" --> OK["直接返回完整响应"]
    SF -- "缓存未命中 (仅领头请求回源)" --> AGG["Parallel Aggregator (V1/V4 并发超时 + 降级编排)"]
    AGG --> C1["核心下游: 商品基础 + 库存 (失败则整体报错)"]
    AGG --> C2["非核心下游: 评价/推荐 (超时 future.cancel(true) + 降级)"]
    C1 --> MERGE["聚合结果判定"]
    C2 --> MERGE
    MERGE -- "完整结果" --> PUT["写入 TTL 缓存"]
    MERGE -- "含降级结果" --> NOPUT["跳过长缓存，直接返回"]
```

??? danger "暗坑 1：缺失 SingleFlight 导致缓存击穿，或 inFlight 异常未清理导致永久死锁"
    **AI 典型翻车写法**：

    ```java
    // 翻车 1：经典的 Check-Then-Act，50 个并发请求全部 cache.get == null，50 次同时回源！
    ProductDetail cached = cache.get(productId);
    if (cached != null) return cached;
    ProductDetail loaded = loadFromDownstreams(productId);
    cache.put(productId, loaded);
    return loaded;

    // 翻车 2：即使让 AI 加了 inFlight Map，也常忘在 finally 里按 (key, future) 精准清理，
    // 一旦某次回源抛异常，后续请求永远拿到那个失败的 Future！
    ```

    **Tech Lead 修正规约（`SingleFlightCache`）**：

    1. 查本地缓存命中且未过 TTL 直接返回；
    2. 未命中时，使用 `ConcurrentHashMap<K, CompletableFuture<V>> inFlight` 协调合并回源：只有一个领头线程执行 `loader.get()`，其余同 Key 并发线程复用同一个 `CompletableFuture` 等待结果；
    3. 领头线程执行结束时，**在 `finally` 块中必须执行 `inFlight.remove(key, myFuture)`**，确保无论成功、失败还是取消，都不会残留僵尸 Future；
    4. 仅当结果完整（非降级残缺数据）时才写入 TTL 缓存。

??? danger "暗坑 2：超时只捕获 TimeoutException，却忘了取消下游任务（且 CompletableFuture.cancel 有大坑！）"
    **AI 典型翻车写法**：

    ```java
    CompletableFuture<List<Review>> reviewFuture =
        CompletableFuture.supplyAsync(() -> reviewClient.fetch(productId), executor);
    try {
        reviews = reviewFuture.get(150, TimeUnit.MILLISECONDS);
    } catch (TimeoutException e) {
        // 翻车 1：根本没调用 cancel！下游慢任务继续占用工作线程 5 秒！
        // 翻车 2：就算写了 reviewFuture.cancel(true)，CompletableFuture 源码根本不中断工作线程！
        reviews = Collections.emptyList();
    }
    ```

    **Java 专属深坑揭秘**：
    打开 JDK 8 `CompletableFuture.cancel(boolean mayInterruptIfRunning)` 源码，你会震惊地发现参数 `mayInterruptIfRunning` **完全没有被使用**——它只是把 Future 状态标记为 `CancellationException`，**绝对不会向底层执行线程发送 `Thread.interrupt()`**！

    **Tech Lead 修正规约**：

    - 需要真正可中断的超时取消任务，应当使用 `Future<T> future = executor.submit(() -> ...)`（底层是 `FutureTask`）；
    - 超时进入 `catch (TimeoutException e)` 时，**显式调用 `future.cancel(true)`**，真实触发工作线程的 `Thread.interrupt()`，配合响应中断的下游客户端及时终止阻塞并归还线程；
    - 核心下游超时同样必须 `cancel(true)` 后再向上抛出超时异常。

??? danger "暗坑 3：令牌桶用 System.currentTimeMillis() 遭遇时钟回拨 & 非原子超发"
    **AI 典型翻车写法**：

    ```java
    // 翻车 1：currentTimeMillis 受 NTP 校时影响可能回拨，导致 elapsed < 0 扣减令牌
    // 翻车 2：无同步/原子控制，高并发下多个线程同时读到 tokens == 1 全部放行
    long now = System.currentTimeMillis();
    tokens = Math.min(capacity, tokens + (now - lastRefill) * rate / 1000.0);
    if (tokens >= 1) {
        tokens -= 1;
        return true;
    }
    ```

    **Tech Lead 修正规约（`TokenBucketRateLimiter`）**：

    - 使用**单调递增时钟 `System.nanoTime()`**（或注入可测的 `LongSupplier nanoTimeSource`，方便单测瞬间推进时间而不必 `Thread.sleep`）；
    - 将「按经过纳秒补充令牌（封顶 `capacity`） + 判断并扣减 1 枚令牌」封装在临界区（`synchronized` 或无锁 CAS）内，确保严格原子性；
    - 保护性判断 `if (nowNanos > lastRefillNanos)`，彻底免疫负时间差。

??? danger "暗坑 4：4 轮需求叠加后失控成 300 行面条 Service"
    **为什么 AI 特别容易写面条代码？**
    因为当你说「再帮我给 `Gateway` 加上限流和缓存」时，AI 为了少改文件，倾向于把 `Map`、令牌桶字段、超时 `try-catch`、降级逻辑全部塞进同一个 `getProductDetail()` 方法里。到第 4 轮时，方法超过 200 行，AI 自己都看花眼，改降级逻辑时顺手把 SingleFlight 的清理删了。

    **Tech Lead 架构铁律**：
    **「加需求不加嵌套，先切组件再填肉」** —— 强制拆分为 3 个正交、可独立单测的组件：

    - `TokenBucketRateLimiter`：只关心速率、桶容量、原子扣减；
    - `SingleFlightCache`：只关心 TTL、并发合并回源、条件写入（不缓存降级脏数据）；
    - `SolutionAggregationGateway`：只关心编排流水线（限流 → 缓存/回源 → 并发下游超时与降级），核心主方法不超过 40 行，一目了然。

---

## 5. AI 协作四步解题实战

### 多轮演进 Prompt 对比

=== "翻车 Prompt（往原类里硬塞）"
    ```text
    在刚才的 ProductAggregationGateway.getProductDetail 里直接加上：
    1. 60秒本地缓存和防击穿；
    2. 每秒100次的令牌桶限流；
    3. 评价服务超过 150ms 就降级返回空列表，别影响主接口。
    全部写在一个类里方便我看。
    ```

    **必然翻车点**：单类膨胀失控、`CompletableFuture.cancel(true)` 假取消、降级残缺数据被塞进 60 秒缓存、旧测试和并发边界互相打架。

=== "Tech Lead Prompt（正交组件 + 增量演进）"
    ```text
    我们要分 3 个独立组件重构高可用商品聚合网关，严禁把所有逻辑塞进单个 Service 方法：

    组件 1：TokenBucketRateLimiter
    - 基于可注入的纳秒单调时钟（默认 System::nanoTime），支持 refillPerSecond 与 capacity。
    - tryAcquire() 必须线程安全，原子补充并扣减令牌。

    组件 2：SingleFlightCache<K, V>
    - 支持 TTL 过期判定与同 Key 并发回源合并（ConcurrentHashMap<K, CompletableFuture<V>> inFlight）。
    - 无论回源成功还是抛异常，必须在 finally 中执行 inFlight.remove(key, future)。
    - 支持 Predicate<V> shouldCache 回调，避免将降级后的残缺结果写入长 TTL 缓存。

    组件 3：SolutionAggregationGateway
    - 请求流水线：先执行 rateLimiter.tryAcquire()（超限抛 RateLimitExceededException），再走 singleFlightCache。
    - 回源阶段：使用独立 ExecutorService.submit(...) 并发拉取核心下游（商品基础、库存）与非核心下游（评价/推荐）。
    - 每个下游严格控制超时预算；超时时必须显式调用 Future.cancel(true) 中断工作线程。
    - 核心下游失败/超时直接向上抛错；非核心下游失败/超时优雅降级为默认值，并标记响应为 degraded=true（跳过长 TTL 缓存）。
    ```

### 4 轮演进的课堂防回归策略

每完成一轮演进，**绝不删掉上一轮的测试**，而是增量追加验收用例：

1. **V1 绿灯**：验证并发总耗时远小于各下游串行耗时之和；
2. **V2 绿灯**：`CountDownLatch` 对齐 50 线程同时查同一热点 `productId`，断言下游调用计数器 `AtomicInteger == 1`；
3. **V3 绿灯**：注入可控时钟，瞬发超出桶容量的请求，断言超限部分秒级被拒且下游调用数为 0；
4. **V4 绿灯**：Mock 非核心下游 `Thread.sleep(5000)`，断言网关在超时预算内成功返回核心数据 + 降级标记，且 Mock 下游确实收到了 `InterruptedException`（验证 `future.cancel(true)` 生效）。

---

## 6. 验收参考实现（Solution 验证）

切换到 `solution` 模式，一次性通过全部并发、防击穿、限流与超时取消验收测试：

```bash
cd java
mvn test -pl lab06-resilient-gateway -Dlab.mode=solution
```

**`SolutionAggregationGateway` 核心亮点**：

- **职责边界清晰**：`TokenBucketRateLimiter`、`SingleFlightCache`、`SolutionAggregationGateway` 各自高内聚，单类均在百行左右，阅读与扩展成本极低。
- **真正的中断取消**：通过 `ExecutorService.submit()` 获取 `FutureTask`，超时后 `future.cancel(true)` 精准中断慢下游线程，彻底杜绝线程池资源泄漏。
- **缓存防污染机制**：区分完整结果与降级结果，降级响应直接返回给当前用户而不写入长 TTL 缓存，下游恢复后立即自愈。

---

## 7. 面试官高频连环追问（3–5 年社招必考）

### 追问 1：`CompletableFuture.cancel(true)` 真的能中断正在运行任务的后台线程吗？

??? success "参考回答要点"
    - **不能！这是 Java 并发面试的高频杀手题。**
    - `CompletableFuture` 设计上并不持有执行它的工作线程引用（一个 `CompletableFuture` 可以被任意外部线程 `complete()`），因此其源码中的 `cancel(boolean mayInterruptIfRunning)` 完全忽略了布尔参数，只负责把状态设为 `CancellationException`，后台任务仍会继续跑到自然结束。
    - **正确做法**：
      - 如果需要超时中断底层线程，应使用 `ExecutorService.submit(Callable)` 返回的 `FutureTask` 并调用 `future.cancel(true)`；
      - 同时必须保证下游任务本身能响应中断（例如可中断 IO、带超时配置的 HTTP 客户端如 OkHttp / Netty / Apache HttpClient 配合中断钩子），否则线程即使置了中断标志位也不会立刻退出。

### 追问 2：非核心下游超时返回了降级响应（缺少评价），该不该写入缓存？如果不写，评价服务挂了 10 分钟岂不是每次都穿透回源？

??? success "参考回答要点"
    - **绝对不能写入原本的长 TTL 缓存**（例如 5 分钟），否则评价服务 10 秒后恢复了，用户还要继续忍受 4 分 50 秒的残缺页面。
    - **生产级折中方案（分层短缓存 / 独立降级缓存）**：
      1. **拆分缓存粒度**：把「商品核心信息」和「商品评价」分开缓存（甚至只在网关分别做 SingleFlight），核心数据照常享 5 分钟缓存，不会因为评价挂了而跟着穿透；
      2. **短 TTL 负缓存 / 降级缓存**：对降级结果仅给极短 TTL（如 3–5 秒），既能挡住下游故障期间的高频穿透，又能在下游恢复后几秒内自动恢复完整数据。

### 追问 3：单机版 `TokenBucketRateLimiter` 和 `SingleFlightCache` 在多副本集群（比如 20 个 Pod）下有哪些局限？怎么演进？

??? success "参考回答要点"
    - **单机限流的局限**：如果全局限制下游承受 1000 QPS，均摊到 20 个 Pod 每台 50 QPS；当负载均衡不均或动态扩缩容时，单机限流要么浪费配额要么打穿下游。
      - **演进**：使用 **Redis + Lua 脚本**实现原子分布式令牌桶 / 滑动窗口，或采用 Sentinel 集群限流（Token Server），同时保留本地限流作为 Redis 故障时的兜底防线。
    - **单机 SingleFlight 的局限**：20 个 Pod 在缓存同时失效时，仍会有最多 20 次穿透请求打向下游（虽然已比 20×50=1000 次降了两个数量级）。
      - **演进**：对超高并发热点 Key，可在网关前端引入一致性哈希路由（同 Key 打到固定 Pod 提高单机命中与合并率），或在 Redis 层结合分布式互斥锁（`SET NX PX`）+ 逻辑过期异步刷新（永不过期策略）消除冷启动击穿。

### 追问 4：既然已经有了单下游超时 + 降级，为什么高可用系统还要引入熔断器（Circuit Breaker，如 Resilience4j / Sentinel）？

??? success "参考回答要点"
    - **超时 + 降级解决的是「单次请求不被拖死」**，但假设评价服务已经彻底宕机，每秒进来 1000 个请求，每个请求都要傻等 150ms 才触发超时降级——这意味着系统依然要持续白白占用 `1000 * 0.15 = 150` 个并发线程，且整体 P99 延迟从 20ms 恶化到 150ms！
    - **熔断器解决的是「快速止损与自愈」**：当检测到下游失败率 / 慢调用比例超过阈值（例如 10 秒内超过 50%），熔断器切入 **OPEN（断开）** 状态，后续请求在 **0.1ms 内直接走降级**，彻底不发起网络调用；等待冷却窗口后再放少量探测流量进入 **HALF-OPEN（半开）** 验证下游是否恢复，成功后自动闭合。

---

> 延伸速查：[附录 A · Java 8 / Spring Boot AI 十大生产级暗坑速查手册](appendix-java-pitfalls.md) ｜ [附录 B · 讲师投屏与课堂 Demo 操作手册](appendix-instructor-guide.md)
