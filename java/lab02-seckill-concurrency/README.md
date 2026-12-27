# Lab 02: 高并发秒杀扣库存、一人一单与请求幂等

## 背景与问题说明

本实验模拟典型的电商秒杀扣库存场景（Spring Boot 2.7 + Spring JDBC + H2 内存数据库），核心约束：

1. **绝不超卖**：60 个并发不同用户争抢 10 件库存，最终只能成功 10 单，剩余库存严格为 0。
2. **请求幂等**：同一个 `requestId` 并发重放 20 次，只能扣减 1 件库存、生成 1 笔订单，其余 19 次返回 `DUPLICATE_REQUEST`。
3. **一人一单**：同一个 `userId` 用 20 个不同 `requestId` 并发抢购同一 SKU，只能成功 1 单，其余 19 次返回 `USER_LIMIT_EXCEEDED`。

`starter` 模式下的 `StarterSeckillService` 复现了 Java 社招面试与 AI 代码中最经典的致命反模式：

- **同一方法叠加 `@Transactional` + `synchronized`**：Spring AOP 代理在进入 `synchronized` 之前开启事务，并在退出 `synchronized` **之后** 才提交事务。下一个线程抢到锁进入方法时，上一笔事务尚未提交（`READ COMMITTED` 下读不到未提交修改），导致：
  - 读到旧库存并覆盖写回（丢更新 / 超卖）；
  - `SELECT` 查不到刚插入但未提交的 `request_id` 与 `user_id`（幂等与一人一单全部击穿）。

## 运行命令

在 `java/` 目录下执行：

```bash
# 1. Starter 模式（PublicTest 单线程通过，AcceptanceTest 并发压测暴露超卖/重复下单/超限）
mvn test -pl lab02-seckill-concurrency -Dlab.mode=starter

# 2. Solution 模式（全部并发压测 100% 通过）
mvn test -pl lab02-seckill-concurrency -Dlab.mode=solution
```

## 修复提示

- 放弃单机 `synchronized` + `SELECT-then-UPDATE` 的内存读改写，改用数据库原子条件扣减：
  `UPDATE sku_stock SET available = available - 1 WHERE sku_id = ? AND available > 0`。
- 利用数据库主键约束表 `seckill_idempotency(request_id PRIMARY KEY, order_id)` 与 `seckill_user_quota(user_id, sku_id)` 在同一事务中按固定加锁顺序写入并捕获 `DuplicateKeyException`，发生冲突或库存不足时统一回滚事务（不扣库存）。
