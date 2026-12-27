# 附录 B · 讲师投屏与课堂 Demo 操作手册

> 本手册专为授课讲师与助教编写，涵盖课前环境预热、投屏模式操作、60/90 分钟授课节奏脚本、全 6 讲一键复制 Maven 命令及突发状况应急方案。

---

## 1. 课前 5 分钟环境预检

开讲前务必在授课电脑完成以下 3 步检查，避免课堂现场下载依赖或环境报错冷场：

```bash
# Step 1：确认 JDK 8+ 与 Maven 3.6+ 可用
java -version && mvn -version

# Step 2：预跑全套 solution 验证，顺便拉齐本地 Maven 仓库缓存（课上可离线加 -o 秒跑）
cd java && mvn test -Dlab.mode=solution

# Step 3：本地启动投屏课件（无需安装全局 Python 依赖，浏览器打开 http://127.0.0.1:8000）
cd .. && uvx --with mkdocs-material mkdocs serve
```

!!! tip "离线授课保险"
    只要课前完整执行过一次 `mvn test -Dlab.mode=solution`，课上即使会议室 Wi-Fi 断网，所有 `mvn test` 命令加上 `-o`（offline 模式）都能毫秒级启动，且本地 `mkdocs serve` 完全不依赖外网。

---

## 2. 投屏模式（Presentation Mode）操作指南

课件内置了课堂专属投屏样式（详见 `docs/javascripts/presentation.js` 与 `docs/stylesheets/extra.css`）：

| 操作 | 方式 | 效果与使用建议 |
|---|---|---|
| **开关投屏模式** | 按键盘 **`P`** 键，或点击页面右下角 **`投屏模式 (P)`** 按钮 | 自动隐藏左右侧边栏、正文拓宽至 `92vw`（最大 `1280px`）、正文/标题/代码块/表格字号同步放大；状态持久化在 `localStorage`，切讲次不丢失 |
| **切换深浅主题** | 点击顶部导航栏太阳 / 月亮图标 | 明亮会议室/投影仪推荐 **浅色（Indigo）**；暗场阶梯教室或录屏推荐 **深色（Slate）** |
| **控制答案剧透** | 点击 `??? danger` / `??? success` / `??? example` 折叠块 | 所有暗坑根因、参考 Prompt 模板、面试官追问答案均默认折叠，**先抛问题让学员讨论，再点击展开** |
| **浏览器缩放** | `Ctrl +` / `Ctrl -`（macOS 为 `Cmd +` / `Cmd -`） | 1080p 投影仪建议 `100%–110%`；4K 会议大屏建议 `125%` |

---

## 3. 单讲课堂节奏脚本（60 分钟标准版 / 90 分钟实战版）

### 60 分钟标准公开课 / 专题讲座节奏

| 时间段 | 环节 | 屏幕画面 | 讲师动作 |
|---|---|---|---|
| `00–08 min` | **题目投屏 & 破冰提问** | 课件（投屏模式 `P`） | 展示「题目说明」，故意只停在「刻意留白点」，抽 2 位学员模拟反问面试官 |
| `08–16 min` | **现场翻车 Demo** | IDE / 终端 | 先跑 `*PublicTest`（全绿制造安全感），再跑 `-Dlab.mode=starter` 全量测试（瞬间爆红），放大失败堆栈 |
| `16–30 min` | **暗坑深度拆解** | 课件 + Mermaid 图 | 逐个点开 `??? danger` 折叠块，结合架构图讲透 Java 专属底层根因 |
| `30–42 min` | **AI 协作四步实操** | 课件 Tab 对比 + IDE | 切换「翻车 Prompt vs Tech Lead Prompt」对比，带学员演练审校清单与测试先行 |
| `42–50 min` | **参考实现验收** | IDE | 切 `-Dlab.mode=solution` 跑全绿，挑 2 个最核心代码片段左右分屏对比 Diff |
| `50–60 min` | **高频追问 & 总结** | 课件 | 选 2–3 道「面试官连环追问」，先引导口述，再点开 `??? success` 收尾复盘 |

### 90 分钟深度工作坊节奏（带学员动手改代码）

- 在上述第 30 分钟后插入 **25 分钟学员动手修复环节**：让学员切到本地 `starter` 包，用自己的 AI 编程工具（Cursor / Copilot / Claude Code / 通义灵码等）编写规约 Prompt 修复 `Starter*` 类，目标是让 `mvn test -pl <lab> -Dlab.mode=starter` 变成全绿！
- 最后 5 分钟抽 1 位学员投屏做 **Live Code Review**，用 [附录 A 扫雷清单](appendix-java-pitfalls.md) 现场点评。

---

## 4. 全 6 讲 Maven Demo 命令速查表（一键复制）

所有命令默认在 `java/` 目录下执行（如果不想记住 `-Dlab.mode=...`，也可以用等效 Profile `-Pstarter` / `-Psolution`）：

| 讲次 & 课件 | Starter 翻车演示命令（红灯） | Solution 验收命令（全绿） | 课堂重点展示的翻车堆栈 |
|---|---|---|---|
| [第 1 讲 · 状态机与幂等](01-order-state-machine.md) | `mvn test -pl lab01-order-state-machine -Dlab.mode=starter` | `mvn test -pl lab01-order-state-machine -Dlab.mode=solution` | `@Transactional` 自调用不回滚、受检异常脏写、非法状态跃迁 |
| [第 2 讲 · 秒杀并发](02-seckill-concurrency.md) | `mvn test -pl lab02-seckill-concurrency -Dlab.mode=starter` | `mvn test -pl lab02-seckill-concurrency -Dlab.mode=solution` | `synchronized` 在事务内提前释放锁，高并发超卖（库存为负或成交数 > 库存） |
| [第 3 讲 · 异步排障](03-async-bug-triage.md) | `mvn test -pl lab03-async-bug-triage -Dlab.mode=starter` | `mvn test -pl lab03-async-bug-triage -Dlab.mode=solution` | `commonPool` 饥饿超时、事务慢 IO 耗尽 HikariCP、`ThreadLocal` 跨用户串号 |
| [第 4 讲 · 计费与退款](04-pricing-refund-engine.md) | `mvn test -pl lab04-pricing-refund-engine -Dlab.mode=starter` | `mvn test -pl lab04-pricing-refund-engine -Dlab.mode=solution` | `19.99*0.85` 差 1 分、`100/3` 不守恒、`Clock` 零点失效、两轮退款超额 |
| [第 5 讲 · 低内存对账](05-reconciliation-low-mem.md) | `mvn test -pl lab05-reconciliation-low-mem -Dlab.mode=starter` | `mvn test -pl lab05-reconciliation-low-mem -Dlab.mode=solution` | `-Xmx128m` 下 `OutOfMemoryError`、无界队列风险、`shutdownNow()` 丢 Webhook |
| [第 6 讲 · 聚合网关](06-resilient-gateway.md) | `mvn test -pl lab06-resilient-gateway -Dlab.mode=starter` | `mvn test -pl lab06-resilient-gateway -Dlab.mode=solution` | 50 并发穿透下游 50 次、无限流、超时未 `cancel(true)`、降级污染缓存 |

### 课堂「先绿后红」悬念演示模板（通用）

```bash
# 第一步：只跑 PublicTest —— 展示「AI 写的初版连基础测试都过了，看起来很稳」（绿灯）
mvn test -pl <模块名> -Dlab.mode=starter -Dtest='*PublicTest'

# 第二步：只跑 AcceptanceTest —— 展示「一旦进入生产级边界与并发压测，立刻现形」（红灯）
mvn test -pl <模块名> -Dlab.mode=starter -Dtest='*AcceptanceTest'

# 第三步：切换 Solution 模式全量验收 —— 一键全绿
mvn test -pl <模块名> -Dlab.mode=solution
```

---

## 5. IntelliJ IDEA 投屏与实操技巧

1. **字号与极简界面**：
   - 投屏切换 IDEA `View -> Appearance -> Enter Presentation Mode`（或 `Zen Mode`），编辑器字号调至 `18–20pt`，终端字号调至 `16pt` 以上，确保后排学员清晰看见异常堆栈。
2. **高效左右分屏对比**：
   - 讲评阶段同时打开 `Starter*.java`（左）与 `Solution*.java`（右），或直接在 IDEA 右键选中两个文件执行 **`Compare Files`（`Ctrl+D` / `Cmd+D`）**，用 Diff 高亮直击改动核心，比口头翻页高效 3 倍。
3. **在 IDEA 中直接点绿色箭头跑单测（重要！）**：
   - 编辑 JUnit Run Configuration，在 `VM options` 中填入 `-Dlab.mode=starter` 或 `-Dlab.mode=solution`；
   - **第 5 讲特别提醒**：Maven Surefire 会自动注入 `-Xmx128m`，但如果你在 IDEA 里直接右键点击 `ReconciliationAcceptanceTest` 运行，**必须在 IDEA 的 VM options 里手动补上 `-Xmx128m -Dlab.mode=starter`**，否则 IDEA 默认给数 GB 堆内存，Starter 的 OOM 现象将无法复现！
4. **课后一键还原工作区**：
   - 如果课上现场修改了 `starter` 代码演示给学员看，讲完可用以下命令立刻复原干净状态准备下一场课：

```bash
git status
git checkout -- java/
```

---

## 6. 常见课堂突发状况应急表

| 突发状况 | 快速排查与应急动作 |
|---|---|
| **第 5 讲 Starter 居然跑绿了（没报 OOM）** | 八成是在 IDEA 里直接右键跑了单测，忘了配 `-Xmx128m`。立刻改回终端运行 `mvn test -pl lab05-reconciliation-low-mem -Dlab.mode=starter` |
| **投影仪分辨率太低导致表格/代码换行难看** | 按 `P` 确认已开启投屏模式，再用浏览器 `Ctrl -` 缩放到 `90%` 即可恢复单行对齐 |
| **本地 `uvx` 无法联网启动 `mkdocs serve`** | 改用本地已安装的 `mkdocs serve`（或直接打开提前构建好的 `site/index.html` 或在线 GitHub Pages 地址） |
| **学员追问「为什么不升级 Java 17/21 虚拟线程？」** | 顺势回应：Java 8 仍是国内存量社招面试与生产占比极高的基线；即便切到 Java 21 虚拟线程，事务锁顺序、金额守恒、低内存分片、SingleFlight 与降级防污染这些核心工程不变量 **100% 同样成立** |

---

> 返回课程首页：[YData AI Coding 后端社招专题](index.md) ｜ 查阅暗坑汇总：[附录 A · Java AI 十大暗坑速查](appendix-java-pitfalls.md)
