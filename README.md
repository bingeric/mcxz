# MCXZ — Minecraft Java Edition 安装器

把原版 Minecraft 与 Fabric / Quilt / Forge / NeoForge 装进**你自己选定的游戏目录**，
生成标准版本目录结构，交给 HMCL、PCL 等现有启动器识别并启动。

[![CI](https://github.com/bingeric/mcxz/actions/workflows/ci.yml/badge.svg)](https://github.com/bingeric/mcxz/actions/workflows/ci.yml)
[![License: GPL-3.0-only](https://img.shields.io/badge/license-GPL--3.0--only-blue)](LICENSE)
![Java 21](https://img.shields.io/badge/Java-21%20LTS-orange)
![Platform](https://img.shields.io/badge/platform-Windows%20(verified)%20%7C%20Linux%20%7C%20macOS-lightgrey)

> **MCXZ 不是启动器。** 它不登录账号、不启动游戏、不提供模组市场。

## 它做什么 / 不做什么

| ✅ 做 | ❌ 不做 |
|---|---|
| 浏览 Minecraft 版本清单（正式版 / 快照 / 远古版 / 愚人节版 / 全部，当前清单 **920** 个版本） | 微软 / OAuth 账号认证 |
| 安装原版客户端：版本 JSON、客户端 JAR、Libraries、Assets | 启动游戏、管理启动参数 |
| 安装 Fabric / Quilt / Forge / NeoForge，可选伴生 API | 内置模组市场、整合包导入 |
| 写入**任意**目标目录（不假设 `.minecraft`） | 服务器端安装、云同步 |
| 官方源 / 镜像源三档策略，失败自动回退 | 提供任何游戏内容 |
| 校验通过才报告成功 | 未验证就宣称支持 |

**边界很明确**：MCXZ 负责「把文件装对」，启动器负责「把游戏跑起来」；两者只通过磁盘上的标准版本目录交接。

## 界面

中文与英文两套界面，语言设置会持久保存；**日志行始终是英文**，见「设计要点」。

![MCXZ 中文界面](docs/images/ui-zh.png)

*中文界面（简体中文）：五个版本选项卡带实时计数，合计 920 个版本*

![MCXZ English interface](docs/images/ui-en.png)

*English UI*

![MCXZ 日志窗口](docs/images/ui-log-zh.png)

*日志窗口（独立窗口，从 视图 → 查看日志 打开）：界面是中文，日志行固定英文*

## 下载与运行

发布页：<https://github.com/bingeric/mcxz/releases>

| 产物 | 体积 | 平台 | 说明 |
|---|---|---|---|
| `mcxz.jar` | ~11.9 MB | **Windows**（发布版） | 自包含 fat jar，依赖已全部打进去。需要 **JDK 21**：`java -jar mcxz.jar` |
| `MCXZ.exe` | ~11.9 MB | **仅 Windows** | 单文件启动器，jar 已内嵌，双击即用。**不自带 JRE**，需要机器上装有 Java 21 |

> **关于「跨平台」**：源码是跨平台的（只用 `Path` / `Files`，JavaFX 与 Gradle 均跨平台），
> 但**发布出来的 `mcxz.jar` 只含构建平台的 JavaFX 原生库**——本项目在 Windows 上构建，
> 内含 Windows 原生库，因此在 Linux / macOS 上不能直接用。请**在该平台从源码构建**
> （`./gradlew dist` 会自动挑选对应平台的 classifier），只需 JDK 21。
> **Linux / macOS 的构建与运行尚未在本机验证**，见
> [`docs/DEVELOPMENT_SETUP.md`](docs/DEVELOPMENT_SETUP.md) §7。

### 关于 `MCXZ.exe`

- **Java 查找顺序**：`<exe 所在目录>\runtime\bin` → `%JAVA_HOME%\bin` → `PATH`。
  把一份 JRE 放到 exe 旁边的 `runtime\` 里即可实现「免安装 Java」。
- **jar 解压位置**：首次启动把内嵌 jar 解压到 `%LOCALAPPDATA%\MCXZ\app\<stamp>\`，
  之后复用。该位置不可写时依次回退到 `%TEMP%\MCXZ\app` 和 exe 同目录的 `MCXZ-data\`。
- 若 exe 旁边放有 `mcxz.jar`，**磁盘上的那份优先**于内嵌版本。
- `MCXZ.exe` **没有代码签名**，Windows 可能弹出 SmartScreen 提示。源码公开，可自行构建。

其他平台用 `java -jar mcxz.jar`，但**必须先在该平台自行构建**（见上方说明）。
运行时环境要求只有一条：**JDK 21**（`java -version` 应显示 21.x）。

## 使用流程

1. **选游戏目录**——例如你 HMCL / PCL 正在用的 `.minecraft`，或任意空目录。
2. **选版本**——选项卡切换「正式版 / 快照 / 远古版 / 愚人节版 / 全部」，可搜索（如 `1.21`）。
3. **选加载器**——Vanilla 跳过此步；其余四个再选一个加载器版本。
4. **可选伴生 API**——Fabric 对应 Fabric API，Quilt 对应 Quilted Fabric API；
   复选框默认勾选，且只在该加载器为该游戏版本发布了 API 时才显示。
5. **可选下载源**——自动选择（推荐）/ 优先官方源 / 优先镜像源。
6. **开始安装**——可观察进度、可取消；未通过校验不会报成功。
7. **用启动器打开**——在 HMCL / PCL 中把游戏目录指向该目录，选择生成的版本。

**日志窗口**：菜单栏 **视图 → 查看日志**（View → Show log）打开，是一个独立窗口。
主窗口不再显示日志面板，表单因此拿到全部高度；关掉日志窗口不影响安装。
日志同时写入 `<配置目录>/logs/mcxz.log`（Windows 下即 `%APPDATA%\MCXZ\logs\mcxz.log`），
单文件超过 **4 MB** 轮转，保留 3 代。

## 技术栈

| 层 | 选型 |
|---|---|
| 语言 | **Java 21 LTS** |
| 界面 | **JavaFX 21.0.6**（classpath + 平台 classifier jar，不上模块路径） |
| 构建 | **Gradle Wrapper 8.14.3**（无需预装 Gradle） |
| JSON | **Jackson 2.18.2** |
| HTTP | **`java.net.http`**（JDK 自带，不引入第三方 HTTP 客户端） |
| 测试 | **JUnit 5** |
| 打包 | `dist`：fat jar + .NET Framework `csc` 编译的单文件 exe |

JavaFX 走 classpath 而不是模块路径，是为了能打进一个 fat jar——这也是 `McxzLauncher`
不直接继承 `Application` 的原因。JavaFX 需要按平台定制的原生库，`build.gradle.kts`
在构建时按当前 OS 与架构选择 classifier（`win` / `linux` / `linux-aarch64` /
`mac` / `mac-aarch64`），因此**产物与构建平台绑定**。选型理由见
[`docs/adr/0002-jdk-and-ui-stack.md`](docs/adr/0002-jdk-and-ui-stack.md)。

## 从源码构建

环境：**JDK 21**。仓库自带 Gradle Wrapper（8.14.3），无需预装 Gradle。

```powershell
# Windows
.\gradlew.bat test      # 单元测试：37 个 suite / 418 个测试，离线可跑
.\gradlew.bat check     # 全部检查
.\gradlew.bat build     # 构建
.\gradlew.bat run       # 直接启动 GUI
.\gradlew.bat dist      # 产出 dist\mcxz.jar + dist\MCXZ.exe
```

```bash
# Linux / macOS
./gradlew test
./gradlew check
./gradlew build
./gradlew dist
```

- `dist` 在非 Windows 平台只产出 `dist/mcxz.jar`——`MCXZ.exe` 由 .NET Framework 自带的
  `csc.exe` 编译，**只能**在 Windows 上构建。
- `integrationTest` **会访问真实网络**并下载数百 MB 的游戏文件，耗时以十分钟计，
  因此**不纳入** `check` / `build`，也不在 CI 中运行。需要时手动执行：

  ```powershell
  .\gradlew.bat integrationTest
  ```

- 当前质量闸门：**37 个测试套件 / 418 个测试 / 0 失败**，`check` 与 `build -x integrationTest` 均为绿。
- 环境搭建与排错见 [`docs/DEVELOPMENT_SETUP.md`](docs/DEVELOPMENT_SETUP.md)。

### 自动构建与发布

仓库带两条 GitHub Actions（`.github/workflows/`）：

| workflow | 触发 | 做什么 |
|---|---|---|
| `ci.yml` | push 到 `main`、PR、手动 | `.\gradlew.bat check`（37 suite / 418 测试），并上传测试报告 |
| `release.yml` | 推 `v*` tag、手动 | `clean build` → `dist` → 写 `SHA256SUMS.txt` → 发 GitHub Release（附件为 `mcxz.jar`、`MCXZ.exe`、`SHA256SUMS.txt`） |

发一个版本的完整动作：

```powershell
# 1. 按 docs/RELEASING.md §1 改好版本号并提交
git tag v0.1.0
git push origin v0.1.0     # 推 tag 即触发 release.yml
```

手动触发（`workflow_dispatch`）不会覆盖正式版本：没有 tag 时它会合成
`v0.0.0-build.<run_number>` 并标为 **prerelease**，只用来验证流水线。

**两条 workflow 都还没有在真实 GitHub 上跑过**（本机无网络）：文件在本地做过 YAML 解析、
结构断言与内嵌脚本试跑，但触发与各 action 的真实行为未经验证。
`integrationTest` 真实安装**不在 CI 里**——它要下载数百 MB、耗时以十分钟计且依赖第三方端点，
发布前手动跑。详见 [`docs/RELEASING.md`](docs/RELEASING.md) §2.5。

## 常见问题

**在 Linux / macOS 上跑不起来 / 报 JavaFX 原生库错误。**
发布版 `mcxz.jar` 只含 Windows 的 JavaFX 原生库。请在该平台从源码构建：
`./gradlew dist` 会按当前 OS/架构挑选对应的 JavaFX classifier。参考
[`docs/DEVELOPMENT_SETUP.md`](docs/DEVELOPMENT_SETUP.md) §7——Linux 与 macOS 目前尚未在本机验证。

**双击 `MCXZ.exe` 没反应 / 报找不到 Java。**
exe 不自带 JRE。按 `<exe 目录>\runtime\bin` → `%JAVA_HOME%\bin` → `PATH` 的顺序找 Java 21。
最省事的做法：装一个 JDK 21 并确认 `java -version` 输出 21.x。

**版本列表加载不出来。**
换一个下载源试试（自动 → 优先镜像源）。某些网络下厂商主机会挂死，
日志窗口里能看到具体是哪个 host 超时。

**安装「成功」了，但启动器里没有这个版本。**
先确认启动器指向的目录与安装目录是同一个。日志里最后一行会打印落盘的版本 `id`，
该 `id` 必须与 `versions/<目录名>` 一致——不一致本身就是失败，不会报告成功。

**SmartScreen 报警。**
`MCXZ.exe` 没有代码签名。可以只用 `mcxz.jar`，或者从源码构建自己的副本。

## 支持矩阵

| 加载器 | 实现完成 | 真实安装验证 | 启动器识别验证 |
|---|:---:|---|---|
| Vanilla（原版） | ✅ | ✅ MC 1.20.1 | ✅ HMCL + PCL |
| Fabric | ✅ | ✅ 0.20.1 + MC 1.20.1（含 Fabric API） | ✅ HMCL + PCL |
| Quilt | ✅ | ✅ 0.20.0-beta.9 + MC 1.20.1（含 Quilted Fabric API） | ✅ HMCL + PCL |
| Forge | ✅ | ✅ 47.4.28 + MC 1.20.1 | ✅ HMCL + PCL |
| NeoForge | ✅ | ✅ 21.1.264 + MC 1.21.1 | ✅ HMCL + PCL |
| 远古版 | ✅ | ✅ 1.6.4（资源物化到 `assets/virtual/`） | — |

**这些结论的准确范围**：共 **6 次**端到端真实安装（五个加载器 + 远古版 1.6.4），
每次都在独立空目录中跑完「下载 → 校验 → processor → 验证 → 落盘」。
用户已确认这些目录能在 **HMCL 与 PCL** 中打开。

**但这不是矩阵结论**：验证覆盖的是上述这几个具体目录，**未记录启动器版本号**，
也没有逐格核对「所有加载器 × 所有游戏版本 × 所有启动器版本」。不对后者作任何宣称。

**未验证的部分**：

- Minecraft 26.3 需要 Java 25，**未安装、未启动**。
- 1.14.4 需要 Java 8，**未做端到端测试**。
- `jpackage` 打包路线**未验证**；当前对外分发的是 `dist` 产物。
- `MCXZ.exe` 仅 Windows，且没有代码签名。

四档状态的严格定义与逐条证据见
[`docs/LOADER_SUPPORT_MATRIX.md`](docs/LOADER_SUPPORT_MATRIX.md) 与
[`docs/LAUNCHER_COMPATIBILITY.md`](docs/LAUNCHER_COMPATIBILITY.md)。

## 设计要点

- **只改写已验证的镜像前缀。** 镜像不是「把域名换掉」：BMCLAPI 与 CreeperHost 各自只对
  若干精确的 host/path 前缀生效，表外主机原样放行。未知源一律安全失败，绝不猜。
  修复元数据候选顺序后，Fabric 版本列表从 **61.6 秒**降到 **2.3 秒**。
- **失败安全是构造出来的，不是承诺。** 文件未下载完成、大小对不上、SHA-1/SHA-256 校验失败、
  版本 JSON 的 `id` 与目录名不一致——任何一条成立都不会报告成功，也不会把版本标记为可用。
- **一套下载系统服务所有加载器。** 并发、重试、停滞看门狗、镜像回退、临时文件与校验
  只有一份实现；加载器只负责元数据与安装语义。每个游戏目录还有锁文件，防止两个安装互相破坏。
- **一个 logger，两个出口。** 界面看到的行与文件里写的行由同一个 `RedactingLogger` 产生，
  UI 与日志文件在结构上不可能不一致。
- **界面双语，日志固定英文。** 界面文案跟随设置（可跟随系统），日志行**永远是英文**——
  这样贴进 issue 时任何人都能读懂，也能被稳定地 grep 与比对。两者不一致是刻意的。

## 项目结构

| 路径 | 内容 |
|---|---|
| `src/main/java/io/github/mcxz/app/` | 主代码：`ui`、`application`、`domain`、`source`、`metadata`、`download`、`filesystem`、`loader`、`logging`、`i18n`、`runtime` |
| `src/test/java/` | 单元测试（离线可跑，37 个 suite / 418 个测试） |
| `src/integrationTest/java/` | 真实网络集成测试，手动执行，不随 `check` 运行 |
| `docs/` | 架构、流程、来源策略、测试、发布等文档，含 `docs/adr/` 与 `docs/agents/` |
| `packaging/windows/` | `McxzLauncher.cs`，`MCXZ.exe` 的单文件启动器源码 |
| `gradle/` | Gradle Wrapper 与版本目录 |
| `.github/workflows/` | GitHub Actions：`ci.yml`（push / PR 跑 `check`）、`release.yml`（推 `v*` tag 自动构建并发布 Release） |

## 文档索引

| 文档 | 内容 |
|---|---|
| [`docs/ARCHITECTURE.md`](docs/ARCHITECTURE.md) | 模块边界、依赖方向、关键流程 |
| [`docs/DEVELOPMENT_SETUP.md`](docs/DEVELOPMENT_SETUP.md) | 从零搭环境、构建、运行、排错 |
| [`docs/INSTALLATION_PIPELINE.md`](docs/INSTALLATION_PIPELINE.md) | 从版本查询到落盘验证的完整流水线 |
| [`docs/SOURCES_AND_MIRRORS.md`](docs/SOURCES_AND_MIRRORS.md) | 十个下载源、镜像路由表、已确认的缺口 |
| [`docs/LOADER_SUPPORT_MATRIX.md`](docs/LOADER_SUPPORT_MATRIX.md) | 各加载器 × 版本的支持状态与证据 |
| [`docs/LAUNCHER_COMPATIBILITY.md`](docs/LAUNCHER_COMPATIBILITY.md) | HMCL / PCL 兼容性实测记录与边界 |
| [`docs/ERROR_HANDLING_AND_LOGGING.md`](docs/ERROR_HANDLING_AND_LOGGING.md) | 错误码、可重试性、日志与隐私 |
| [`docs/TESTING.md`](docs/TESTING.md) | 测试策略与运行方法 |
| [`docs/RELEASING.md`](docs/RELEASING.md) | 版本号、打包（含 `dist`）、发布、回滚 |
| [`docs/LICENSING.md`](docs/LICENSING.md) | 许可证政策与依赖准入规则 |
| [`docs/THIRD_PARTY_CODE.md`](docs/THIRD_PARTY_CODE.md) | 外部代码来源追溯（含「仅参考设计」清单） |
| [`docs/adr/`](docs/adr/) | 架构决策记录 |
| [`docs/agents/`](docs/agents/) | 协作看板、任务与交接模板 |
| [`CONTRIBUTING.md`](CONTRIBUTING.md) | 提交规则、代码风格、评审要求 |
| [`AGENTS.md`](AGENTS.md) | 所有 Agent / 协作者的强制入口规则 |
| [`THIRD_PARTY_NOTICES.md`](THIRD_PARTY_NOTICES.md) | 第三方组件与许可证清单 |
| [`THANKS.md`](THANKS.md) | 致谢：第三方库、数据源与镜像、参考项目、贡献者 |

## 致谢

这个工具站在别人的基础设施上：Mojang 的元数据、五个加载器项目的仓库、
BMCLAPI 与 CreeperHost 的镜像。完整名单与许可证说明见 [`THANKS.md`](THANKS.md)。

## 许可证

本项目以 **GPL-3.0-only** 发布，全文见 [`LICENSE`](LICENSE)。
第三方组件与代码来源声明见 [`THIRD_PARTY_NOTICES.md`](THIRD_PARTY_NOTICES.md)、
[`docs/LICENSING.md`](docs/LICENSING.md) 与 [`docs/THIRD_PARTY_CODE.md`](docs/THIRD_PARTY_CODE.md)。

> 本项目在**设计层面**参考了 HMCL、Prism Launcher 等开源启动器的公开行为，
> 但**不包含**其源代码（见 `docs/THIRD_PARTY_CODE.md`）。
> 本项目与 HMCL、PCL、Prism Launcher 均无隶属关系，不使用其名称或标识。

## 免责声明

Minecraft 是 Mojang Studios 的商标。MCXZ 是独立第三方工具，**与 Mojang、Microsoft 无隶属关系**。
本项目不提供任何游戏内容，只下载官方公开发布的元数据与文件；请遵守 Minecraft 最终用户许可协议。
