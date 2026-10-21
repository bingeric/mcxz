# 任务卡模板（TASK_TEMPLATE）

> 这份文档回答什么问题：**怎么给一个 Agent 派活，才能让它不越界、不猜需求、完成时能被客观判定为「做完了」？**

- 落地位置：`docs/agents/tasks/TASK-XXX.md`（**该目录尚未创建**，见 §6 待确认）
- 状态登记处：[`docs/agents/WORK_BOARD.md`](WORK_BOARD.md)
- 文件归属：[`docs/agents/FILE_OWNERSHIP.md`](FILE_OWNERSHIP.md)
- 完工交接：[`docs/agents/HANDOFF_TEMPLATE.md`](HANDOFF_TEMPLATE.md)

## 1. 怎么用

1. 复制 §5 的模板到 `docs/agents/tasks/TASK-<编号>.md`。
2. 填完**所有**字段。**禁止留空**：不适用的字段写「无」，不确定的写「待确认（负责人：lead）」。
3. 在 `WORK_BOARD.md` 增加一行，状态 `Pending`。
4. 认领时状态改为 `In Progress`，负责人字段必须是**单一** Agent 名。
5. 完工时按 `HANDOFF_TEMPLATE.md` 写交接，状态改 `Done`（或 `Review`）。

**一张卡 = 一个可独立验收的产出。** 卡片大到需要两个 Agent 并行时，拆成两张，
用「依赖」字段串起来，不要在一张卡里写两套验收标准。

## 2. 字段说明

| 字段 | 必填 | 写作要求 | 反例 |
|---|---|---|---|
| **任务 ID** | ✅ | `T-<三位数字>`，全局唯一，不复用、不回收 | 复用已 Done 的 T-003 |
| **标题** | ✅ | 一句话，动词开头，含对象 | 「做一些下载相关的东西」 |
| **负责人** | ✅ | **恰好一个** Agent 名（或 `user`）。多负责人 = 无人负责 | `lead / docs-writer` |
| **状态** | ✅ | `Pending` / `In Progress` / `Blocked` / `Review` / `Done` 之一 | 「差不多完成了」 |
| **文件所有权** | ✅ | 逐个列出**将被写入**的路径（文件或目录前缀），见 §3 | 只写「下载模块」 |
| **背景与目标** | ✅ | 为什么做（约束来源）+ 做完之后世界有什么不同（可观察） | 「优化一下架构」 |
| **验收标准** | ✅ | 编号列表，每条**可执行/可验证**，见 §4 | 「代码质量好」 |
| **依赖** | ✅ | 依赖的 T-XXX 编号，或「无」。写明依赖的是**接口**还是**任务完成** | 留空 |
| **禁止事项** | ✅ | 本卡范围内明确不许做的事，见 §4.3 | 留空 |
| **完成时交付物** | ✅ | 文件清单 + 必须附带的证据，见 §4.4 | 「完成即可」 |

## 3. 文件所有权（唯一性要求）

**硬性规则：同一文件在同一时刻只能有一个 owner。** 重叠即冲突，见
[`FILE_OWNERSHIP.md`](FILE_OWNERSHIP.md) §4。

| 要求 | 说明 |
|---|---|
| 唯一性 | 一张卡的「文件所有权」列出的路径，不得与任何其他 `In Progress` 卡重叠 |
| 精确性 | 写具体路径或目录前缀；目录必须带尾部 `/`（如 `src/main/java/io/github/mcxz/app/download/`） |
| 排他 | 不得写「视情况需要」的兜底路径 |
| 共享文件 | `AGENTS.md`、`LICENSE`、`build.gradle.kts`、`settings.gradle.kts`、`gradle/libs.versions.toml`、`app.domain` 契约类型、`docs/ARCHITECTURE.md`、`docs/agents/WORK_BOARD.md`、`docs/agents/FILE_OWNERSHIP.md` **只有 Lead 能改**（`AGENTS.md` §2.3）。若本卡需要改它们，写「需 Lead 变更」并单列一条依赖 |
| 只读范围 | 允许读整个仓库，但只写「文件所有权」列出的路径 |

发现必须改列表外的文件时：**停下来**，在交接或消息里说明「需要改 X、理由 Y」，
由 Lead 决定是扩权还是另开一张卡。**不得先改了再报备。**

## 4. 验收标准与禁止事项怎么写

### 4.1 可执行/可验证（每条必须满足至少一种）

| 类型 | 判定方式 | 示例 |
|---|---|---|
| **命令型** | 贴出命令，任何人复跑得同样结果 | `.\gradlew.bat --offline compileJava` 输出 `BUILD SUCCESSFUL` |
| **断言型** | 有测试名与预期结论 | `FileIntegrityTest.rejectsShortSha1` 通过 |
| **文件型** | 存在性 + 内容特征 | `docs/TESTING.md` 存在，且含「`mcxz.test.offline`」一节 |
| **行为型** | 有明确可操作步骤与预期观察 | 取消下载后 `build/` 下不存在 `.mcxz-staging/` 残留 |
| **人工验收型** | 指定执行人与记录方式（必须写明是谁） | 负责人：user；在 `docs/LAUNCHER_COMPATIBILITY.md` 记录 HMCL 版本与结果 |

**不合格的验收标准**（写这些等于没写）：

- 「代码清晰、可维护」
- 「尽量覆盖各种情况」
- 「行为符合预期」
- 「完成下载模块」
- 「性能良好」（没有阈值）

### 4.2 验收标准写法示例

```markdown
## 验收标准

1. `.\gradlew.bat --offline compileJava` 输出 `BUILD SUCCESSFUL`，无告警（构建已开 `-Werror`）。
2. `src/test/java/io/github/mcxz/app/download/FileDownloaderTest.java` 存在，且以下用例通过：
   - `failsOn404WithNotFound` → 断言 `ErrorType.NOT_FOUND`
   - `failsOnSizeMismatchBeforeWriting` → 断言 `ErrorType.CHECKSUM_MISMATCH` 且 `tempFile` 不存在
   - `cancelDeletesTempFile` → 断言 `ErrorType.CANCELLED` 且临时文件已删除
3. `.\gradlew.bat test --tests "*FileDownloaderTest"` 输出 `BUILD SUCCESSFUL`，贴真实输出。
4. `grep -r "https://" src/test/java/io/github/mcxz/app/download/` 无真实域名（测试只用 `127.0.0.1`）。
5. `docs/TESTING.md` §2.2 描述的本地 HTTP 服务器方式与实际实现一致；
   若不一致，改文档（该文件属 docs-writer，需另开卡）。
```

### 4.3 禁止事项（按卡写，不要只抄通用条款）

通用禁止见 `AGENTS.md` §7。任务卡里要写**这张卡特有**的禁令，例如：

```markdown
## 禁止事项

- 禁止修改 `build.gradle.kts`（新增测试依赖需 Lead 审批）。
- 禁止在 `app.ui` 里直接拼 URL 或解析 Minecraft JSON（违反 `ARCHITECTURE.md` §3）。
- 禁止为通过测试而放宽断言，或用 `@Disabled` 隐藏失败用例。
- 禁止顺手重构 `app.metadata` 的既有类（不属于本卡范围）。
- 禁止引入 mock 框架（用 JDK 自带 `com.sun.net.httpserver.HttpServer`）。
```

### 4.4 完成时交付物

必须列出：**改了哪些文件** + **必须附带的证据**。证据是交接里可以直接引用的事实：

- 实跑命令与真实输出（不是「跑过了」）
- 新增/修改的测试名与结果
- 若做过取舍，说明取舍与被否方案

## 5. 模板正文（复制这一段）

```markdown
# TASK-<编号>：<标题>

| 字段 | 内容 |
|---|---|
| **任务 ID** | T-<三位数字> |
| **标题** | <动词开头，一句话> |
| **负责人** | <单一 Agent 名 或 user> |
| **状态** | Pending |
| **创建日期** | <YYYY-MM-DD> |
| **里程碑** | M<0–6> |

## 文件所有权

> 独占写入范围。与本表之外的文件重叠 = 冲突，见 `docs/agents/FILE_OWNERSHIP.md` §4。

| 路径 | 新建/修改 | 说明 |
|---|---|---|
| `<相对路径或目录/>` | 新建 / 修改 | <一句话> |

**只读依赖**（允许读、不允许写）：
- `<路径>` — <为什么需要读>

**需 Lead 代改的共享文件**（若有，写清要改什么）：
- `<路径>` — <具体变更内容与理由>

## 背景与目标

### 背景
<为什么要做这个任务。引用约束来源：ADR / ARCHITECTURE 章节 / WORK_BOARD 某一行。>

### 目标
<做完之后世界有什么不同。用可观察的陈述，不用「优化」「完善」。>

### 不在本卡范围内
- <明确排除项 1>
- <明确排除项 2>

## 验收标准

<编号列表，每条满足 §4.1 的至少一种类型。至少 3 条，其中至少 1 条是命令型。>

1. 
2. 
3. 

## 依赖

| 依赖对象 | 类型 | 说明 | 状态 |
|---|---|---|---|
| `T-<XXX>` | 任务完成 / 接口契约 / 无需依赖 | <依赖什么，被依赖方未完成时本卡能否开始> | <Pending/Done> |

## 禁止事项

- 
- 

## 完成时交付物

| 交付物 | 类型 | 验收方式 |
|---|---|---|
| `<文件路径>` | 代码 / 文档 / 测试 | <对应验收标准第 N 条> |

**必须附带的证据**：
- [ ] 实跑命令的真实输出（贴原文，含失败行）
- [ ] 新增/修改测试的名称与结果
- [ ] 按 `docs/agents/HANDOFF_TEMPLATE.md` 填写的交接
- [ ] `WORK_BOARD.md` 状态更新（由 Lead 或经 Lead 授权后更新）

## 备注 / 已知风险

<已知风险、待确认项（写「待确认（负责人：lead）」）、与其他卡的耦合点。>
```

## 6. 待确认事项

| 项 | 状态 |
|---|---|
| `docs/agents/tasks/` 目录尚未创建，但 `WORK_BOARD.md` 与 `AGENTS.md` §1 都引用了它 | 待确认（负责人：lead）——本文档不创建该目录（超出授权范围） |
| `docs/agents/handoffs/` 目录同样被引用但不存在 | 待确认（负责人：lead） |
| 任务 ID 编号是否与 `WORK_BOARD.md` 现有 T-001…T-015 连续续号 | 待确认（负责人：lead） |
| 是否需要为每张卡单独一个文件，还是全部写在 `WORK_BOARD.md` 的表格里 | 待确认（负责人：lead） |
