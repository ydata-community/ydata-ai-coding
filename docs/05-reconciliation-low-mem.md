# 第 5 讲 · 低内存 SLA 账单对账与可靠派发

## 1. 本讲目标 & 面试定位

| 维度 | 说明 |
|---|---|
| **建议限时** | 60 分钟（前 10 分钟估算内存预算，35 分钟流式分片与有界派发实现，15 分钟压测与调优追问） |
| **目标岗位** | 2–5 年 Java 后端工程师（支付清结算、数据管道、批处理与 JVM 性能治理高频题） |
| **考察核心** | 受限堆内存（**`-Xmx128m`**）下的外部哈希分片、流式 IO 资源关闭、有界线程池背压、优雅停机零丢任务 |
| **对应模块** | `java/lab05-reconciliation-low-mem` |
| **核心类清单** | `BillReconciler`、`WebhookDispatcher`、`StarterBillReconciler`、`SolutionBillReconciler`、`StarterWebhookDispatcher`、`SolutionWebhookDispatcher`、`ReconciliationPublicTest`、`ReconciliationAcceptanceTest` |

!!! danger "硬性 JVM 约束：`-Xmx128m` 已写入 `pom.xml`！"
    本模块的 `pom.xml` 通过 `<lab.jvm.args>-Xmx128m</lab.jvm.args>` 直接锁死了 Surefire 测试进程的 JVM 最大堆内存。
    **调大 `-Xmx` 属于作弊行为**——生产容器同样不会因为一个定时对账任务就把 Pod 内存从 512MB 扩到 8GB。

---

## 2. 题目说明（投屏给学生看）

### 业务背景

支付平台每日 T+1 凌晨需要对「平台账单 CSV」和「第三方支付渠道账单 CSV」进行全量核对（本实验测试规模为双边各 **25 万行**，生产环境可达数百万行），精准找出三类对账差异：

- **平台多账**（仅平台有，渠道无）
- **渠道多账**（仅渠道有，平台无）
- **金额 / 状态不一致**（双方都有同一订单号，但金额或状态不匹配）

发现差异后，通过异步回调组件 `WebhookDispatcher` 将差异事件可靠推送给下游告警与核销系统。

### 明确需求

1. **严格低内存对账（`BillReconciler`）**：在 **`-Xmx128m`** 堆内存限制下，完成双边各 25 万行无序 CSV 文件的全量核对，不得触发 `OutOfMemoryError`，且对账完成后清理所有临时文件与文件句柄。
2. **有界背压与可靠派发（`WebhookDispatcher`）**：
   - 支持并发向慢速下游推送差异 Webhook；
   - 必须有明确的任务队列上限与背压机制，严禁在下游变慢时无限堆积任务撑爆 128MB 堆；
   - 调用 `close()` / `shutdown()` 优雅停机时，**所有已提交接收的差异事件必须全部派发完成，不允许丢失任何一条**。

!!! warning "刻意留白点（面试时主动和面试官对齐）"
    1. **输入文件是否有序？** 真实渠道账单通常按渠道流水号或时间排列，并不按平台订单号有序，因此不能直接假定双指针归并可用。
    2. **单文件内是否存在重复订单号？** 是否需要记录重复记录或去重告警？
    3. **下游变慢时的背压预期**：是让提交方同步减速（如 `CallerRunsPolicy`），还是快速拒绝返回失败？
    4. **优雅停机的等待超时上限**：正常等待排空多久？超出绝对兜底时间后如何上报未完成任务？

---

## 3. 现场翻车演示（Starter 复现）

在 `java/` 目录下执行 Maven 命令，观察 AI 习惯性写出的 `StarterBillReconciler` 与 `StarterWebhookDispatcher` 在 `-Xmx128m` 紧箍咒下瞬间崩溃：

```bash
cd java

# 1. 只跑公开小样本测试 —— 几十行数据，Starter 轻松全绿
mvn test -pl lab05-reconciliation-low-mem -Dlab.mode=starter -Dtest=ReconciliationPublicTest

# 2. 跑全套测试（25 万行对账 + 慢速 Webhook + 优雅停机验收，-Xmx128m 生效）—— 直接炸红！
mvn test -pl lab05-reconciliation-low-mem -Dlab.mode=starter
```

| 测试集 | Starter 表现 | 翻车现象 | 根因定位 |
|---|---|---|---|
| `ReconciliationPublicTest` | **PASS** | 小文件（< 100 行）瞬间完成 | 数据量太小，完全触碰不到 128MB 堆红线与队列背压 |
| `ReconciliationAcceptanceTest` | **FAIL** | 1. `OutOfMemoryError: Java heap space`<br>2. 停机后大量 Webhook 任务丢失 | 1. `Files.readAllLines()` + 双全量 `HashMap`<br>2. `Executors.newFixedThreadPool(4)` 无界队列 + `shutdownNow()` 粗暴强杀 |

---

## 4. Java 专属暗坑拆解

### 核心架构图：外部哈希分片 + 有界可靠派发

```mermaid
flowchart LR
    P["平台账单 CSV (250k 行)"] --> S1["流式 BufferedReader + 哈希路由 (32 shards)"]
    C["渠道账单 CSV (250k 行)"] --> S2["流式 BufferedReader + 哈希路由 (32 shards)"]
    S1 --> D["临时分片目录 (platform_0..31 / channel_0..31)"]
    S2 --> D
    D --> M["逐片串行加载比对 (单片仅约 1/32 内存)"]
    M --> R["输出差异事件"]
    M --> CL["finally 清理临时分片文件"]
```

```mermaid
flowchart LR
    IN["差异事件提交"] --> Q["有界 ArrayBlockingQueue (容量可控)"]
    Q --> TP["ThreadPoolExecutor (核心/最大线程受控)"]
    Q -. "队列满触发背压" .-> CR["CallerRunsPolicy (反压上游降速)"]
    TP --> WH["下游 Webhook 回调"]
    SD["优雅停机 close()"] --> ST1["executor.shutdown() 拒收新任务"]
    ST1 --> ST2["awaitTermination() 排空全部存量任务"]
```

??? danger "暗坑 1：Files.readAllLines() + 双全量 HashMap 直接打爆 -Xmx128m"
    **AI 典型翻车写法**：

    ```java
    // 翻车：一次性把 25 万行全部读入 List<String>，再构造两个 25 万条的 HashMap！
    List<String> platformLines = Files.readAllLines(platformCsv, StandardCharsets.UTF_8);
    List<String> channelLines = Files.readAllLines(channelCsv, StandardCharsets.UTF_8);

    Map<String, BillRecord> platformMap = new HashMap<>();
    for (String line : platformLines) { ... }
    Map<String, BillRecord> channelMap = new HashMap<>();
    for (String line : channelLines) { ... }
    ```

    **内存账本算一笔（为什么 25MB 的 CSV 会炸掉 128MB 堆？）**：

    - 单个 25 万行 CSV 磁盘约 15–20 MB，双边约 35–40 MB；
    - Java 8 中 `String` 底层是 `char[]`（UTF-16，每字符 2 字节）+ 对象头 + 数组头，光 `List<String>` 就会膨胀到原始字节的 **2.5–3 倍**；
    - 再加上 `split(",")` 生成的子串数组、`BillRecord` 对象、两个 `HashMap` 的 `Node` 数组与扩容期间的临时数组，峰值堆内存轻松突破 **250–350 MB**，在 `-Xmx128m` 下必挂 `OutOfMemoryError`！

    **Tech Lead 修正规约（32 路外部哈希分片 External Hash Sharding）**：

    1. 创建临时目录 `Files.createTempDirectory("reconcile-shards-")`，打开 32 个平台分片 `BufferedWriter` 与 32 个渠道分片 `BufferedWriter`；
    2. 使用 `BufferedReader` **逐行流式读取**原始 CSV，按 `int shard = Math.floorMod(orderId.hashCode(), 32)` 将该行写入对应编号的临时分片（相同 `orderId` 必然落入同一编号分片）；
    3. 关闭全部写入流后，从 `0` 到 `31` **逐个分片独立核对**：每次只把 `platform_i`（约 7,800 行，仅占 ~2–3 MB 堆）加载进 `HashMap`，再流式扫描 `channel_i` 边比对边 `remove`，扫描完剩下的即为平台多账；
    4. 下一轮分片开始前释放上一轮 `HashMap` 引用，整个对账过程峰值堆内存稳定在 **十几 MB**；
    5. `finally` 块中确保关闭所有打开的流并递归删除临时分片目录，防止磁盘与 FD 泄漏。

??? danger "暗坑 2：Executors.newFixedThreadPool(4) 无界队列 + shutdownNow() 丢任务"
    **AI 典型翻车写法**：

    ```java
    // 翻车 1：Alibaba Java 开发手册明令禁止！底层是无界 LinkedBlockingQueue(Integer.MAX_VALUE)
    private final ExecutorService executor = Executors.newFixedThreadPool(4);

    @Override
    public void close() {
        // 翻车 2：shutdownNow() 会立刻中断工作线程，并把队列里尚未执行的任务全部退回丢弃！
        executor.shutdownNow();
    }
    ```

    **根因剖析**：

    - **无界队列风险**：当上游扫描出数万条差异事件，而下游 Webhook 接口每次耗时 50ms 时，无界队列会瞬间塞满全部事件对象，既无背压，又会在 `-Xmx128m` 环境下引发 OOM；
    - **粗暴强杀丢任务**：`shutdownNow()` 不会等待队列里已经 `submit()` 成功的任务跑完，直接抛弃并返回 `List<Runnable>`，AI 甚至连返回值都没接，导致已接收的告警静默丢失！

    **Tech Lead 修正规约**：

    ```java
    // 1. 显式构造有界线程池 + 命名线程工厂 + 背压拒绝策略
    this.executor = new ThreadPoolExecutor(
        workerThreads,
        workerThreads,
        0L, TimeUnit.MILLISECONDS,
        new ArrayBlockingQueue<>(queueCapacity),
        namedThreadFactory("webhook-dispatcher-"),
        new ThreadPoolExecutor.CallerRunsPolicy()
    );

    // 2. 优雅停机：先拒收新任务，再等待存量任务全部执行完毕
    @Override
    public void close() {
        executor.shutdown();
        try {
            if (!executor.awaitTermination(shutdownTimeoutSeconds, TimeUnit.SECONDS)) {
                executor.shutdownNow();
            }
        } catch (InterruptedException e) {
            executor.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }
    ```

??? danger "暗坑 3：Math.abs(hashCode) % 32 的负数越界与文件句柄泄漏"
    **两个极其隐蔽的 Java 细节坑**：

    1. **负数分片下标**：如果订单号的 `hashCode()` 恰好等于 `Integer.MIN_VALUE`（`-2147483648`），`Math.abs(Integer.MIN_VALUE)` **依然是负数**（因为补码溢出），导致 `ArrayIndexOutOfBoundsException`！正确写法永远是 `Math.floorMod(orderId.hashCode(), SHARD_COUNT)` 或 `(orderId.hashCode() & 0x7fffffff) % SHARD_COUNT`。
    2. **多文件流异常关闭**：同时打开 32 个 `BufferedWriter` 时，如果第 17 个文件创建抛 `IOException`，或者写到一半出错，必须用循环捕获每个 `close()` 的异常并收集/抑制，确保前 16 个文件描述符全部关闭，不能在 `close()` 第 1 个抛异常时跳出循环导致其余 31 个 FD 泄漏。

---

## 5. AI 协作四步解题实战

### Step 1 & 2：Prompt 对比

=== "翻车 Prompt（一把梭）"
    ```text
    帮我写一个 Java 账单对账类 BillReconciler，读取两个 CSV 文件比对差异，
    再写一个 WebhookDispatcher 用线程池异步发送差异告警，支持 close 关闭。
    ```

    **必然翻车点**：AI 几乎 100% 用 `Files.readAllLines` + 双 `HashMap` + `Executors.newFixedThreadPool` + `shutdownNow()`，在 `-Xmx128m` 验收测试下秒挂。

=== "Tech Lead Prompt（规约先行）"
    ```text
    请基于 Java 8 实现低内存账单对账器 BillReconciler 与异步派发器 WebhookDispatcher，
    核心硬约束：JVM 堆内存上限严格为 -Xmx128m，测试数据双边各 25 万行无序 CSV。

    请遵守以下架构规约：
    1. BillReconciler（外部哈希分片）：
       - 严禁使用 Files.readAllLines 或将整份 CSV 全量加载进内存。
       - 使用 BufferedReader 流式扫描，按 Math.floorMod(orderId.hashCode(), 32) 将平台和渠道账单分别哈希路由到 32 对临时分片文件。
       - 逐片（0..31）串行加载单分片（仅约 1/32 数据）进内存 HashMap，流式比对另一侧分片，识别平台多账、渠道多账、金额/状态不一致三类差异。
       - 使用 try-with-resources 与安全批量关闭工具，finally 中彻底清理临时目录。
    2. WebhookDispatcher（有界背压 + 优雅停机）：
       - 禁止使用 Executors.newFixedThreadPool，必须显式构造 ThreadPoolExecutor + 有界 ArrayBlockingQueue + CallerRunsPolicy。
       - close() 必须使用 shutdown() + awaitTermination()，确保所有已提交的任务 100% 派发完成后再返回，严禁直接 shutdownNow() 丢任务。
       - 正确处理 InterruptedException 并恢复中断标志。
    ```

### Step 3 & 4：AI 代码审校要点

- **内存预算复核**：确认 `SolutionBillReconciler` 在主流程中没有任何持有全部行的 `List` 或全局 `Map`，且单分片 `HashMap` 声明在 `for (int shard = 0; shard < 32; shard++)` 循环**内部**（让 GC 每次迭代都能立刻回收上一片内存）。
- **流与临时文件清理**：确认无论正常结束还是中途异常，临时目录都被清理干净。
- **停机语义核查**：确认 `close()` 期间不接收新任务（`shutdown()` 之后若再提交有清晰处理）且已接受任务零丢失。

---

## 6. 验收参考实现（Solution 验证）

切换到 `solution` 模式，在 `-Xmx128m` 硬限制下验收全绿：

```bash
cd java
mvn test -pl lab05-reconciliation-low-mem -Dlab.mode=solution
```

**`SolutionBillReconciler` & `SolutionWebhookDispatcher` 核心亮点**：

- **峰值内存可控**：32 路外部哈希分片将 25 万行/边的比对内存压缩为单分片约 7,800 行，在 `-Xmx128m` 下留有充裕 GC 余量。
- **零负数越界**：分片路由采用 `Math.floorMod`，彻底免疫 `Integer.MIN_VALUE` 陷阱。
- **有界背压不炸堆**：显式 `ThreadPoolExecutor` + `ArrayBlockingQueue` + `CallerRunsPolicy`，下游变慢时自动向生产端传导反压。
- **优雅停机零丢单**：`shutdown()` + `awaitTermination()` 确保所有已入队和执行中的 Webhook 回调全部落袋为安。

---

## 7. 面试官高频连环追问（1–5 年社招必考）

### 追问 1：为什么 `Math.abs(key.hashCode()) % 32` 在 Java 里是定时炸弹？怎么写才绝对安全？

??? success "参考回答要点"
    - 在 32 位二进制补码表示中，`Integer.MIN_VALUE` 是 `-2147483648`，而最大正整数是 `2147483647`。因此 `Math.abs(Integer.MIN_VALUE)` 发生算术溢出，返回值**仍然是 `-2147483648`**（例如字符串 `"polygenelubricants"` 的 `hashCode()` 就恰好是 `Integer.MIN_VALUE`）。
    - 取模后得到负索引或非法分片号，直接触发 `ArrayIndexOutOfBoundsException`。
    - **安全写法**：
      - Java 8 标准库：`Math.floorMod(key.hashCode(), shardCount)`（对任意 `shardCount > 0` 恒返回 `[0, shardCount - 1]`）；
      - 位掩码写法：`(key.hashCode() & 0x7fffffff) % shardCount`（如果 `shardCount` 是 2 的幂如 32，甚至可以直接 `key.hashCode() & (shardCount - 1)`，无符号取低位且无需取模）。

### 追问 2：如果账单中出现严重「数据倾斜」（比如某单个分片因为脏数据或哈希碰撞占了 50% 行数），导致该分片依然 OOM 怎么办？

??? success "参考回答要点"
    - **监控分片体积**：分片写入完成后，在加载比对前先检查每个分片文件大小（`Files.size(shardPath)`）。
    - **二次递归哈希 / 加盐分片**：如果某分片大小超过安全阈值（如 > 5MB），对该分片换用**不同哈希种子（Salted Hash，如 Murmur3 / SHA-256 前 4 字节）**做二次分片；
    - **异常重复 Key 隔离**：如果倾斜是由大量相同 Key（如空订单号 `""` 或脏数据 `"NULL"`）导致，二次哈希无法打散，必须在分片前先做合法性过滤，将非法/空订单号直接路由到独立的异常账单流（Dead Letter File）单独处理。

### 追问 3：「外部哈希分片」和「外部归并排序（External Merge Sort）」做大文件对账各有什么优缺点？

??? success "参考回答要点"
    | 维度 | 外部哈希分片（Hash Partitioning） | 外部归并排序（External Merge Sort） |
    |---|---|---|
    | **核心思路** | 按 Key 哈希拆成 K 个互不相交的小桶，逐桶进内存 HashMap 核对 | 切块内存快排写盘，再多路归并后双指针顺序比对 |
    | **磁盘 IO** | 固定 **2 趟**（1 趟写分片 + 1 趟读分片） | 至少 **2 趟**（分块排序写盘 + 多路归并读盘） |
    | **实现复杂度** | 极简，代码量小，面试 40 分钟内最稳妥 | 需维护优先队列（最小堆）多路归并，细节更多 |
    | **数据倾斜敏感度** | 较敏感（热点/哈希冲突可能撑爆单桶） | **免疫数据倾斜**，且输出结果天然按 `orderId` 有序 |

### 追问 4：Webhook 派发器使用 `CallerRunsPolicy` 时，如果下游 Webhook 彻底超时（挂死 30 秒），会不会把主对账线程也拖死？生产中怎么权衡？

??? success "参考回答要点"
    - **会！** `CallerRunsPolicy` 的本质是「队列满后由提交任务的调用线程亲自同步执行」，它能完美保护内存不 OOM，但如果下游响应极慢且没有严格 HTTP 超时限制，调用线程（对账主线程）就会被拉长甚至卡死。
    - **生产级改进组合**：
      1. **强制下游单次 HTTP 超时**（连接超时 2s + 读超时 3s），避免线程无限挂死；
      2. **本地持久化 / 削峰解耦**：对账差异不是纯内存直发 HTTP，而是先批量写入数据库差异表或 Kafka / RocketMQ（Transactional Outbox），再由独立消费者按限速与指数退避重试推送 Webhook；
      3. **有界等待**：若必须在进程内解耦，可结合 `Semaphore` / `queue.offer(task, timeout, unit)` 控制最大阻塞时间，超时则落盘补偿文件而非无限阻塞主流程。

---

> 下一讲：[第 6 讲 · 需求演进与高可用聚合网关（3–5 年进阶）](06-resilient-gateway.md)
