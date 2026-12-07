# AGENTS.md — 所有 Agent 的入口规则

> 本文件是任何 Agent（包括人类协作者）在本仓库开始工作前的**强制阅读入口**。
> 中文为说明语言；类名、API 名、命令、路径保留英文。

## 0. 项目一句话

轻量、跨平台、带 GUI 的 **Minecraft Java Edition 安装工具**：把原版 Minecraft、
Fabric / Quilt / Forge / NeoForge、整合包（Modrinth `.mrpack` / CurseForge `.zip`）
以及 Modrinth 社区资源（模组、光影、材质包）安装到**用户指定的游戏目录**，让 HMCL、PCL 等现有
启动器能够识别并启动它。**它不是启动器**：不做账号认证、不启动游戏。

- 许可证：**GPL-3.0-only**（见 `LICENSE`、`docs/adr/0001-license-and-code-provenance.md`）
- 技术栈：Java 21 LTS · JavaFX · Gradle Wrapper · Jackson · `java.net.http` · JUnit 5

## 1. 开工前必读（按顺序）

1. `README.md` — 项目做什么、不做什么、如何构建运行
2. `AGENTS.md`（本文件）— 强制规则
3. `docs/ARCHITECTURE.md` — 模块边界与依赖方向
4. `docs/DEVELOPMENT_SETUP.md` — 环境、命令、排错
5. `docs/agents/WORK_BOARD.md` — 当前任务、负责人、文件所有权
6. 你被分配的任务卡（`docs/agents/tasks/TASK-XXX.md`）

目标是：**15 分钟内**能说清"项目干什么、代码在哪、怎么测、现在在做什么"。

## 2. 硬性规则（违反即返工）

### 2.1 开工前
- 先执行 `git status`，**不得覆盖用户已有的未提交改动**。
- 先读 `docs/agents/WORK_BOARD.md`，确认你的任务状态为 `In Progress` 且负责人是你。
- **只改你被授权的文件**。发现自己需要动共享文件（见 §2.3）时，先联系 Lead，不要直接改。
- 不许创建空 package、一行转发类、或为了"看起来完整"而建的占位实现。

### 2.2 开发中
- 只改任务范围内内容：**不做无关重构、全文件格式化、批量改名、顺手升级依赖**。
- 发现共享契约不够用时：写清理由 + 兼容方案 → 交给 Lead 决定。**禁止静默破坏契约**。
- 任何新行为必须有测试；修 bug 的改动必须带能复现该 bug 的回归测试。
- 禁止以下"作弊"：
  - 空实现 / 硬编码成功 / 吞异常 / 随机返回假版本 / 校验失败也当成功
  - `catch (Exception e) {}` 后继续正常流程
  - 在 UI、日志、测试里输出访问令牌、用户名目录等敏感信息
  - 在测试里访问真实外部网络（默认 CI 必须离线可跑）

### 2.3 共享文件（只有 Lead 可改）

`build.gradle.kts`、`settings.gradle.kts`、`gradle/libs.versions.toml`、
`app.domain` 包内所有契约类型、`AGENTS.md`、`docs/ARCHITECTURE.md`、
`docs/agents/WORK_BOARD.md`、`docs/agents/FILE_OWNERSHIP.md`、`LICENSE`。

需要变更时：在 `docs/agents/WORK_BOARD.md` 提"契约变更请求"，由 Lead 集成。

## 3. 架构约束（摘自 ARCHITECTURE，速记版）

- **UI 不得直接**拼 URL、解析 Minecraft JSON、执行安装器、做文件校验。
- **一套下载系统**服务所有加载器；加载器只负责元数据与安装语义。
- **来源解析集中在 `app.source`**；禁止在 UI / loader 内写镜像映射规则。
- **禁止无条件域名替换**：只对已验证的 host/path 做映射，未知一律安全失败。
- **失败安全**：未校验、未完成、未验证时不得显示成功，不得标记版本可用。
- 跨平台：只用 `Path` / `Files`，禁止手拼路径分隔符或假定大小写规则。

## 4. 常用命令

```powershell
# Windows
.\gradlew.bat test        # 单元测试
.\gradlew.bat check       # 全部检查
.\gradlew.bat build       # 构建
.\gradlew.bat run         # 启动 GUI
.\gradlew.bat dist        # 产出 dist\mcxz.jar + dist\MCXZ.exe

# Linux / macOS
./gradlew test
./gradlew check
./gradlew build
```

**合并前必须实际运行** `test` / `check` / `build`，并报告真实结果。
没运行的测试必须明确写"未运行"，**不许把未运行写成通过**。

## 5. 交接格式

每个任务完成时，按 `docs/agents/HANDOFF_TEMPLATE.md` 写交接，并更新
`docs/agents/WORK_BOARD.md` 状态。交接必须包含：

1. 做了什么、为什么这样做
2. 修改/新增了哪些文件
3. 采用的接口、数据格式与关键决策
4. 执行过哪些命令或测试，**逐项真实结果**；未执行的要明确写"未运行"
5. 已知限制、待解决问题、潜在风险、后续推荐任务
6. 需要其他 Agent 配合的事项

## 6. 许可证与代码来源（强制）

- 项目整体 **GPL-3.0-only**。新增依赖前检查：许可证、维护状态、与 GPL 的兼容性。
- 复用/改编外部代码（尤其是 HMCL）必须：
  1. 确认具体文件、commit/tag、文件头与适用附加条款（HMCL 有 GPLv3 §7 附加要求）
  2. 保留原版权与许可声明，注明修改
  3. 更新 `docs/THIRD_PARTY_CODE.md` 与 `THIRD_PARTY_NOTICES.md`
  4. 发行时产品名称/版本与 HMCL 明确区分
- **许可证不明或有冲突风险 → 立即停止引入并上报 Lead**，不要自行猜测。
- 仅参考设计而未复制代码时，也在 `docs/THIRD_PARTY_CODE.md` 记录参考的模块与思路。

## 7. 禁止事项速查

| 禁止 | 原因 |
|---|---|
| 在 UI 里写 HTTP / 安装逻辑 | 违反分层 |
| 在 loader 里写镜像映射 | 来源策略必须集中 |
| 无条件替换 URL 域名 | 会破坏未验证资源 |
| 校验失败当成功 | 失败安全原则 |
| 未验证就宣称"支持某版本/某启动器" | 禁止虚假兼容性宣称 |
| 跳过或伪造测试结果 | 交接诚信 |
| 私自升级依赖 / 改许可证 | 共享文件，需 Lead 审批 |
