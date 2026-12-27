# Java 8 实战工程（Spring Boot 2.7.18 + Maven + JUnit 5）

本目录包含 6 个独立可运行的 Maven 子模块，对应专题课第 1～6 讲。

## 双模式运行机制

每个模块同时内置两套实现，通过 `-Dlab.mode`（或 `-Pstarter` / `-Psolution`）无缝切换：

| 模式 | 命令 | 预期现象 | 用途 |
|---|---|---|---|
| `starter` | `mvn test -pl <模块> -Dlab.mode=starter` | `PublicTest` 通过，`AcceptanceTest` 精准暴露典型 AI 翻车点 / 存量 Bug | 课堂翻车演示；学员在 `starter` 包中修复代码直到测试全绿 |
| `solution` | `mvn test -pl <模块> -Dlab.mode=solution` | `PublicTest` + `AcceptanceTest` 100% 全绿 | 讲师对照讲解；CI 自动回归验收 |

## 6 个子模块速查

```bash
# 全量验证 6 个模块的参考实现
mvn test -Dlab.mode=solution

# 逐讲演示 starter 翻车态
mvn test -pl lab01-order-state-machine -Dlab.mode=starter
mvn test -pl lab02-seckill-concurrency -Dlab.mode=starter
mvn test -pl lab03-async-bug-triage -Dlab.mode=starter
mvn test -pl lab04-pricing-refund-engine -Dlab.mode=starter
mvn test -pl lab05-reconciliation-low-mem -Dlab.mode=starter
mvn test -pl lab06-resilient-gateway -Dlab.mode=starter
```
