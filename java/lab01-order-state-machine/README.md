# Lab 01: 工单状态机、Spring 事务失效与幂等竞态

## 背景与问题说明

本实验模拟企业级审批工单服务（`POST /api/orders`、`POST /api/orders/{id}/transition`、`GET /api/orders/{id}`），使用 Spring Boot 2.7 + Spring JDBC + H2 内存数据库。

合法状态流转矩阵：

| 当前状态 (`OrderStatus`) | 允许动作 (`OrderAction`) | 目标状态 |
|---|---|---|
| `CREATED` | `APPROVE` / `REJECT` / `CANCEL` | `APPROVED` / `REJECTED` / `CANCELLED` |
| `APPROVED` | `START` / `CANCEL` | `PROCESSING` / `CANCELLED` |
| `PROCESSING` | `COMPLETE` | `COMPLETED` |
| `COMPLETED` / `CANCELLED` / `REJECTED` | 无（终态） | 抛出 `IllegalStateTransitionException`（HTTP 409） |

`starter` 模式下的 `StarterOrderService` 模拟了 AI 生成业务代码时最常见的 3 个线上翻车 Bug：

1. **Spring `@Transactional` 双重失效**：`createOrder` 内部通过 `this.saveOrderAndAudit(...)` 自调用绕过了 AOP 代理，且 `@Transactional` 未配置 `rollbackFor = Exception.class`。当审计步骤抛出受检异常 `OrderAuditException`（标题含 `FAIL_AUDIT` 时触发）时，`work_orders` 脏数据未能回滚。
2. **状态机 `if-else` 漏判**：遗漏了 `CREATED -> COMPLETED` 与 `COMPLETED -> CANCELLED` 的非法状态拦截。
3. **非原子幂等校验（Check-Then-Insert 竞态）**：先 `SELECT` 再 `INSERT`，20 个线程携带相同 `Idempotency-Key` 并发下单时会生成多条重复工单。

## 运行命令

在 `java/` 目录下执行：

```bash
# 1. Starter 模式（PublicTest 通过，AcceptanceTest 精准暴露 3 个 Bug）
mvn test -pl lab01-order-state-machine -Dlab.mode=starter

# 2. Solution 模式（全部测试 100% 通过）
mvn test -pl lab01-order-state-machine -Dlab.mode=solution
```

## 修复提示

- **状态机**：用不可变表驱动（`EnumMap<OrderStatus, Map<OrderAction, OrderStatus>>`）集中维护所有合法转移，未知转移一律抛出 `IllegalStateTransitionException`。
- **事务边界**：将事务方法拆分到独立 Spring Bean（或使用 `TransactionTemplate`），避免同类自调用，并显式声明 `@Transactional(rollbackFor = Exception.class)` 覆盖受检异常。
- **并发幂等**：利用数据库主键唯一约束表 `idempotency_records(idempotency_key PRIMARY KEY, order_id)` 在同一事务内先占位插入；并发冲突触发 `DuplicateKeyException` 时在事务外回查已有 `order_id` 并返回同一工单。
