# 第 1 讲 · 状态机建模、事务边界与幂等接口

---

## 1. 本讲目标 & 面试定位

| 项目 | 说明 |
|---|---|
| **题型分类** | 0→1 业务接口建模（社招 1–3 年最常见第一题，3–5 年常作为前半场热身） |
| **建议限时** | 45–60 分钟（含测试验收与追问） |
| **考察核心** | 显式状态机建模、Spring 声明式事务边界与回滚语义、并发 `Idempotency-Key` 幂等控制 |
| **代码模块** | `java/lab01-order-state-machine` |
| **核心类** | `OrderService`、`OrderController`、`OrderStatus`、`OrderAction`、`StarterOrderService`、`SolutionOrderService`、`OrderStateMachine`、`OrderTxHelper` |
| **测试套件** | `OrderStateMachinePublicTest`（公开基础测试）、`OrderStateMachineAcceptanceTest`（隐藏验收测试） |

!!! note "为什么这道题必考？"
    这道题表面上是“写一个工单创建与状态流转 CRUD”，但几乎所有候选用 AI 5 分钟写完后，都会在**事务代理失效、受检异常不回滚、状态跃迁漏洞、并发重复建单**四个点上连环翻车。

---

## 2. 题目说明（投屏给学生看）

### 业务背景

实现一个运维/审批工单（`WorkOrder`）核心服务 `OrderService` 及 HTTP 入口 `OrderController`（`/api/orders`），支持：

1. **幂等创建工单**（`POST /api/orders`，Header 携带 `Idempotency-Key`）：落库 `work_orders`，同时写入一条 `order_audit_logs` 审计记录；若审计校验不通过（例如标题命中敏感规则 `FAIL_AUDIT`），会抛出受检异常 `OrderAuditException`。
2. **状态流转**（`POST /api/orders/{id}/transition`）：根据当前状态 `OrderStatus` 和触发动作 `OrderAction` 推进工单状态并追加审计日志，拒绝任何非法状态跃迁。

### 状态机定义

```mermaid
stateDiagram-v2
    [*] --> CREATED: 创建工单
    CREATED --> APPROVED: APPROVE
    CREATED --> REJECTED: REJECT
    CREATED --> CANCELLED: CANCEL
    APPROVED --> PROCESSING: START
    APPROVED --> CANCELLED: CANCEL
    PROCESSING --> COMPLETED: COMPLETE
    COMPLETED --> [*]
    CANCELLED --> [*]
    REJECTED --> [*]
```

### 明确需求

- 合法状态转换严格限定为上图 6 条边，终态为 `COMPLETED`、`CANCELLED`、`REJECTED`；任何未定义的转换（如 `COMPLETED -> CANCELLED`、`CREATED -> COMPLETED`）必须抛出 `IllegalStateTransitionException` 并保持原状态不变。
- 创建工单与写入审计日志必须保证**原子性**：审计失败抛出受检异常 `OrderAuditException` 时，工单记录与幂等占位必须一并回滚，绝不允许出现“工单已落库但审计缺失”的脏数据。
- 相同 `Idempotency-Key` 的重复请求（包括高并发同时到达）必须保证**只创建一张工单**，并返回同一张 `WorkOrder`。

### 面试官故意留白点（等你主动追问）

!!! warning "动手前应该向面试官确认的 3 个问题"
    1. 并发传入相同 `Idempotency-Key` 时，后到达的请求是**返回已创建的原工单**，还是直接抛冲突错误？
    2. 审计失败导致回滚后，相同的 `Idempotency-Key` 修正参数后再次重试，是否允许重新创建成功？
    3. 两个并发请求同时对 `APPROVED` 工单执行 `START` 和 `CANCEL`，如何保证状态不被覆盖？

---

## 3. 现场翻车演示（Starter 复现）

`StarterOrderService` 完整还原了“把题目直接丢给 AI 一把梭”产出的典型初版代码。

先运行公开基础测试，看看为什么候选人会误以为“已经写完了”：

```bash
cd java
mvn test -pl lab01-order-state-machine -Dtest=OrderStateMachinePublicTest -Dlab.mode=starter
```

> **现象**：`OrderStateMachinePublicTest` **全绿**！正常创建、正常按顺序审批并完成流转全部通过。

接着运行包含隐藏验收用例的全量测试：

```bash
mvn test -pl lab01-order-state-machine -Dlab.mode=starter
```

> **现象**：`OrderStateMachineAcceptanceTest` **连环标红**，精准暴露 3 类线上级事故：
>
> 1. 审计抛出 `OrderAuditException` 后，`work_orders` 表里依然残留下了一张未回滚的脏工单。
> 2. 对 `COMPLETED` 工单执行 `CANCEL`、或对 `CREATED` 工单直接执行 `COMPLETE`，居然没有抛出 `IllegalStateTransitionException`。
> 3. 并发线程携带同一个 `Idempotency-Key` 同时下单，数据库生成了多张重复工单。

---

## 4. 三大 Java 专属暗坑拆解

> 课堂投屏时先让学员看报错和 `StarterOrderService` 源码猜原因，再逐个点击展开。

??? danger "暗坑 1：@Transactional 同类自调用失效 + 受检异常 OrderAuditException 默认不回滚"
    **典型 AI 翻车代码形态（`StarterOrderService`）：**

    ```java
    @Override
    public WorkOrder createOrder(String idempotencyKey, String title, String applicant)
            throws OrderAuditException {
        // 1. 幂等检查 ...
        // 2. 直接调用本类带 @Transactional 的方法 -> 致命问题 A！
        return this.saveOrderAndAudit(idempotencyKey, title, applicant);
    }

    @Transactional // 致命问题 B：默认只回滚 RuntimeException 和 Error！
    public WorkOrder saveOrderAndAudit(String idempotencyKey, String title, String applicant)
            throws OrderAuditException {
        jdbcTemplate.update("INSERT INTO work_orders ...", ...);
        if (title != null && title.contains("FAIL_AUDIT")) {
            throw new OrderAuditException("Audit check rejected order: " + title);
        }
        jdbcTemplate.update("INSERT INTO order_audit_logs ...", ...);
        return ...;
    }
    ```

    **根因拆解（双重叠加坑）：**

    1. **Spring AOP 代理自调用绕过**：Spring 声明式事务基于动态代理实现。只有**外部 Bean 通过代理对象**调用 `@Transactional` 方法时，`TransactionInterceptor` 才会开启事务；类内部 `this.saveOrderAndAudit(...)` 直接调用目标对象自身，代理完全不生效。
    2. **受检异常默认不回滚**：即便把 `@Transactional` 移到外部代理方法上，Spring 默认规则只对 `RuntimeException` 和 `Error` 回滚，遇到继承自 `Exception` 的受检异常 `OrderAuditException` 会**直接提交事务**！

    ```mermaid
    sequenceDiagram
        participant C as OrderController
        participant P as Spring AOP 代理
        participant T as StarterOrderService 目标对象
        participant DB as 数据库

        C->>P: createOrder() [无 @Transactional]
        P->>T: 直接转发 createOrder()
        T->>T: this.saveOrderAndAudit() [绕过代理!]
        Note over T: TransactionInterceptor 未触发
        T->>DB: INSERT INTO work_orders [自动提交!]
        T-->>T: 抛出 OrderAuditException
        Note over DB: 脏工单永久残留, 无法回滚
    ```

    **正确修复手段：**

    - 拆分独立的事务 Bean（如 `OrderTxHelper`）或使用编程式 `TransactionTemplate`，确保事务方法永远经由代理或显式事务模板执行。
    - 显式声明 `@Transactional(rollbackFor = Exception.class)`。

??? danger "暗坑 2：零散 if-else 校验状态，放行非法跃迁"
    **典型 AI 翻车代码形态（`StarterOrderService`）：**

    ```java
    } else if (action == OrderAction.COMPLETE) {
        // 忘记校验 current == OrderStatus.PROCESSING -> CREATED 直接跳到 COMPLETED！
        target = OrderStatus.COMPLETED;
    } else if (action == OrderAction.CANCEL) {
        // 忘记拒绝 COMPLETED -> 已完结工单居然能被取消！
        if (current == OrderStatus.REJECTED || current == OrderStatus.CANCELLED) {
            throw new IllegalStateTransitionException(current, action);
        }
        target = OrderStatus.CANCELLED;
    }
    ```

    **根因拆解：**

    规则散落在分支语句里，**合法边没有单一事实来源（Single Source of Truth）**，状态一多必然出现组合遗漏。

    **正确修复手段：**

    抽象独立的表驱动状态机 `OrderStateMachine`，用不可变 `EnumMap<OrderStatus, Map<OrderAction, OrderStatus>>` 声明白名单：

    - 查表命中才返回目标状态；未命中（包括所有终态 `COMPLETED`、`CANCELLED`、`REJECTED`）一律抛出 `IllegalStateTransitionException`。
    - 整个状态机的 6 条合法边集中在一处声明，肉眼 3 秒即可核对完所有边界。

??? danger "暗坑 3：Idempotency-Key 先查再插（Check-Then-Act）并发产生重复单"
    **典型 AI 翻车代码形态（`StarterOrderService`）：**

    ```java
    List<String> existingIds = jdbcTemplate.queryForList(
            "SELECT id FROM work_orders WHERE idempotency_key = ?", String.class, idempotencyKey);
    if (!existingIds.isEmpty()) {
        return getOrder(existingIds.get(0));
    }
    // 并发窗口：多个线程同时通过判空检查，随后各自 INSERT 一条重复工单！
    return this.saveOrderAndAudit(idempotencyKey, title, applicant);
    ```

    **根因拆解：**

    应用层「先 `SELECT` 判空，再 `INSERT`」不是原子操作。当客户端超时重试或双击导致并发请求同时到达时，都会读到“不存在”，最终在数据库中写出多张重复工单。

    **正确修复手段：**

    1. **数据库主键/唯一索引硬兜底**：在独立幂等表 `idempotency_records(idempotency_key PRIMARY KEY, order_id)` 上原子占位，与 `INSERT INTO work_orders` 放在同一事务内。
    2. **事务外捕获 `DuplicateKeyException` 回查**：并发冲突方在事务边界外捕获 `DuplicateKeyException`，再回查 `idempotency_records` 返回首次创建的 `WorkOrder`。
    3. **失败可重试**：因为审计失败时整个事务回滚，`idempotency_records` 里的占位记录也会同步回滚，后续用同一 Key 重试可正常建单。

---

## 5. AI 协作四步解题实战

### Step 1 & Step 2：规约先行 + 失败测试锁死边界

动手让 AI 改代码前，先把 3 条核心不变量写成 Prompt，对比两种提问方式：

=== "翻车 Prompt（一把梭）"

    ```text
    OrderStateMachineAcceptanceTest 跑不过了，帮我修一下 StarterOrderService，让测试全绿。
    ```

    **隐患**：不给根因分析和约束，AI 往往为了凑测试通过写出临时补丁（比如加个 `synchronized` 糊弄并发幂等，却不用数据库唯一约束，或者把受检异常吞掉改成返回 null）。

=== "Tech Lead Prompt（规约先行）"

    ```text
    请基于 java/lab01-order-state-machine 重构实现 SolutionOrderService，严格遵守以下规约：

    1. 状态机：新增 OrderStateMachine，用不可变 EnumMap<OrderStatus, Map<OrderAction, OrderStatus>> 维护白名单：
       CREATED+APPROVE->APPROVED, CREATED+REJECT->REJECTED, CREATED+CANCEL->CANCELLED,
       APPROVED+START->PROCESSING, APPROVED+CANCEL->CANCELLED, PROCESSING+COMPLETE->COMPLETED。
       其余任意组合均抛出 IllegalStateTransitionException，严禁写零散 if-else。
    2. 事务边界：将事务方法拆分到独立 Bean（OrderTxHelper），彻底杜绝同类 this 自调用；
       所有写事务显式声明 @Transactional(rollbackFor = Exception.class)，确保受检异常 OrderAuditException 完整回滚。
    3. 并发幂等：在事务内先向 idempotency_records(idempotency_key PK) 原子占位再插工单与审计；
       外层 SolutionOrderService 捕获 DuplicateKeyException 后回查并返回已存在的原工单。
    4. 状态流转防并发覆盖：使用 SELECT ... FOR UPDATE 锁定工单行并配合条件更新 WHERE id = ? AND status = ?。

    请先确认类职责划分与 SQL 顺序，再输出代码。
    ```

### Step 3 & Step 4：AI 生成后的 4 项必审清单

- [ ] `@Transactional(rollbackFor = Exception.class)` 是否放在独立 Bean `OrderTxHelper` 上（而非同类自调用）？
- [ ] `catch (DuplicateKeyException)` 是否位于**事务边界之外**？（在事务内吞掉数据库唯一键冲突异常会导致 `UnexpectedRollbackException`！）
- [ ] `OrderStateMachine` 转移表是否严格只有 6 条合法边，且 `COMPLETED`、`CANCELLED`、`REJECTED` 均映射为空表？
- [ ] 状态流转是否同时写了 `order_audit_logs` 审计记录，且在并发流转下有行锁或条件更新保护？

---

## 6. 验收参考实现（Solution 验证）

运行参考实现，验证 `OrderStateMachinePublicTest` 与 `OrderStateMachineAcceptanceTest` 100% 全绿：

```bash
cd java
mvn test -pl lab01-order-state-machine -Dlab.mode=solution
```

??? example "SolutionOrderService + OrderTxHelper + OrderStateMachine 核心代码亮点（点击展开）"
    1. **表驱动状态机（`OrderStateMachine`）**：白名单枚举表一处维护，杜绝遗漏终态或跨态校验。
    ```java
    public static OrderStatus nextStatus(OrderStatus fromStatus, OrderAction action) {
        if (fromStatus == null || action == null) {
            throw new IllegalStateTransitionException(fromStatus, action);
        }
        Map<OrderAction, OrderStatus> allowed = TRANSITIONS.get(fromStatus);
        if (allowed == null || !allowed.containsKey(action)) {
            throw new IllegalStateTransitionException(fromStatus, action);
        }
        return allowed.get(action);
    }
    ```
    2. **独立事务 Bean（`OrderTxHelper`）**：对外暴露 `@Transactional(rollbackFor = Exception.class)`，确保 AOP 代理生效且 `OrderAuditException` 触发全量回滚（连带 `idempotency_records` 一起回滚）。
    3. **事务外幂等冲突回查（`SolutionOrderService`）**：
    ```java
    try {
        return txHelper.createInTransaction(normalizedKey, title, applicant);
    } catch (DuplicateKeyException ex) {
        if (normalizedKey != null) {
            WorkOrder existing = findByIdempotencyKey(normalizedKey);
            if (existing != null) {
                return existing;
            }
        }
        throw ex;
    }
    ```

---

## 7. 面试官高频连环追问（1–5 年社招必考）

### Q1：Spring `@Transactional` 失效有哪些典型场景？除了拆 Bean（`OrderTxHelper`），同类调用还有什么解法？

??? success "参考回答要点（点击展开）"
    **常见失效场景（背熟 5 个打全场）：**
    1. **同类内部自调用**（`this.method()` 绕过代理对象）。
    2. **方法非 `public`**（JDK/CGLIB 代理与 `AbstractFallbackTransactionAttributeSource` 默认忽略非 `public` 方法）。
    3. **抛出受检异常但未配置 `rollbackFor`**（默认只回滚 `RuntimeException` / `Error`）。
    4. **异常在方法内被 `try-catch` 吞掉未重新抛出**（拦截器感知不到异常，照常提交）。
    5. **数据库引擎不支持事务**（如 MySQL MyISAM）或对象由 `new` 创建未被 Spring 托管。

    **同类调用的 3 种工程解法与取舍：**
    - **推荐 1：拆分独立事务 Helper Bean（如 `OrderTxHelper`）**，职责清晰，无框架魔法。
    - **推荐 2：使用编程式 `TransactionTemplate`**，细粒度界定事务范围，无代理坑，还能精准把远程调用挡在事务外（3–5 年面试官非常看重）。
    - **慎用 3：`AopContext.currentProxy()` 或自我注入 `@Lazy`**，强依赖代理配置或引入循环依赖，可维护性差。

### Q2：为什么在 `@Transactional` 方法内部 `try-catch` 捕获 `DuplicateKeyException` 再继续查库往往会报错？

??? success "参考回答要点（点击展开）"
    - 当数据库抛出唯一索引冲突异常时，底层数据库/事务管理器往往已将当前事务标记为 **`rollback-only`**（在 PostgreSQL 中更是直接将事务置为 aborted 状态，后续任何 SQL 都会报错）。
    - 即使方法内部 `catch` 住了异常，事务退出尝试提交时 Spring 仍会抛出 `UnexpectedRollbackException`。
    - **正确做法**：将 `catch (DuplicateKeyException)` 与回查原单逻辑放在**事务边界之外**（即 `SolutionOrderService` 调用 `OrderTxHelper` 的外层）。

### Q3：如果客户端传了相同的 `Idempotency-Key`，但请求体里的 `title` / `applicant` 和第一次完全不同，怎么办？

??? success "参考回答要点（点击展开）"
    - 这是大厂非常爱追问的 **幂等请求体指纹校验**。
    - 在 `idempotency_records` 表中额外持久化 `request_hash = SHA-256(title + applicant + bizPayload)`。
    - 命中相同 `Idempotency-Key` 时比对 `request_hash`：
      - 一致 → 幂等返回首次结果；
      - 不一致 → 返回 **HTTP 409 Conflict / 422**，拒绝执行并告警，防止客户端错误复用 Key 导致静默数据错乱。

### Q4：如果两个请求同时对同一张 `APPROVED` 工单分别发起 `START` 和 `CANCEL`，如何保证状态机不被并发写坏？

??? success "参考回答要点（点击展开）"
    - 仅靠内存里先查 `order.getStatus()` 再 `UPDATE work_orders SET status = ? WHERE id = ?` 会发生**丢失更新（Lost Update）**：两个线程都读到 `APPROVED`，一个改成 `PROCESSING`，另一个随后覆盖成 `CANCELLED`。
    - **标准解法（`OrderTxHelper` 已演示）**：
      1. **悲观行锁 + 条件更新双保险**：`SELECT ... FROM work_orders WHERE id = ? FOR UPDATE` 串行化同一张工单的状态推进，再执行 `UPDATE work_orders SET status = ? WHERE id = ? AND status = ?`，校验受影响行数 `updated == 1`。
      2. **无锁轻量替代（高并发读多写少）**：直接执行条件更新 `WHERE id = ? AND status = ?` 或借助 `version` 乐观锁字段，影响行数为 0 时抛并发冲突异常。

---

下一讲，我们将直面 Java 社招 AI Coding 翻车率最高的“头号杀手”：**[第 2 讲 · 高并发秒杀扣减与事务锁陷阱](02-seckill-concurrency.md)**。
