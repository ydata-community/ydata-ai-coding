# Python 专题工程（规划中）

后续将复用本仓库第 1～6 讲的业务题面与验收契约，围绕 Python 社招高频 AI 翻车点定制实现与排障题：

- **Lab 01（状态机与幂等）**：FastAPI 依赖注入与事务边界、可变默认参数污染状态。
- **Lab 02（高并发扣减）**：异步协程下 `select -> update` 竞态、SQLite/SQLAlchemy 乐观锁与幂等键。
- **Lab 03（存量排障）**：`asyncio` 事件循环中混入同步阻塞 IO 卡死、`contextvars` 泄漏、ORM N+1 查询。
- **Lab 04（精确计费与退款）**：`float` 算钱精度漂移、`Decimal` 舍入模式与 `pytest.mark.parametrize` 边界矩阵。
- **Lab 05（低内存调优）**：`readlines()` OOM、生成器流式管道与 `asyncio.Semaphore` 背压限流。
- **Lab 06（聚合网关演进）**：并发回源合并、滑动窗口限流与 `asyncio.wait_for` 任务取消清理。
