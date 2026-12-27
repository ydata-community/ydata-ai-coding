# 第 4 讲 · 复杂计费引擎与部分退款分摊

## 1. 本讲目标 & 面试定位

| 维度 | 说明 |
|---|---|
| **建议限时** | 60 分钟（前 10 分钟澄清规则与不变量，35 分钟分步实现，15 分钟边界表格测试与追问） |
| **目标岗位** | 1–5 年 Java 后端工程师（交易、电商结算、支付清分、SaaS 计费方向高频必考） |
| **考察核心** | 资金精度规约、金额守恒与尾差分摊、`Clock` 时间解耦、多轮部分退款防超退、表格驱动测试 |
| **对应模块** | `java/lab04-pricing-refund-engine` |
| **核心类清单** | `PricingEngine`、`RefundCalculator`、`StarterPricingEngine`、`SolutionPricingEngine`、`PricingRefundPublicTest`、`PricingRefundAcceptanceTest` |

!!! note "面试官真实视角"
    这道题不考花哨框架，专考**基本功与线上事故意识**。AI 写交易计费代码时，90% 的初版在整数样例下完全正确，但一遇到 `19.99 * 0.85`、除不尽的三等分、跨零点优惠券、连续两次部分退款，就会静默产生 **1 分钱差额或超额资损**——而资金差错在生产环境是最难容忍的 P0 事故。

---

## 2. 题目说明（投屏给学生看）

### 业务背景

设计并实现一个电商订单计费与售后退款核心引擎，支持多 SKU 订单的优惠叠加、单品级实付金额分摊（供财务入账与按商品售后），以及同一笔订单的**多轮部分退款**。

### 明确需求

1. **精确计费**：支持对订单内多个商品明细（单价、数量）按规则叠加折扣与满减优惠，输出订单总原价、总优惠、总实付，以及**每个 SKU 分摊后的实付金额**。
2. **金额守恒（硬不变量）**：
   - 所有 SKU 分摊后的实付金额之和，必须**严格等于**订单总实付金额（1 分钱都不能多、不能少）。
   - 所有 SKU 分摊后的优惠金额之和，必须**严格等于**订单总优惠金额。
3. **活动有效期判定**：支持校验优惠券 / 促销活动的生效区间，能够按指定业务时区（如 `Asia/Shanghai`）准确判定跨零点边界（左闭右开 `[start, end)`）。
4. **多轮部分退款**：一笔订单可能发起 1 次或多次部分退款（按 SKU 或按金额），需基于历史已退金额计算本次最大可退金额，**严禁累计退款超过实际支付总额**，且末次退完所有剩余项时必须退尽剩余实付金额（不留 1 分钱尾差）。

!!! warning "刻意留白点（面试时必须先反问面试官，不要猜！）"
    以下规则在题面中故意未写死，高分候选人会在敲第一行代码前先确认并写进注释/规约：

    1. **叠加顺序**：满减与百分比折扣同时存在时，是「先满减后打折」还是「先打折后满减」？折后是否允许为负（最低 0 分）？
    2. **尾差归属策略**：`100` 分优惠平摊给 3 件等值商品（`33.33...`），多出来的 1 分钱是采用**最大余数法（Largest Remainder）**还是**末项兜底**？
    3. **时区与时间边界**：促销截止到 `2026-06-18 23:59:59` 是按 UTC 还是商户所在时区（东八区）？边界点是否包含？
    4. **多轮退款口径**：历史已退金额是按商品原价扣还是按实付分摊扣？优惠券在部分退时是否退还？

---

## 3. 现场翻车演示（Starter 复现）

在 `java/` 目录下执行以下 Maven 命令，直接复现 AI 初版实现（`StarterPricingEngine`）的典型「表面全绿、验收翻车」现场：

```bash
cd java

# 1. 只跑公开基础测试 —— 看起来一切正常（全绿）
mvn test -pl lab04-pricing-refund-engine -Dlab.mode=starter -Dtest=PricingRefundPublicTest

# 2. 跑全套测试（含隐藏验收测试）—— 4 大经典计费暗坑集中暴露（红灯）
mvn test -pl lab04-pricing-refund-engine -Dlab.mode=starter
```

| 测试集 | Starter 表现 | 覆盖场景 | 为何瞒天过海 / 为何翻车 |
|---|---|---|---|
| `PricingRefundPublicTest` | **PASS** | 整数单价（100 元）、偶数拆分、当前时间有效券、单次全额退 | 整除数据完美掩盖了浮点漂移与尾差不守恒 |
| `PricingRefundAcceptanceTest` | **FAIL** | `19.99 * 0.85` / `0.29 * 100`、100 分分摊 3 件、注入固定 `Clock` 测零点边界、两轮部分退款超额校验 | 4 个 AI 典型缺陷逐一被打穿 |

---

## 4. Java 专属暗坑拆解

先看完整的资金计算与分摊守恒数据流，再逐个点击展开 4 个高频翻车根因：

```mermaid
flowchart LR
    A["订单明细 (long 分)"] --> B["Clock + ZoneId 校验活动有效期"]
    B --> C["精确叠加计算 (BigDecimal 字符串率 + HALF_UP)"]
    C --> D["按权重比例分摊 + 尾差补齐 (Largest Remainder)"]
    D --> E{"守恒断言: sum(itemPayable) == totalPayable"}
    E --> F["多轮部分退款 RefundCalculator"]
    F --> G["remaining = paid - alreadyRefunded"]
    G --> H{"校验: refund <= remaining"}
```

??? danger "暗坑 1：double 与 new BigDecimal(double) 导致浮点精度漂移"
    **AI 典型翻车写法**：

    ```java
    // 翻车 1：直接用 double 乘折扣再强转 long（0.29 * 100 = 28.999999999999996 -> 强转丢 1 分！）
    long discounted = (long) (priceInYuan * discountRate * 100);

    // 翻车 2：看似用了 BigDecimal，却调了 double 构造器！
    // new BigDecimal(19.99) 实际值是 19.989999999999998436805981327779591083526611328125
    BigDecimal amount = new BigDecimal(19.99).multiply(new BigDecimal(0.85));
    ```

    **根因剖析**：
    IEEE 754 二进制浮点数无法精确表示 `0.1`、`0.29`、`0.85`、`19.99` 这类十进制小数。`(long)` 截断会直接向下抹掉 1 分钱；`new BigDecimal(double)` 会把底层二进制误差原封不动带入精确运算。

    **Tech Lead 修正规约**：

    - 金额字段在系统内部统一使用 **`long`（单位：分）** 存储与加减；
    - 涉及折扣率、税率等小数乘除时，**必须使用 `BigDecimal.valueOf(long)` 和 `new BigDecimal("0.85")`（字符串构造）**，并在每次乘除后显式指定精度与舍入模式（如 `setScale(0, RoundingMode.HALF_UP)`）。

??? danger "暗坑 2：逐项独立四舍五入，打破金额守恒（33 + 33 + 33 = 99 ≠ 100）"
    **AI 典型翻车写法**：

    ```java
    // 假设总优惠 100 分，平摊给 3 个价格相同的 SKU
    for (OrderItem item : items) {
        long itemDiscount = BigDecimal.valueOf(totalDiscount)
            .multiply(BigDecimal.valueOf(item.subtotalCents()))
            .divide(BigDecimal.valueOf(orderSubtotal), 0, RoundingMode.HALF_UP)
            .longValue();
        // 结果：33 + 33 + 33 = 99 分！凭空消失 1 分钱！
    }
    ```

    **根因剖析**：
    对每个子项独立 `HALF_UP`（或 `DOWN`）时，舍入误差只会单向累积，必然出现 `sum(allocated) != total`。财务记账与单品退款相加后，永远和订单实付总额对不上账。

    **Tech Lead 修正规约（最大余数法 Largest Remainder Method）**：

    1. 对每个子项计算精确商 `exact = total * weight / totalWeight`，先取整 `floor`（`RoundingMode.DOWN`），并记录余数 `remainder = (total * weight) % totalWeight`；
    2. 计算尚未分配的尾差 `leftover = total - sum(floor)`（必然满足 `0 <= leftover < items.size()`）；
    3. 按余数从大到小排序（余数相同按 SKU 确定性顺序如 `index` 升序），给前 `leftover` 个子项各加 `1` 分；
    4. 最终通过不变量断言保证 `sum(allocated) == total`。

??? danger "暗坑 3：写死 Instant.now() / LocalDateTime.now()，无视注入的 Clock"
    **AI 典型翻车写法**：

    ```java
    public boolean isCouponActive(Coupon coupon) {
        // 直接读取操作系统当前时间，彻底忽略构造器传入的 Clock！
        Instant now = Instant.now();
        return !now.isBefore(coupon.getStartAt()) && now.isBefore(coupon.getEndAt());
    }
    ```

    **根因剖析**：

    - 单元测试无法通过 `Clock.fixed(Instant.parse("2026-06-18T15:59:59Z"), ZoneId.of("Asia/Shanghai"))` 稳定复现东八区 `23:59:59` 到次日 `00:00:00` 的跨零点切换；
    - 容器部署环境默认时区常为 `UTC`，如果用 `LocalDate.now()` 不指定 `ZoneId`，北京时间凌晨 `00:00 ~ 07:59` 期间的促销和跨天券会整整错判 8 小时。

    **Tech Lead 修正规约**：

    - 通过构造器注入 `java.time.Clock`（生产默认 `Clock.system(ZoneId.of("Asia/Shanghai"))`，测试传入 `Clock.fixed(...)`）；
    - 所有时间读取统一走 `Instant.now(clock)` 或 `ZonedDateTime.now(clock)`，绝不出现无参 `now()`。

??? danger "暗坑 4：多轮部分退款忘记扣减「累计已退金额」，导致超额退款"
    **AI 典型翻车写法**：

    ```java
    public long calculateRefund(long orderPaidCents, long alreadyRefundedCents, long requestCents) {
        // 只校验了单次退款 <= 实付总额，忘了减去 alreadyRefundedCents！
        if (requestCents > orderPaidCents) {
            throw new IllegalArgumentException("退款金额不能超过订单实付");
        }
        return requestCents;
    }
    ```

    **根因剖析**：
    订单实付 100 元，第 1 轮退 60 元通过，第 2 轮再退 60 元时，因为没有以 `remaining = orderPaidCents - alreadyRefundedCents`（40 元）作为上界校验，最终累计退给用户 120 元，直接造成 **20 元资损**。同样，按件数多次部分退时，如果未对末次退尽做「直接返回剩余可退余额」兜底，还会出现最后一件多退或少退 1 分钱的问题。

    **Tech Lead 修正规约**：

    - 始终维护剩余可退额度：`long remaining = paidCents - alreadyRefundedCents`；
    - 校验前置条件：`alreadyRefundedCents >= 0`、`alreadyRefundedCents <= paidCents`、`requestCents > 0`、`requestCents <= remaining`；
    - 按数量分批退同一 SKU 时，若 `alreadyRefundedQty + currentQty == totalQty`（末次退尽），直接退还全部 `remaining`，天然保证多轮累计之和 100% 等于原实付分摊额。

---

## 5. AI 协作四步解题实战

### Step 1 & 2：Prompt 对比（规约驱动 vs 一把梭）

=== "翻车 Prompt（一把梭）"
    ```text
    帮我用 Java 写一个电商订单计费和退款引擎 PricingEngine 和 RefundCalculator，
    支持满减券、打折券、把优惠分摊到每个商品，还要支持多次部分退款和优惠券有效期校验。
    ```

    **必然翻车点**：AI 会用 `double` 算折扣、用 `HALF_UP` 逐个商品分摊、直接写 `Instant.now()`，而且大概率忽略累计已退上限校验。

=== "Tech Lead Prompt（规约先行）"
    ```text
    请基于 Java 8 实现 PricingEngine 与 RefundCalculator，严格遵守以下金融级规约：

    1. 精度规约：
       - 所有金额输入输出统一使用 long（单位：分），严禁出现 double/float 和 new BigDecimal(double)。
       - 折扣率/比例运算必须用 BigDecimal(String) 与 BigDecimal.valueOf(long)，明确指定 RoundingMode.HALF_UP。
    2. 金额守恒与尾差分摊：
       - 总优惠分摊到各 SKU 必须使用「最大余数法（Largest Remainder）」：先按 DOWN 取整，剩余尾差按余数降序（同余按原索引升序）逐项 +1 分。
       - 必须在返回前校验：sum(itemPayable) == totalPayable 且每个 itemPayable >= 0。
    3. 时间可测性：
       - 构造器必须注入 java.time.Clock，禁止无参 Instant.now() / LocalDateTime.now()。
       - 有效期判定采用左闭右开 [start, end)，基于注入的 Clock 与显式 ZoneId。
    4. 多轮部分退款：
       - RefundCalculator 接收实付分摊额与累计已退金额 alreadyRefundedCents，严格校验 remaining = paid - alreadyRefunded，禁止累计退款超额。
       - 按件退至最后剩余数量时，直接退尽 remaining，保证多轮累计无 1 分误差。
    5. 测试要求：
       - 附带 JUnit 5 @ParameterizedTest 表格驱动测试，覆盖 19.99*0.85、0.29*100、100/3 分摊、东八区跨零点边界、两轮累计超退拒绝。
    ```

### Step 3：AI 产出人工审校清单（30 秒必扫）

在把 AI 生成的代码投入运行前，按顺序做 4 项关键字扫雷：

1. 全局搜 `double` / `float` / `new BigDecimal(` —— 确认没有任何浮点类型混入资金链路。
2. 检查分摊循环末尾 —— 是否有显式 `remainder` 处理和守恒断言？
3. 全局搜 `.now()` —— 确认每个 `now(...)` 都传入了注入的 `clock`。
4. 检查退款边界 —— 传入 `alreadyRefunded = 6000, paid = 10000, request = 4001` 是否抛明确业务异常？传入 `4000` 是否放行？

### Step 4：用 JUnit 5 `@ParameterizedTest` 建立表格驱动防护网

计费与退款逻辑最适合用**表格驱动测试（Table-Driven Test）**把边界案例铺平，既方便面试官一眼看懂覆盖面，也方便回归验证。

??? example "点击展开：JUnit 5 @ParameterizedTest 表格驱动测试参考模板"
    ```java
    @ParameterizedTest(name = "total={0}分, 权重={1} -> 期望分摊={2}")
    @CsvSource({
        "100, '1:1:1', '34:33:33'",        // 经典除不尽，最大余数法保证 34+33+33=100
        "100, '1:2:3', '17:33:50'",        // 不等权除不尽，16.67/33.33/50 -> 余数 4,2,0 -> 17+33+50=100
        "1,   '1:1:1', '1:0:0'",           // 极端 1 分钱分摊
        "0,   '1:1:1', '0:0:0'"            // 零优惠边界
    })
    void shouldConserveTotalCentsOnAllocation(long totalCents, String weights, String expected) {
        long[] weightArr = parseLongs(weights);
        long[] actual = engine.allocate(totalCents, weightArr);
        assertArrayEquals(parseLongs(expected), actual);
        assertEquals(totalCents, Arrays.stream(actual).sum(), "必须满足金额守恒");
    }

    @ParameterizedTest(name = "实付={0}, 已退={1}, 本次申请={2} -> 是否允许={3}")
    @CsvSource({
        "10000, 0,    6000, true",         // 首轮部分退
        "10000, 6000, 4000, true",         // 末轮刚好退尽
        "10000, 6000, 4001, false",        // 累计 10001 > 10000，必须拒绝
        "10000, 10000, 1,   false"         // 已退完再退 1 分，必须拒绝
    })
    void shouldRejectOverRefundAcrossMultipleRounds(
            long paid, long alreadyRefunded, long request, boolean allowed) {
        if (allowed) {
            assertEquals(request, refundCalculator.validateAndCompute(paid, alreadyRefunded, request));
        } else {
            assertThrows(IllegalArgumentException.class,
                () -> refundCalculator.validateAndCompute(paid, alreadyRefunded, request));
        }
    }
    ```

---

## 6. 验收参考实现（Solution 验证）

切换到 `solution` 模式运行全套公开 + 验收测试：

```bash
cd java
mvn test -pl lab04-pricing-refund-engine -Dlab.mode=solution
```

**`SolutionPricingEngine` 核心亮点**：

- **零浮点污染**：金额全程 `long`（分），比率通过字符串 `BigDecimal` 与 `RoundingMode.HALF_UP` 精确换算，彻底免疫 `0.29 * 100` 和 `19.99 * 0.85` 误差。
- **确定性最大余数分摊**：相同输入永远输出一致的 SKU 分摊结果，满足 `sum(allocated) == total`，杜绝财务对账 1 分差异。
- **可注入 `Clock`**：支持在单测中精准锁定东八区 `23:59:59` 与次日 `00:00:00`，毫秒级确定性验证跨零点规则，无任何 `Thread.sleep`。
- **防超退账本校验**：`RefundCalculator` 显式追踪 `alreadyRefunded`，配合末次退尽兜底，多轮退款总额与实付金额严丝合缝。

---

## 7. 面试官高频连环追问（1–5 年社招必考）

### 追问 1：为什么生产交易系统更推荐数据库存 `BIGINT`（分），而不是直接存 `DECIMAL(10,2)`？什么时候必须用 `BigDecimal`？

??? success "参考回答要点"
    - **存储与传输层用 `BIGINT`（分）的优势**：
      1. 整数加减、比较和索引运算速度更快，且在 JSON / RPC / 跨语言（Java/Go/JS）序列化时不会出现浮点精度丢失（注意前端 JS `Number` 超过 `2^53` 需转字符串）；
      2. 天然规避「2 位小数 vs 4 位小数」的隐式截断问题，约束团队显式感知最小货币单位。
    - **何时必须用 `BigDecimal`**：
      1. 涉及**费率、汇率、利息、折扣、分摊除法**（例如 8.5 折、万分之六手续费、跨境汇率折算）时，必须在中间运算阶段使用 `BigDecimal`（且禁用 `double` 构造器）并显式声明 `RoundingMode`；
      2. 多币种清算或厘/毫级计费（如云账单按秒计费、广告千次曝光）需要动态小数位精度时，通常使用 `DECIMAL(18, 6)` + `BigDecimal` 配合货币最小单位配置。

### 追问 2：最大余数法（Largest Remainder）和「末项兜底（最后一项吃掉全部尾差）」有什么区别？实际电商更常用哪种？

??? success "参考回答要点"
    - **末项兜底**：实现极简（前 `N-1` 项向下取整，最后一项 `total - sum(prev)`）。缺点是如果订单有 100 个 SKU 且每项都向下舍掉 0.9 分，最后一项可能凭空吃掉接近 90 分的异常偏移，甚至导致最后一项优惠大于其原价（分摊出负数）或触发「买 99 件便宜货 + 1 件贵货然后退便宜货」的薅羊毛漏洞。
    - **最大余数法**：每项偏差严格控制在 `±1 分` 以内，数学上是最公平且不会把巨大累计误差倾倒到单个 SKU 的分摊方案。
    - **工程选型**：高价值或大 SKU 数量订单优先**最大余数法**；若业务极简且 SKU 数很少，用末项兜底时也必须校验末项分摊不越界（`0 <= last <= lastSubtotal`）。

### 追问 3：当优惠规则从 2 种扩充到 10 种（满减、阶梯折扣、品类券、会员价、运费券、积分抵现），怎么避免写出一坨 `if-else` 且让 AI 安全维护？

??? success "参考回答要点"
    - 用**责任链 / 规则管道（Pricing Rule Pipeline）**解耦，每条优惠规则实现统一接口 `PricingRule`（包含 `priority()`、`isApplicable(context, clock)`、`apply(PricingContext)`）；
    - 将「叠加互斥矩阵」与「执行优先级」配置化/枚举化，通过 `PricingContext` 传递不可变原始金额 + 当前已生效优惠明细列表；
    - 每次新增一种促销类型，只需让 AI 新增一个独立 `PricingRule` 实现类 + 对应 `@ParameterizedTest`，严禁修改既有规则的核心逻辑，避免回归风险。

### 追问 4：代码里已经校验了 `alreadyRefunded + request <= paid`，但如果用户在 10 毫秒内并发发起两次 60 元退款（订单实付 100 元），怎么防止并发超退？

??? success "参考回答要点"
    - 纯内存校验只保证单请求逻辑正确，并发下两个请求会同时读到 `alreadyRefunded = 0` 并各自放行（经典的 Check-Then-Act 竞态，详见 [第 2 讲](02-seckill-concurrency.md)）。
    - **生产级三道防线**：
      1. **幂等键**：按 `refund_request_id` 建唯一索引防同一请求重试；
      2. **数据库原子条件更新（核心兜底）**：在订单主表执行 `UPDATE orders SET refunded_cents = refunded_cents + :req WHERE id = :id AND paid_cents - refunded_cents >= :req`，靠单条 SQL 的行锁与条件原子性保证绝对不超退，`affectedRows == 0` 直接拒单；
      3. **分布式锁 / 悲观锁**：在需要同时锁多张子表（订单表 + 订单明细表 + 退券表）时，按 `order_id` 加锁（或 `SELECT ... FOR UPDATE` 按统一主键顺序加锁防死锁）串行化同一笔订单的售后操作。

---

> 下一讲：[第 5 讲 · 低内存 SLA 账单对账与可靠派发](05-reconciliation-low-mem.md)
