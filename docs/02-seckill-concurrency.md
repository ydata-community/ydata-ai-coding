# 第 2 讲 · 高并发秒杀扣减与事务锁陷阱

---

## 1. 本讲目标 & 面试定位

| 项目 | 说明 |
|---|---|
| **题型分类** | 高并发数据一致性（社招 1–5 年必考王牌题，最能一刀切分“CRUD 选手”与“高并发后端”） |
| **建议限时** | 45–60 分钟 |
| **考察核心** | `@Transactional` 与锁的生命周期时序、原子扣减 SQL vs 悲观/乐观锁、限购与请求幂等、单机到分布式架构演进 |
| **代码模块** | `java/lab02-seckill-concurrency` |
| **核心类** | `SeckillService`、`SeckillResult`、`SeckillStatus`、`StarterSeckillService`、`SolutionSeckillService` |
| **测试套件** | `SeckillPublicTest`（公开单线程测试）、`SeckillAcceptanceTest`（高并发防超卖/限购/幂等压测） |

!!! danger "Java 社招 AI Coding 头号翻车点"
    如果你让 AI 写一个“线程安全的 Spring 事务扣库存方法”，**超过 70% 的概率** AI 会在 `@Transactional` 方法上直接加 `synchronized`（或 `ReentrantLock`）。单线程全绿、低并发偶发、高并发 100% 超卖——这就是本讲要彻底讲透的经典杀手坑。

---

## 2. 题目说明（投屏给学生看）

### 业务背景

实现限时秒杀核心扣减接口 `SeckillService.seckill(String requestId, String userId, String skuId)`，在高并发抢购场景下完成“幂等校验 → 限购校验 → 扣减库存 → 生成秒杀订单”闭环。

核心数据表与返回状态：

- 表结构：`sku_stock(sku_id, available)`、`seckill_orders(id, request_id, user_id, sku_id, created_at)`、`seckill_idempotency(request_id PK, order_id)`、`seckill_user_quota(user_id, sku_id, PK(user_id, sku_id))`。
- 返回枚举 `SeckillStatus`：`SUCCESS`、`SOLD_OUT`、`DUPLICATE_REQUEST`、`USER_LIMIT_EXCEEDED`。

### 明确需求

1. **严禁超卖**：SKU 初始库存为 `N`，无论多少并发线程同时抢购，最终成功扣减的总件数不得超过 `N`，数据库 `available` 永远 `>= 0`。
2. **一人限购一单**：同一个 `(userId, skuId)` 最多只能成功抢购 1 单；同一用户瞬间发起 20 个不同 `requestId` 的并发请求，也只能有 1 次 `SUCCESS`，其余返回 `USER_LIMIT_EXCEEDED`。
3. **请求级幂等**：同一个 `requestId` 并发重放或超时重试时，只能扣减一次库存、生成一条订单；重复请求返回 `DUPLICATE_REQUEST` 并携带已生成的 `orderId`。
4. **库存扣减与建单严格守恒**：`初始库存 - 剩余库存 == 成功订单总数`，不可出现“库存扣了但没订单（少卖）”或“有订单但库存没扣（超卖）”。

### 面试官故意留白点（等你主动追问）

!!! warning "动手前应该向面试官确认的 3 个问题"
    1. 本题验收环境是**单机单库**还是需要考虑**多实例集群**？（即使单机，也建议优先采用天然兼容集群的数据库原子条件更新方案）
    2. 同一用户携带**相同 `requestId`** 并发重放时，应返回 `DUPLICATE_REQUEST` 还是 `USER_LIMIT_EXCEEDED`？（必须优先识别 `requestId` 幂等！）
    3. 当用户因超限购被拒时，是否允许出现“库存先扣了但回滚漏掉”导致的少卖？

---

## 3. 现场翻车演示（Starter 复现）

`StarterSeckillService` 复刻了 AI 最典型的“看似加了锁、实则处处漏风”的实现。

先跑公开单测：

```bash
cd java
mvn test -pl lab02-seckill-concurrency -Dtest=SeckillPublicTest -Dlab.mode=starter
```

> **现象**：`SeckillPublicTest` **全绿**！顺序下单、库存扣到 0 后返回 `SOLD_OUT`、顺序重复下单拦截全部通过。

接着运行高并发验收测试（使用 `CountDownLatch` 瞬间拉起并发线程撞击库存、限购和幂等）：

```bash
mvn test -pl lab02-seckill-concurrency -Dlab.mode=starter
```

> **现象**：`SeckillAcceptanceTest` **全面爆红**，同时复现三大并发事故：
>
> 1. **超卖**：初始库存有限，并发抢购后最终发出超过库存数量的成功订单（或剩余库存与订单数不守恒）。
> 2. **限购击穿**：同一个 `userId` 并发发起多笔请求，抢到了 2 单以上。
> 3. **幂等击穿**：同一个 `requestId` 并发到达，重复扣减了多次库存。

---

## 4. 三大 Java 专属暗坑拆解

> 课堂投屏先抛出疑问：“`StarterSeckillService` 明明加了 `synchronized`，为什么并发还是会超卖？” 等学员思考后再点击展开。

??? danger "暗坑 1（头号杀手）：@Transactional 与 synchronized 叠在同一方法，锁在事务提交前释放！"
    **典型 AI 翻车代码形态：**

    ```java
    @Transactional
    public synchronized SeckillResult seckill(String requestId, String userId, String skuId) {
        // 1. 查询 sku_stock.available
        // 2. 校验 available > 0
        // 3. 更新库存并写入 seckill_orders
    } // <--- synchronized 锁在这里释放！但此时外层 Spring 事务代理还没有 commit！
    ```

    **根因时序图（一眼看透为什么加了锁还超卖）：**

    Spring AOP 为 `SeckillService` 生成的代理逻辑结构等价于：

    ```text
    Proxy.seckill():
        beginTransaction()          // 1. 先开事务
        try:
            target.seckill()        // 2. 进入 synchronized -> 改数据 -> 退出 synchronized (锁释放!)
            commitTransaction()     // 3. 后提交事务! (致命窗口在此)
        catch:
            rollbackTransaction()
    ```

    ```mermaid
    sequenceDiagram
        participant A as 线程 A
        participant B as 线程 B
        participant L as JVM synchronized 锁
        participant DB as 数据库 (available = 1)

        A->>DB: AOP 代理开启事务 TxA
        A->>L: 获取锁成功
        A->>DB: SELECT available (读到 1)
        A->>DB: UPDATE available = 0 (未提交!)
        A->>L: 方法结束, 释放 synchronized 锁!
        Note over A,DB: 致命窗口: 锁已释放, TxA 尚未 commit!
        B->>DB: AOP 代理开启事务 TxB
        B->>L: 立刻抢到锁
        B->>DB: SELECT available (读到旧值 1!)
        A->>DB: TxA 此时才执行 COMMIT
        B->>DB: 校验 1 > 0 通过 -> UPDATE 并新建第 2 张订单!
        B->>DB: TxB COMMIT (超卖发生!)
    ```

    **核心结论**：**锁的生命周期必须严格大于事务的生命周期**；更进一步，在多实例部署下，JVM 级 `synchronized` 本身也只能锁住单台机器，**永远不要指望在 `@Transactional` 方法上加 `synchronized` 解决并发扣减！**

??? danger "暗坑 2：select -> check -> update 非原子三步扣减"
    **典型 AI 翻车代码形态：**

    ```java
    int available = jdbcTemplate.queryForObject(
            "SELECT available FROM sku_stock WHERE sku_id = ?", Integer.class, skuId);
    if (available <= 0) {
        return SeckillResult.soldOut();
    }
    jdbcTemplate.update("UPDATE sku_stock SET available = ? WHERE sku_id = ?", available - 1, skuId);
    ```

    **根因拆解：**

    - 这是典型的 **Read-Modify-Write（读-改-写）竞态**。多个事务并发执行普通 `SELECT`（快照读）时，彼此都读到 `available = 1`，内存中各自算成 `0` 后写回，最终发出了多张订单却只扣了 1 次库存。
    - 哪怕数据库隔离级别是 MySQL `REPEATABLE READ`，普通 `SELECT` 读的仍是 MVCC 快照，**不加行锁**，无法防超卖。

    **正确修复手段（单库最稳、天然支持多实例集群）：**

    改用 **数据库单条原子条件更新（当前读 + 行锁）**：

    ```sql
    UPDATE sku_stock
       SET available = available - 1
     WHERE sku_id = ?
       AND available > 0
    ```

    - InnoDB/H2 执行 `UPDATE` 时会对命中的记录行加排他锁（X 锁）并读取最新已提交版本（当前读）。
    - 代码只看返回值 `int updatedRows`：`updatedRows == 1` 才说明真正抢占到了库存；`updatedRows == 0` 直接说明库存不足，返回 `SOLD_OUT`。
    - **无需 JVM 锁，多台应用服务器并发打同一个库也绝对不会超卖！**

??? danger "暗坑 3：并发重复 requestId 与同 userId 限购绕过"
    **典型 AI 翻车表现：**

    ```java
    if (countByRequestId(requestId) > 0) { return SeckillResult.duplicate(...); }
    if (countByUserAndSku(userId, skuId) > 0) { return SeckillResult.userLimitExceeded(); }
    ```

    **根因拆解：**

    - 应用层先 `SELECT COUNT(*)` 判重同样存在并发时间窗：同一用户 20 个并发请求同时读到 `0`，就会并发进入扣库存与建单流程。
    - 若把“扣库存”写在前面，而后面的唯一约束插入失败却未回滚整个事务，还会造成「库存扣了但无订单」的少卖事故！

    **正确修复手段：**

    1. **双唯一约束硬兜底**：
       - 限购主键表：`seckill_user_quota(user_id, sku_id, PRIMARY KEY (user_id, sku_id))`
       - 幂等主键表：`seckill_idempotency(request_id PRIMARY KEY, order_id)`
    2. **单事务原子绑定**：在同一 `@Transactional(rollbackFor = Exception.class)` 事务内依次完成「占用户限购配额 → 原子条件扣库存 `WHERE sku_id = ? AND available > 0` → 插入订单 → 写幂等表」（若库存不足返回 0 行，显式触发回滚释放已占配额，保证不占空名额！）。
    3. **事务外捕获 `DuplicateKeyException`**：先按 `requestId` 查 `seckill_idempotency`（命中返回 `DUPLICATE_REQUEST` + 原 `orderId`），否则说明是同一用户不同 `requestId` 并发撞击限购，返回 `USER_LIMIT_EXCEEDED`。

---

## 5. AI 协作四步解题实战

### Step 1 & Step 2：先钉死并发复现测试，再约束 AI 生成

=== "翻车 Prompt（一把梭）"

    ```text
    StarterSeckillService 高并发下会超卖，请帮我加锁修好，确保多线程下库存不超卖且一人限购一单。
    ```

    **隐患**：你让 AI “加锁”，它十有八九给你换个 `ReentrantLock` 甚至在入口加全局 `synchronized`——把所有 SKU 串行化拖垮吞吐量，而且换到多机集群照样挂。

=== "Tech Lead Prompt（规约先行）"

    ```text
    请实现 SolutionSeckillService，解决 StarterSeckillService 中的并发超卖、限购击穿与幂等失效问题。

    【硬性技术规约】
    1. 严禁使用 synchronized / ReentrantLock 做应用层串行化加锁。
    2. 库存扣减必须使用单条原子 SQL：
       UPDATE sku_stock SET available = available - 1 WHERE sku_id = ? AND available > 0
       根据受影响行数 == 1 判断扣减成功；若为 0 则必须回滚事务并返回 SOLD_OUT（不能残留限购占位）。
    3. 利用 seckill_idempotency(request_id PK) 和 seckill_user_quota(user_id, sku_id PK)
       作为并发幂等和限购的数据库最终防线。
    4. 将事务逻辑放在独立事务边界（如 TransactionTemplate 或独立 TxHelper Bean），
       在事务边界之外捕获 DuplicateKeyException：优先按 requestId 回查返回 DUPLICATE_REQUEST，
       未命中则返回 USER_LIMIT_EXCEEDED。
    5. 保证“初始库存 - 剩余库存 == 订单总数”，严禁超卖与少卖。
    ```

### Step 3 & Step 4：AI 生成后必须亲自核对的 4 个细节

- [ ] 如果先插了 `seckill_user_quota` 占位，随后发现 `UPDATE sku_stock` 返回 0（已售罄），是否显式回滚了该事务（否则售罄用户会被误记为“已抢到过”）？
- [ ] 当 `DuplicateKeyException` 发生时，是否位于**事务边界外**捕获？事务内已执行的扣库存是否完整回滚？
- [ ] `requestId` 并发重放时，第二个线程是否先查 `seckill_idempotency` 返回 `DUPLICATE_REQUEST`（带原 `orderId`），而不是误报 `USER_LIMIT_EXCEEDED`？
- [ ] 并发测试是否用 `CountDownLatch` 对齐所有线程起跑线，确保真正瞬时并发撞击？

---

## 6. 验收参考实现（Solution 验证）

运行参考实现，验证公开测试与高并发验收压测 100% 全绿：

```bash
cd java
mvn test -pl lab02-seckill-concurrency -Dlab.mode=solution
```

??? example "SolutionSeckillService 核心设计亮点（点击展开）"
    1. **原子条件扣减 SQL**：完全消除 `select -> check -> update` 竞态，也彻底摆脱了 `@Transactional + synchronized` 的锁提前释放死坑。
    ```java
    int updated = jdbcTemplate.update(
            "UPDATE sku_stock SET available = available - 1 WHERE sku_id = ? AND available > 0",
            skuId
    );
    if (updated == 0) {
        status.setRollbackOnly();
        return SeckillResult.soldOut();
    }
    ```
    2. **事务边界外处理并发唯一约束冲突**：
       - 外层先查 `seckill_idempotency`，命中直接返回 `SeckillResult.duplicate(orderId)`，避免无谓写库；
       - 事务内依次完成限购表占位、原子扣库存、写订单、写幂等表，全部原子成功或原子回滚；
       - 外层捕获 `DuplicateKeyException` 后，先查 `seckill_idempotency` 判定重复请求，未命中则判定 `SeckillResult.userLimitExceeded()`。
    3. **严格守恒**：`扣减成功数 == countOrders(skuId) == 初始库存 - getAvailableStock(skuId)`，零超卖、零少卖。

---

## 7. 面试官高频连环追问（1–5 年社招必考）

### Q1：如果把 `synchronized` 挪到 `@Transactional` 外层（如调用方），单机是不是就不超卖了？为什么线上还是不推荐？

??? success "参考回答要点（点击展开）"
    - **单机确实能修掉锁提前释放问题**，因为外层释放锁时内层代理已经完成了事务提交。
    - **但线上不推荐，有 3 个硬伤**：
      1. **无法水平扩展**：JVM 锁只在单进程有效，生产至少 2 个实例部署，多机并发照样超卖。
      2. **吞吐量退化**：粗粒度方法锁会把不同 `skuId` 全部串行化（即使按 `skuId` 做分段锁，也要小心锁对象池内存泄漏与 GC 回收问题）。
      3. **数据库原子更新更简单可靠**：一行 `WHERE sku_id = ? AND available > 0` 利用数据库行锁天然按商品维度并发，且自带多机一致性。

### Q2：MySQL 默认 `REPEATABLE READ` 隔离级别下，为什么 `UPDATE sku_stock SET available = available - 1 WHERE sku_id = ? AND available > 0` 不会读到旧快照？

??? success "参考回答要点（点击展开）"
    - InnoDB 将读分为两类：
      - **快照读（Snapshot Read）**：普通 `SELECT`，读 MVCC Undo Log 快照版本，不加锁。
      - **当前读（Current Read）**：`UPDATE`、`DELETE`、`SELECT ... FOR UPDATE`，永远读取**最新已提交版本**并对命中记录加排他行锁（X 锁）。
    - 因此当事务 A 正在 `UPDATE` 同一条 `sku_id` 记录时，事务 B 的 `UPDATE` 会阻塞等待行锁；A 提交后 B 读到 A 提交后的最新 `available`，若已为 0 则条件 `available > 0` 不满足，返回受影响行数为 0，杜绝超卖。

### Q3：【3–5 年必考】从单机 DB 原子扣减，如何演进到 10 万 QPS 的高并发秒杀系统？

??? success "参考回答要点（点击展开）"
    单库热行更新在 MySQL 下的瓶颈大约在几百到几千 TPS（同一行 X 锁串行争抢）。高并发场景演进路线如下：

    ```mermaid
    flowchart LR
        U["高并发请求"] --> G["网关限流与防刷"]
        G --> R["Redis Lua 原子预扣减与限购"]
        R -->|"扣减成功"| MQ["消息队列异步削峰"]
        R -->|"售罄或已限购"| F["快速失败返回"]
        MQ --> W["消费者异步建单"]
        W --> DB["DB 唯一约束兜底与真实扣库存"]
    ```

    **核心演进 4 步：**
    1. **前端与网关层削峰**：按钮置灰、答题/验证码、令牌桶限流，拦掉 90% 无效流量。
    2. **Redis + Lua 脚本原子预扣减**：将 SKU 库存预热到 Redis，单条 Lua 脚本原子完成「检查 `requestId` 幂等 + 检查 `userId` 是否在已购 Set + 判断库存并 `DECR`」，抗住 10 万级 QPS。
    3. **MQ 异步削峰建单**：Lua 预扣成功后只发一条创建订单消息并立刻返回“排队中”，消费端按数据库承受能力匀速落库。
    4. **DB 最终兜底 + 对账补偿**：数据库依然保留 `WHERE available > 0` 与 `seckill_user_quota` / `seckill_idempotency` 唯一约束防止消息重复消费或缓存故障导致超卖；如果热 SKU 单行更新仍成瓶颈，可对库存做**分段桶分片（Stock Sharding，如拆成 10 个子库存行）**分散行锁竞争。

### Q4：Redis Lua 预扣成功了，但发 MQ 失败或消费者处理失败了，库存怎么不丢？

??? success "参考回答要点（点击展开）"
    - **发 MQ 失败**：捕获异常并执行 Redis 库存回补脚本（需带 `requestId` 幂等防重复回补）；更严谨的做法可采用 RocketMQ 事务消息或本地消息表 + 定时扫表补偿。
    - **消费者超时/重复投递**：消费端依靠 `seckill_idempotency(request_id PK)` 实现幂等，确保重复消息不会重复扣减数据库库存。
    - **终极防线（异步对账）**：定时任务对比「Redis 已扣库存 + 消费中队列」与「DB 已落库订单数」，对超过 TTL 未落库的预占单执行自动回滚释放库存。

---

下一讲，我们从“从零写新代码”切换到社招同样高频、甚至更考验实战经验的题型：**[第 3 讲 · 存量异步服务排障（死锁、连接池耗尽与串号）](03-async-bug-triage.md)**。
