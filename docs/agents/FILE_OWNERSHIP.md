# 文件所有权表（FILE_OWNERSHIP）

> 这份文档回答什么问题：**仓库里每个路径归谁写？两个 Agent 想写同一个文件时谁说了算？发生冲突怎么处理？**

- 规则来源：[`AGENTS.md`](../../AGENTS.md) §2.3（共享文件只有 Lead 可改）
- 任务派发：[`TASK_TEMPLATE.md`](TASK_TEMPLATE.md) §3
- 当前任务与状态：[`WORK_BOARD.md`](WORK_BOARD.md)
- 完工交接：[`HANDOFF_TEMPLATE.md`](HANDOFF_TEMPLATE.md)

> **本文件在当前阶段由 Lead 拥有**（`AGENTS.md` §2.3 把 `docs/agents/FILE_OWNERSHIP.md`
> 列为 Lead 独占的共享文件）。本次由 Lead 指派 `docs-writer` 代写初版，
> **后续修改必须回到 Lead**。

## 1. 总则

1. **一个路径，一个 owner。** 这不是建议，是准入条件。
2. **读权限全开，写权限按表。** 任何 Agent 都可以读全仓库；只能写自己名下的路径。
3. **本表未列出的路径 = 默认归 Lead。** 新目录在创建的同时必须进本表。
4. **重叠即冲突**（§4）。发现重叠不得「先写了再说」。
5. 出现需要越界写入的情况，走 §5 流程：**先联系 Lead，不得强行写入。**

## 2. 角色与写入范围

| 角色 | 拥有的路径 | 说明 |
|---|---|---|
| **lead** | 全部构建文件、根文档（除 §3 列出的 8 个文件外）、`src/**`、`docs/ARCHITECTURE.md`、`docs/agents/WORK_BOARD.md`、`docs/adr/**`、`docs/DEVELOPMENT_SETUP.md`、`docs/agents/FILE_OWNERSHIP.md`、`LICENSE`、本表未列的一切 | 唯一可以改共享契约与构建的人 |
| **docs-writer** | 仅 §3 列出的 8 个文件 | 严禁写 `src/**`、构建文件、`AGENTS.md`、`README.md`、`docs/ARCHITECTURE.md`、`docs/agents/WORK_BOARD.md` |
| **loader-researcher** | `docs/research/**`（**该目录尚未创建**） | 只产出研究结论，不改 `src/**`，不改上表任何文档 |
| **user** | 外部 HMCL/PCL 环境、`docs/LAUNCHER_COMPATIBILITY.md` 的验证结论（结论由 Lead 落盘） | 负责人级验收，不做代码写入 |

## 3. 逐路径归属表（按当前实际目录树）

标注：**L** = lead，**D** = docs-writer，**R** = loader-researcher。

### 3.1 根目录文件

| 路径 | Owner | 备注 |
|---|---|---|
| `.gitignore` | L | T-001 范围 |
| `AGENTS.md` | **L** | 共享文件（`AGENTS.md` §2.3），禁止他人写 |
| `build.gradle.kts` | **L** | 共享文件，构建与版本号唯一手改点 |
| `CONTRIBUTING.md` | L | |
| `LICENSE` | **L** | GPL-3.0 全文 674 行，不得修改 |
| `README.md` | **L** | 用户明确要求 docs-writer 不得改 |
| `THIRD_PARTY_NOTICES.md` | **D** | 本次新建 |
| `settings.gradle.kts` | **L** | 共享文件 |
| `gradlew` / `gradlew.bat` | L | 生成物，除升级 Wrapper 外不改 |
| `gradle.properties` | L | 构建参数 |
| `gradle/libs.versions.toml` | **L** | 共享文件；**当前未被 `build.gradle.kts` 引用** |
| `gradle/wrapper/gradle-wrapper.jar` | L | `.gitignore` 已显式保留 |
| `gradle/wrapper/gradle-wrapper.properties` | L | Gradle 8.14.3 |
| `forge-1.20.1-47.4.0-installer.jar.log` | L | 临时日志（1189 字节）；已被 `.gitignore` 的 `*.log` 规则忽略，不出现在 `git status` 中，**不应提交** |

### 3.2 `docs/`

| 路径 | Owner | 备注 |
|---|---|---|
| `docs/ARCHITECTURE.md` | **L** | 共享文件 |
| `docs/DEVELOPMENT_SETUP.md` | L | |
| `docs/LICENSING.md` | **D** | 本次新建 |
| `docs/RELEASING.md` | **D** | 本次新建 |
| `docs/TESTING.md` | **D** | 本次新建 |
| `docs/THIRD_PARTY_CODE.md` | **D** | 本次新建 |
| `docs/INSTALLATION_PIPELINE.md` | L | **尚未创建**（`README.md` 索引已引用） |
| `docs/SOURCES_AND_MIRRORS.md` | L | **尚未创建**（同上） |
| `docs/LOADER_SUPPORT_MATRIX.md` | L | **尚未创建**；`WORK_BOARD.md` T-014 归属 lead |
| `docs/LAUNCHER_COMPATIBILITY.md` | L | **尚未创建**；需 user 提供验证结论 |
| `docs/ERROR_HANDLING_AND_LOGGING.md` | L | **尚未创建**（同上） |
| `docs/adr/` 下全部文件 | **L** | ADR 只能由 Lead 新增/修改 |
| `docs/agents/WORK_BOARD.md` | **L** | 共享文件 |
| `docs/agents/FILE_OWNERSHIP.md` | **L**（初版由 D 代写） | 本文件 |
| `docs/agents/TASK_TEMPLATE.md` | **D** | 本次新建 |
| `docs/agents/HANDOFF_TEMPLATE.md` | **D** | 本次新建 |
| `docs/agents/tasks/` | L | **尚未创建**，被 `AGENTS.md` §1 与 `WORK_BOARD.md` 引用 |
| `docs/agents/handoffs/` | L | **尚未创建**，被 `WORK_BOARD.md` 第 50 行引用 |
| `docs/research/`（全部） | **R** | loader-researcher 独占；**尚未创建** |

### 3.3 源码与测试

| 路径 | Owner | 备注 |
|---|---|---|
| `src/main/java/io/github/mcxz/app/domain/` | **L** | `AGENTS.md` §2.3 明示：`app.domain` 契约类型为共享文件 |
| `src/main/java/io/github/mcxz/app/source/` | L | T-004 |
| `src/main/java/io/github/mcxz/app/filesystem/` | L | T-005 |
| `src/main/java/io/github/mcxz/app/metadata/` | L | T-006 |
| `src/main/java/io/github/mcxz/app/download/` | L | T-007 |
| `src/main/java/io/github/mcxz/app/loader/`（含 `vanilla/` 等子包） | L | T-008 / T-009 / T-010 |
| `src/main/java/io/github/mcxz/app/logging/` | L | 未在 `WORK_BOARD.md` 单列任务，默认归 Lead |
| `src/main/java/io/github/mcxz/app/application/` | L | T-011；**尚未创建** |
| `src/main/java/io/github/mcxz/app/runtime/` | L | `ARCHITECTURE.md` §3 列出但**尚未创建** |
| `src/main/java/io/github/mcxz/app/ui/` | L | T-012；**尚未创建** |
| `src/main/resources/`（全部） | L | **尚未创建**（`processResources` 实测 `NO-SOURCE`） |
| `src/test/`（全部） | 对应被测包的 owner；未创建任务卡时默认 L | **尚未创建**；`TESTING.md` §6 有加测试流程 |
| `src/integrationTest/`（全部） | 同上 | **尚未创建** |
| `.test-game/` | L | `WORK_BOARD.md` T-014；已被 `.gitignore` 忽略 |
| `build/`、`.gradle/`、`.bootstrap/`、`dist/`、`jpackage-out/` | 无（均为构建/缓存产物） | 已被 `.gitignore` 忽略，不应提交 |

> **`src/test/` 与 `src/integrationTest/` 的归属**：`WORK_BOARD.md` 现有任务卡
> 「文件所有权」列都只写了 `src/main/...`，没有一张卡声明测试目录。
> 这是当前表结构的一个**空白**，见 §6 待确认。

## 4. 「重叠 = 冲突」的判定与处理

### 4.1 什么算重叠

| 情形 | 是否冲突 | 理由 |
|---|---|---|
| 两个 owner 的路径完全相同 | ✅ 冲突 | 直接重叠 |
| 一方持目录前缀 `src/main/java/io/github/mcxz/app/download/`，另一方持其中某个文件 | ✅ 冲突 | 目录所有者已覆盖该文件 |
| 两个路径在文件系统上指向同一文件（如 `docs/../README.md`） | ✅ 冲突 | 归一化后相同 |
| 一方只读、另一方写 | ❌ 不冲突 | 只读不属于「文件所有权」 |
| 两个 owner 分别持有相邻但不重叠的目录 | ❌ 不冲突 | |
| 一方写代码、另一方写该代码的文档 | ❌ 不冲突，但需同步 | 见 §4.3 |
| Owner 在表里写「视需要」的兜底路径 | ✅ 冲突（且是填写错误） | 所有权必须精确 |

判定方法（不接受口头判断，按顺序执行）：

1. 把两个路径都转成**仓库相对路径**并归一化（去掉 `.`、解析 `..`、分隔符统一 `/`）。
2. 若任一路径以 `/` 结尾（目录），则另一路径以该前缀开头即冲突。
3. 若两者相等即冲突。
4. 大小写：Windows 上不区分，判定时**一律按不区分大小写比较**（避免 Linux 上才炸）。

### 4.2 冲突时的处理流程（按顺序，不得跳步）

| 步骤 | 动作 | 谁执行 |
|---|---|---|
| 1 | **停止写入**。已经写了一半的文件不要继续，也不要回滚别人可能已写的部分 | 发现冲突的 Agent |
| 2 | 记录事实：两个 owner、两条路径原文、你原本打算做什么 | 同上 |
| 3 | **联系 Lead**，附上步骤 2 的事实。不要说「我猜可能是冲突」 | 同上 |
| 4 | 等 Lead 裁定：扩权 / 缩小范围 / 另开任务卡 / 调整 owner | Lead |
| 5 | 裁定后由 Lead 更新本表与 `WORK_BOARD.md`，再恢复写入 | Lead |

**禁止**的做法（出现即为违规返工）：

- 「我先写，写完再告诉 Lead」
- 「我加一个临时文件避开冲突」
- 「两个人都写一下，冲突让 git 解决」
- 「我只改一行，不算写那个文件」
- 「文件是我先创建的，所有权就该归我」

### 4.3 代码与文档的同步（不算冲突，但必须协调）

一个 Agent 改了代码行为，另一个 Agent 拥有的文档需要跟着改时：

1. 改代码的 Agent **不得**直接改那段文档。
2. 在交接 §6「需要其他 Agent 配合的事项」里写明：对象、要改哪一节、需要什么信息、是否阻塞。
3. 文档 owner 收到后更新；更新的内容需要代码侧提供事实依据（签名、命令输出、行为）。

已存在的典型耦合点：

| 代码/构建变更 | 需要同步的文档 | 文档 owner |
|---|---|---|
| 新增/升级依赖 | `THIRD_PARTY_NOTICES.md` | docs-writer |
| 复用外部源码 | `docs/THIRD_PARTY_CODE.md` | docs-writer |
| 改测试任务配置或离线策略 | `docs/TESTING.md` | docs-writer |
| 改 `jpackageImage` 或版本号策略 | `docs/RELEASING.md` | docs-writer |
| 新增 `app.*` 包或改依赖方向 | `docs/ARCHITECTURE.md` | lead |
| 增删任务 | `docs/agents/WORK_BOARD.md` | lead |
| 新增/移动文件 | `docs/agents/FILE_OWNERSHIP.md` | lead |

## 5. 越界写入的处理

发现**已经**写入了不属于自己的路径（无论有意无意）：

1. **立即停止**后续写入。
2. **不要 revert**。回滚可能覆盖 Lead 同时进行的改动。
3. 在交接与消息里报告：路径、改了什么、为什么当时认为是自己的。
4. 由 Lead 决定保留 / 回滚 / 合并。
5. 若该路径属于共享文件（`AGENTS.md` §2.3 列出的清单），Lead 必须复核最终内容。

**重复越界 = 流程问题**，需要 Lead 调整任务卡的所有权描述，而不是要求当事人「下次注意」。

## 6. 待确认事项

| 项 | 状态 |
|---|---|
| `docs/research/` 尚未创建，loader-researcher 的写入范围目前无处可落 | 待确认（负责人：lead） |
| `src/test/` 与 `src/integrationTest/` 无任何任务卡声明所有权（`WORK_BOARD.md` 各卡只写 `src/main/...`） | 待确认（负责人：lead） |
| `src/main/java/io/github/mcxz/app/logging/` 与 `app.runtime/` 未在 `WORK_BOARD.md` 单列任务，是否归 Lead | 待确认（负责人：lead） |
| `forge-1.20.1-47.4.0-installer.jar.log` 位于仓库根目录；实测被 `.gitignore` 的 `*.log` 规则忽略（`git status` 中不出现），确认**不会**被提交 | 已核实，无需处理（仍建议用完删除） |
| `docs/agents/tasks/` 与 `docs/agents/handoffs/` 目录尚不存在，但已被多处引用 | 待确认（负责人：lead） |
| `AGENTS.md` §5 要求「并更新 `docs/agents/WORK_BOARD.md` 状态」，但 §2.3 规定该文件只有 Lead 能改——**规则冲突**，需裁定由谁更新状态 | 待确认（负责人：lead） |
| 本文件（`FILE_OWNERSHIP.md`）属 Lead 独占，本次由 docs-writer 代写初版；后续修改权在 Lead | 已注明，无需裁定 |
