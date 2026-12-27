# YData AI Coding 后端社招专题实战

面向 **1–5 年工作经验后端工程师** 的 AI Coding 面试与实战专题课。

- **在线投屏课件（GitHub Pages）**：[https://ydata-community.github.io/ydata-ai-coding/](https://ydata-community.github.io/ydata-ai-coding/)
- **当前语言栈**：Java 8（Spring Boot 2.7.18 + Maven + JUnit 5 + H2）
- **后续规划**：Go / Python 同题库复用（80% 业务与测试契约复用，按语言定制 AI 暗坑）

---

## 课程结构

| 讲次 | 模块 | 核心题型 | Java 专属 AI 高频翻车点 |
|---|---|---|---|
| 第 0 讲 | [方法论与评分标准](https://ydata-community.github.io/ydata-ai-coding/00-methodology/) | 60 分钟作答节奏 & 面试官评分红线 | 盲目粘贴、解释不清代码、忽略并发/异常 |
| 第 1 讲 | [`lab01-order-state-machine`](java/lab01-order-state-machine) | 0→1 建模：多状态工单/订单流转 + 幂等接口 | `@Transactional` 同类自调用失效、受检异常不回滚、非法状态跃迁 |
| 第 2 讲 | [`lab02-seckill-concurrency`](java/lab02-seckill-concurrency) | 高并发一致性：限时秒杀 / 余额扣减防超卖 | `synchronized` 套在 `@Transactional` 内导致锁提前释放、竞态超卖 |
| 第 3 讲 | [`lab03-async-bug-triage`](java/lab03-async-bug-triage) | 存量代码排障：卡死与数据串号排查 | `ForkJoinPool.commonPool()` 死锁、事务内慢 IO 耗尽连接池、`ThreadLocal` 串号 |
| 第 4 讲 | [`lab04-pricing-refund-engine`](java/lab04-pricing-refund-engine) | 复杂规则与精确计算：优惠叠加 + 部分退款分摊 | `BigDecimal(double)` 精度漂移、尾差不守恒、多次部分退超额、写死系统时间 |
| 第 5 讲 | [`lab05-reconciliation-low-mem`](java/lab05-reconciliation-low-mem) | 低内存 SLA 调优：百万级账单对账（`-Xmx128m`） | 全量 `readAllLines` OOM、无界队列打爆内存、未关流、停机丢任务 |
| 第 6 讲 | [`lab06-resilient-gateway`](java/lab06-resilient-gateway) | 3–5 年进阶：需求演进 + 缓存/限流/熔断降级 | SingleFlight 缺失致缓存击穿、超时未取消下游任务、面条代码失控 |

---

## 快速开始（Java 8）

前置要求：JDK 8+、Maven 3.6+。

```bash
cd java

# 1. 运行全套参考实现验收测试（默认 solution 模式，应全部通过）
mvn test

# 2. 课堂演示 / 学员自测：以 starter（AI 初版/带坑存量态）运行某一讲，复现翻车现场
mvn test -pl lab02-seckill-concurrency -Dlab.mode=starter

# 3. 切换参考答案模式，验收全绿
mvn test -pl lab02-seckill-concurrency -Dlab.mode=solution
```

> 每个模块均包含 `*PublicTest`（基础功能公开测试）与 `*AcceptanceTest`（隐藏并发/边界/压测/回归验收测试）。

---

## 本地预览投屏课件

```bash
# 使用 uv 免配置启动（或 pip install mkdocs-material）
uvx --with mkdocs-material mkdocs serve
```

浏览器打开 `http://127.0.0.1:8000`，点击右下角 **「投屏模式」**（或按快捷键 `P`）即可隐藏侧边栏并放大字号，适合课堂投屏。
