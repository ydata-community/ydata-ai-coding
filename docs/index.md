# YData AI Coding 后端社招专题课

> **核心定位：做 AI 的 Tech Lead，而不是 Prompt 复制机。**

面向 **1–5 年工作经验的 Java 后端工程师**（社招），系统拆解大厂与一线互联网公司 **AI Coding 机试 / 现场协作编程面试** 的真实评分逻辑、高频失分点与工程级解法。

!!! tip "课堂投屏提示"
    - 按键盘快捷键 **`P`**，或点击页面右下角 **「投屏模式 (P)」** 按钮，即可一键隐藏左右侧边栏并放大正文与代码字号，适合投影仪/共享屏幕授课。
    - 课件中的 **暗坑拆解、参考 Prompt、验收代码亮点与面试官追问答案** 默认采用 **折叠面板** 收起，课堂讲授时不会提前剧透，点击标题即可展开。

---

## 为什么传统刷题方法在 AI Coding 面试中会翻车？

当面试官允许你打开 Cursor / Copilot / Claude / GPT 现场写代码时，考察重点已经发生本质转移：

| 维度 | 传统手写代码面试 | 社招 AI Coding 面试 |
|---|---|---|
| **核心瓶颈** | 记 API、手写模板代码的速度 | **需求澄清、工程边界建模、并发/事务/内存暗坑识别** |
| **常见挂法** | 写不完、语法错 | **5 分钟跑通 Happy Path，随后在验收测试和面试官追问中全面崩盘** |
| **面试官视角** | 你会不会写这段代码 | **把你招进来带 AI 写生产代码，线上会不会出 P0 事故** |

AI 非常擅长写出「看起来很像样、公开单测全绿」的初版代码，但极易在 **Java/Spring 专属语义边界** 上埋雷：`@Transactional` 代理自调用失效、`synchronized` 与事务提交时序错位、共享线程池嵌套 `join()` 死锁、`BigDecimal(double)` 精度漂移、全量加载 OOM 等。

本专题课用 **6 套可运行的 Spring Boot + JUnit 5 真实工程题**，带你把「发现坑 → 用测试钉死坑 → 约束 AI 修复 → 扛住追问」练成肌肉记忆。

---

## 7 讲完整课程路线图

| 讲次 | 课件入口 | 对应代码模块 | 核心考察能力 | Java 专属高频翻车点 |
|---|---|---|---|---|
| **第 0 讲** | [方法论与评分标准](00-methodology.md) | — | 评分维度、红线与 60 分钟作答节奏 | 盲目一把梭、说不清代码逻辑、缺少并发/边界验证 |
| **第 1 讲** | [状态机与幂等接口](01-order-state-machine.md) | `java/lab01-order-state-machine` | 0→1 业务建模、状态流转、事务与幂等 | `@Transactional` 自调用失效、受检异常不回滚、非法状态跃迁 |
| **第 2 讲** | [秒杀并发与事务锁陷阱](02-seckill-concurrency.md) | `java/lab02-seckill-concurrency` | 高并发一致性、防超卖、限购幂等 | `synchronized` 锁在事务提交前释放、`select-check-update` 超卖 |
| **第 3 讲** | [存量异步服务排障](03-async-bug-triage.md) | `java/lab03-async-bug-triage` | 存量代码排障、并发定位、最小化修复 | 固定线程池嵌套 `join()` 死锁、事务包慢 IO 耗尽连接池、`ThreadLocal` 串号 |
| **第 4 讲** | [复杂计费与退款分摊](04-pricing-refund-engine.md) | `java/lab04-pricing-refund-engine` | 复杂规则引擎、精确金融计算、可测性 | `BigDecimal(double)` 失真、分摊尾差不守恒、多次部分退超额 |
| **第 5 讲** | [低内存 SLA 账单对账](05-reconciliation-low-mem.md) | `java/lab05-reconciliation-low-mem` | 流式处理、背压控制、`-Xmx128m` 调优 | `Files.readAllLines` OOM、无界队列打爆内存、未关流、停机丢任务 |
| **第 6 讲** | [需求演进与聚合网关](06-resilient-gateway.md) | `java/lab06-resilient-gateway` | 3–5 年进阶：高可用演进与重构控制 | 缺少 SingleFlight 缓存击穿、超时未取消下游、面条代码失控 |

!!! info "配套速查手册"
    - [附录 A · Java AI 十大暗坑速查](appendix-java-pitfalls.md)：面试前 10 分钟快速过一遍的排雷清单。
    - [附录 B · 讲师投屏与 Demo 手册](appendix-instructor-guide.md)：双模式命令行速查、课堂节奏与切屏演示动线。

---

## 本地实验环境快速上手（Java 8）

本仓库所有实验均基于 **JDK 8+ / Spring Boot 2.7.18 / Maven 3.6+ / JUnit 5 / H2**，零外部中间件依赖，开箱即跑。

每个 Lab 模块同时内置两套实现，通过 `-Dlab.mode`（或 Maven Profile `-Pstarter` / `-Psolution`）无缝切换：

- **`starter` 模式**：模拟「AI 一把梭初版」或「线上故障存量代码」。运行 `*PublicTest` 全绿，运行 `*AcceptanceTest` 精准复现真实翻车现场。
- **`solution` 模式**：参考验收实现，`*PublicTest` 与 `*AcceptanceTest` 100% 全绿。

```bash
cd java

# 1. 一键验证 6 个模块的参考实现（默认 solution 模式，应全部通过）
mvn test

# 2. 课堂翻车演示 / 学员动手前复现（以第 1 讲为例）
mvn test -pl lab01-order-state-machine -Dlab.mode=starter

# 3. 仅运行公开单测（观察“看似没问题”的假象）
mvn test -pl lab01-order-state-machine -Dtest=OrderStateMachinePublicTest -Dlab.mode=starter

# 4. 切换参考实现验收全绿
mvn test -pl lab01-order-state-machine -Dlab.mode=solution
```

!!! note "学员课后自练建议"
    切到 `starter` 对应的实现类（如 `StarterOrderService`），按第 0 讲的四步工作流与 AI 协作完成修复，直到执行 `mvn test -pl <lab> -Dlab.mode=starter` 全部通过，再对照 `Solution*` 实现与面试官追问复盘。

---

## 多语言路线说明（Go / Python 扩展规划）

本专题课以 **Java 8** 作为首发语言栈，但 **80% 的业务题面、核心契约与验收测试逻辑天然跨语言复用**。仓库已预留 `go/` 与 `python/` 目录，后续将按相同 6 讲结构扩展：

- **Go 方向**：复用同一套工单状态机、秒杀扣减、异步排障、计费对账与聚合网关题面，聚焦 Go 社招高频 AI 暗坑（`map` 并发读写 panic、`defer mu.Unlock()` 与事务提交顺序、goroutine 泄漏与无缓冲 channel 死锁、`bufio.Scanner` 64KB 行截断、`singleflight` 与 `errgroup` 超时取消）。
- **Python 方向**：聚焦 FastAPI/SQLAlchemy 事务边界、`asyncio` 事件循环混入同步阻塞 IO、`contextvars` 泄漏、`float` 金额精度漂移与生成器流式背压。

---

准备好了吗？直接进入 **[第 0 讲 · 社招 AI Coding 面试评分标准与 60 分钟作答节奏](00-methodology.md)**。
