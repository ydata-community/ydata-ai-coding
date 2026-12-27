# Go 专题工程（规划中）

后续将复用本仓库第 1～6 讲的业务题面与验收契约，围绕 Go 社招高频 AI 翻车点定制实现与排障题：

- **Lab 01（状态机与幂等）**：`sync.Map` / `map` 并发读写 panic、错误码与上下文封装。
- **Lab 02（高并发扣减）**：`defer mu.Unlock()` 锁粒度与事务提交顺序、CAS 竞态。
- **Lab 03（存量排障）**：goroutine 泄漏、无缓冲 channel 死锁、`context.Context` 超时未透传、slice 共享底层数组并发污染。
- **Lab 04（精确计费与退款）**：`float64` 精度丢失、整数分摊与表驱动子测试（`t.Run`）。
- **Lab 05（低内存调优）**：`os.ReadFile` OOM、`bufio.Scanner` 64KB 行上限坑、Worker Pool 背压与优雅退出。
- **Lab 06（聚合网关演进）**：`golang.org/x/sync/singleflight`、`rate.Limiter` 与 `errgroup` 超时取消。
