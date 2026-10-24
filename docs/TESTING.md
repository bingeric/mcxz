# 测试策略（TESTING）

> 这份文档回答什么问题：**MCXZ 的测试分几层、每层怎么隔离网络、怎么跑、怎么加新测试、什么情况下测试结果不算数？**

- 构建中的测试任务定义：[`build.gradle.kts`](../build.gradle.kts) 第 64–101 行
- 领域契约（被测对象）：[`docs/ARCHITECTURE.md`](ARCHITECTURE.md) §5
- 提交前的测试要求：[`CONTRIBUTING.md`](../CONTRIBUTING.md) §5

## 1. 现状（必须先知道）

| 事实 | 实测依据 |
|---|---|
| `src/test/java` 有 **37 个测试类 / 418 个测试，全绿** | 2026-10-24 实跑 `gradlew.bat test`，从 `build/test-results/test/TEST-*.xml` 逐个数累加 |
| `src/integrationTest/java` 有 `RealInstallTest`，需要真实网络 | 六次真实安装（五类加载器 + 远古版 1.6.4）全部 PASSED |
| `.\gradlew.bat test` 离线可跑，**不访问网络** | 全部用 fake / 桩驱动；HTTP 相关测试注入 `HttpClientFacade` 或 `MetadataFetcher` 桩 |
| `mcxz.test.offline` 系统属性已由 Gradle 设置（`true` / `false`），但**源码里仍无读取点** | `grep` 只命中 `mcxz.test.gameDir`（`RealInstallTest.java:43`） |

含义：`gradlew test` 通过**确实代表 418 个测试通过**（与早期 `:test NO-SOURCE` 的情况不同）。
但 `mcxz.test.offline` 目前仍是个**只写不读**的属性——它表达的是「`test` 任务应当离线」，
而这条约束现在靠「测试代码本身不联网」来保证，不是靠这个属性强制。

> 未做的事：没有给 `test` 加一个「检测到 socket 就失败」的守卫。若将来要真正强制离线，
> 第一件事是让 `mcxz.test.offline` 起作用（§3）。

## 2. 测试金字塔

从上到下成本递增、数量递减。除最底层外，上层不得重复下层已覆盖的断言。

| 层 | 范围 | 数量级预期 | 网络 | Gradle 任务 | 位置 |
|---|---|---|---|---|---|
| **L1 领域单元测试** | `app.domain` 的不变量：`FileIntegrity` 校验、`LoaderId.fromId`、`DownloadSource` 强制 https、`ErrorType` 的 retryable 语义 | 最多，几十到上百 | **零** | `test` | `src/test/java/io/github/mcxz/app/domain/` |
| **L2 解析测试** | `app.metadata` 用**固定 JSON 样本**解析；`app.source` 的 URL 映射与白名单 | 多 | **零** | `test` | `src/test/java/io/github/mcxz/app/{metadata,source}/` |
| **L3 下载测试** | `app.download` 用**本地 HTTP 服务器**或 `file://` 提供字节流；覆盖 200/404/5xx/重定向/超时/大小不符/哈希不符/取消 | 中 | **仅本机回环** | `test` | `src/test/java/io/github/mcxz/app/download/` |
| **L4 文件系统测试** | `app.filesystem` 的路径逃逸拒绝、冲突检测、暂存区原子提交 | 中 | 零 | `test` | `src/test/java/io/github/mcxz/app/filesystem/` |
| **L5 加载器测试** | `app.loader.*` 用**录制（recorded）的元数据样本**解析版本列表与 profile | 中 | **零** | `test` | `src/test/java/io/github/mcxz/app/loader/` |
| **L6 集成测试** | 真实访问 Mojang / Fabric / Quilt / Forge / NeoForge，真实下载、真实安装 | 少（个位数） | **真实网络** | `integrationTest` | `src/integrationTest/java/...` |

### 2.1 L2：固定 JSON 样本

- 样本放 `src/test/resources/metadata/`，命名能自解释：`version_manifest_v2_minimal.json`、
  `1_20_4_version_json_truncated.json`、`version_json_missing_assetindex.json`。
- **必须提交到仓库**，不得在测试运行时下载。
- 每个样本配一段 `README` 或注释，说明来源 URL、抓取日期、以及**裁剪了什么**
  （例如 assets 列表只留 3 条）。
- 必须覆盖的异常样本：缺字段、字段类型错、额外未知字段、空数组、`null`。
  其中「额外未知字段」对应 `MetadataMapper` 明确配置的
  `FAIL_ON_UNKNOWN_PROPERTIES=false`，是**故意**要能解析成功的用例。

### 2.2 L3：本地 HTTP 服务器

- 用 JDK 自带的 `com.sun.net.httpserver.HttpServer` 绑 `127.0.0.1:0`（端口 0 让系统分配），
  不用第三方 mock 库，避免新增依赖。
- 每个用例显式配置响应：状态码、`Content-Length`、错误的分块、延迟后断开。
- **不要**用 `file://` 测 `FileDownloader`：它对非 https 输入会直接返回 `INTERNAL_ERROR`
  （`HttpFetcher` 实测行为），`file://` 只适合测纯文件读写路径。
- 取消测试：让服务器慢慢吐字节，在 `ProgressListener` 里置 `AtomicBoolean.cancelled`，
  断言返回 `ErrorType.CANCELLED` 且**临时文件已被删除**。

### 2.3 L4：文件系统

- 用 JUnit 的 `@TempDir`，不要写进仓库目录。
- 必测：绝对路径、盘符路径（`C:\x`）、`..` 逃逸、大小写差异、目标已存在、目标只读。

### 2.4 L5：录制的加载器元数据

- 加载器元数据（Fabric `meta.fabricmc.net`、Quilt、Forge/NeoForge maven）**录制成本低**：
  抓一次原始响应存成文件，测试只解析文件。
- 样本中若含会变化的字段（时间戳），测试断言只针对稳定字段。
- **不要在单元测试里请求真实加载器 API**：`meta.fabricmc.net` 在本机实测抖动可达
  138 秒，`maven.neoforged.net` 实测不可达（`docs/DEVELOPMENT_SETUP.md` §8）。

### 2.5 L6：集成测试

- `integrationTest` 任务的配置（实测 `build.gradle.kts` 第 78–101 行）：
  - 独立源集 `integrationTest`，复用 `main` 的输出与 `runtimeClasspath`
  - `timeout = 45 分钟`、`maxHeapSize = 1g`
  - `systemProperty("mcxz.test.offline", "false")`
  - `outputs.upToDateWhen { false }`：**永不 UP-TO-DATE**，每次真跑
  - **未挂到 `check` / `build`**，只能显式调用
- 集成测试必须在**临时目录**里安装，结束时清理；不得写入真实 `.minecraft`。
- 集成测试失败时保留诊断日志，但不允许因为「网络抖动」就自动重跑成绿——
  要么修，要么在报告里注明是环境问题并附证据。

## 3. 离线约束：`mcxz.test.offline`

| 任务 | 属性值 | 允许真实网络 |
|---|---|---|
| `test`（默认；本地与任何未来 CI 都应只跑它） | `mcxz.test.offline=true` | **禁止** |
| `integrationTest` | `mcxz.test.offline=false` | 允许 |

### 3.1 为什么禁止默认测试访问真实网络

| 理由 | 具体后果 |
|---|---|
| **结果不可复现** | `meta.fabricmc.net` 实测抖动可达 138 秒；同样的提交在好网络与坏网络下结论不同，红灯无法定位问题。 |
| **CI 会红得毫无意义** | `maven.neoforged.net` 在本机实测不可达。任何依赖它的默认测试都会永久红。 |
| **被上游变更污染** | Mojang 随时改 manifest 字段。测试应验证**我们的解析器**，不是验证上游今天有没有改格式。 |
| **会掩盖真实网络问题** | 网络失败与代码失败混在一起，无法区分 `TIMEOUT` 是 bug 还是环境。 |
| **速度与费用** | 默认测试必须能在几秒内跑完，才可能被反复执行。 |
| **隐私与外部副作用** | 测试不应向第三方暴露任何本机信息，也不该给上游制造无意义的流量。 |

### 3.2 如何让这个属性真正起作用

Gradle 只负责**设置**属性，读取要由测试侧做。建议的最小实现（新增文件，不在本文件授权范围内，
由对应任务的负责人实现）：

1. 在 `src/test/java/.../TestEnvironment.java` 提供
   `static boolean offline()`，读 `System.getProperty("mcxz.test.offline", "true")`。
2. 所有可能触网的测试用 `@EnabledIf` 或 `Assumptions.assumeTrue(TestEnvironment.offline())` 之外的
   方式**显式取反**——即**默认测试根本不写触网代码**，而不是写了再跳过。
3. `src/integrationTest` 的测试用 `Assumptions.assumeFalse(TestEnvironment.offline())`
   保护，确保被误挂到 `test` 任务时不会真跑。

> **反模式**：写一个会真连网的测试，在 `offline=true` 时 `assumeTrue` 跳过它。
> 这会让「被跳过的测试」看起来像通过。正确做法是**触网代码只存在于 `integrationTest` 源集**。

## 4. 失败测试的处理规则（硬性）

| 禁止 | 为什么 |
|---|---|
| 用 `@Disabled` / `@Ignore` 让失败测试消失 | 等于删除证据 |
| 用 `Assumptions` 把失败变成 skipped | skipped 在报告里与 passed 混在一起，容易误读为通过 |
| 放宽断言直到通过（例如把 `assertEquals` 改成 `assertNotNull`） | 丢失了原本要守的不变量 |
| 在交接里把 skipped/NO-SOURCE 写成「测试通过」 | 违反 `AGENTS.md` §2.2 与 §5 的诚信要求 |
| 用 `try { ... } catch (Exception e) {}` 让测试不抛 | 与 AGENTS.md 禁止的「吞异常」同类 |

正确做法：

- 失败 → 修代码，或**证明断言本身是错的**并说明理由后再改断言。
- 确实暂时无法修（例如依赖尚未实现）→ 测试**不写**，改为在
  [`docs/agents/WORK_BOARD.md`](agents/WORK_BOARD.md) 记一条待办，交接里写「未实现，无测试」。
- 任何 `@Disabled` 都必须在交接里逐条列出原因与解除条件，且需要 Lead 同意。
- 报告结果时贴**真实输出行**，例如 `:test NO-SOURCE`、`tests completed, 3 failed`，
  不要只写「跑过了」。

## 5. 如何运行

```powershell
# 默认：离线单元测试（不访问真实网络）
.\gradlew.bat test

# 全部检查（当前等于 test + 编译告警门禁 -Werror）
.\gradlew.bat check

# 构建（含 check）
.\gradlew.bat build

# 真实网络集成测试（显式执行，最长 45 分钟，永不 UP-TO-DATE）
.\gradlew.bat integrationTest
```

```bash
# Linux / macOS 同理
./gradlew test
./gradlew check
./gradlew build
./gradlew integrationTest
```

受限网络/无法写 `~/.gradle` 时，先设 `GRADLE_USER_HOME`（见 `gradle.properties` 注释）：

```powershell
$env:GRADLE_USER_HOME = 'D:\mcxz\.bootstrap\gradle-home'
.\gradlew.bat --offline test
```

单跑一个测试类：

```powershell
.\gradlew.bat test --tests "io.github.mcxz.app.domain.FileIntegrityTest"
```

## 6. 如何加一个新测试

1. **确认层级**：能写成 L1/L2 的，不要写成 L5/L6。
2. **确认位置**：`src/test/java/<与被测类相同的包>`；集成测试放 `src/integrationTest/java/...`。
3. **准备样本**：需要外部数据时先落成 `src/test/resources/` 里的固定文件并注释来源与日期。
4. **先写失败断言**（能复现 bug 或表达不变量），再改代码。
5. **确认不触网**：搜一遍代码里没有 `HttpClient.send`、`HttpFetcher`、真实域名。
6. **实跑**：`.\gradlew.bat test --tests "<全限定类名>"`，贴真实输出。
7. **交接**：在交接文档写清「新增了哪个测试、验证了什么不变量、实跑结果」。
8. 若涉及新依赖（如 mock 库），先走 [`docs/LICENSING.md`](LICENSING.md) §2 的准入流程——
   **不要为了写测试随手加一个 mock 框架**。

必须覆盖的失败路径清单（来自 `CONTRIBUTING.md` §5，逐项确认有人认领）：

| 类别 | 场景 | 应落在哪层 |
|---|---|---|
| 传输 | 超时、404、5xx、重定向、镜像不可用 | L3 |
| 完整性 | 哈希不符、大小不符 | L3 |
| 解析 | 版本 JSON 缺字段、额外字段、空列表 | L2 |
| 状态 | 取消、重试 | L3 |
| 文件系统 | 目标目录不存在、不可写、已有文件冲突 | L4 |
| 路径安全 | 绝对路径、`..` 逃逸 | L4 |

## 7. 手工验收清单

自动化测试**不能**替代以下验收。每项必须有人真实执行并在发布说明或交接里记录结果。

### 7.1 GUI 冒烟

- [ ] `.\gradlew.bat run` 能启动窗口，无异常栈
- [ ] 版本列表能加载（真实网络；离线时给出可读错误而非空白）
- [ ] 切换加载器类型时版本下拉联动正确
- [ ] 目标目录选择器能选目录，非法路径给出明确提示
- [ ] 点击「开始安装」后进度可见，取消按钮能中断且 UI 不卡死
- [ ] 安装失败时**不显示成功**（失败安全）

### 7.2 真实安装

- [ ] Vanilla 安装到临时目录，产物含 `versions/<id>/<id>.json` 与 `<id>.jar`
- [ ] Fabric 安装成功且 profile 指向正确的原版版本
- [ ] Quilt 安装成功
- [ ] Forge 安装成功（安装器子进程非 0 退出时要正确失败）
- [ ] NeoForge 安装成功
- [ ] 断网/切换镜像后重试能恢复，不产生半成品
- [ ] 安装中途取消后，目标目录无残留暂存文件

### 7.3 启动器识别（人工，负责人：user）

- [ ] HMCL 打开该游戏目录，能看到并启动安装出的版本
- [ ] PCL 同上
- [ ] 记录启动器名称与版本号，作为「启动器兼容验证」状态的证据
      （该状态须落到 `docs/LAUNCHER_COMPATIBILITY.md`——**文件尚未创建**，见 §8）
- [ ] 在完成上述验证之前，README 与发布说明**不得宣称启动器兼容**

> 「未验证」只能写成「未验证」。`README.md` 的四级状态语义（设计支持 / 实现完成 /
> 真实安装验证 / 启动器兼容验证）不得越级。

## 8. 待确认事项

| 项 | 状态 |
|---|---|
| 是否存在 CI（如 GitHub Actions），以及是否只跑 `test` | 待确认（负责人：lead）——`DEVELOPMENT_SETUP.md` §8 写「CI 只跑 test」，但仓库里**没有**任何 CI 配置文件 |
| GUI 是否提供 `javafxRun` 任务 | ✅ 已定：没有该任务，GUI 用 `run`（`application` 插件提供）；`AGENTS.md` §4、`README.md` 与 `DEVELOPMENT_SETUP.md` §5 已全部更正，并在 §5 补了 `dist` 打包任务 |
| 打包产物是否有测试覆盖 | ⚪ 部分：`dist` 的 jar 与 exe 只做过**人工冒烟**（见 [`RELEASING.md`](RELEASING.md) §3.0 的实测表），没有自动化测试——exe 是 C# 产物，`test` 任务不覆盖它 |
| 集成测试的样本录制规范（是否统一放 `src/integrationTest/resources/`） | 待确认（负责人：lead） |
| mock 库是否允许引入（当前方案是用 JDK 自带 `HttpServer`，不新增依赖） | 待确认（负责人：lead） |
| `src/test/` 与 `src/integrationTest/` 尚无任务卡声明文件所有权 | 待确认（负责人：lead）——见 [`docs/agents/FILE_OWNERSHIP.md`](agents/FILE_OWNERSHIP.md) §6 |
