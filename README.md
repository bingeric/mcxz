# MCXZ — Minecraft Java Edition 安装器

[![CI](https://github.com/bingeric/mcxz/actions/workflows/ci.yml/badge.svg)](https://github.com/bingeric/mcxz/actions/workflows/ci.yml)
[![License: GPL-3.0-only](https://img.shields.io/badge/license-GPL--3.0--only-blue)](LICENSE)
![Java 21](https://img.shields.io/badge/Java-21%20LTS-orange)
![Platform](https://img.shields.io/badge/platform-Windows%20(verified)%20%7C%20Linux%20%7C%20macOS-lightgrey)

面向 Minecraft Java Edition 的轻量级独立安装工具。可将**原版**或 **Fabric / Quilt / Forge / NeoForge** 装入指定 `.minecraft` 目录，生成规范的版本布局与版本隔离结构，交给 HMCL、PCL2、官方启动器等直接识别与启动。

> **MCXZ 不是启动器。** 它不登录账号、不启动游戏、不提供内置模组市场。

---

## 核心特性

| 能力 | 说明 |
|---|---|
| **五端支持** | 原版 Vanilla、Fabric、Quilt、Forge、NeoForge，支持 Fabric API / Quilted Fabric API 一键附带安装 |
| **规范 `.minecraft` 目录** | 自动在选定目录下创建 `.minecraft`（或复用已有游戏目录），补全 `assets/`、`libraries/`、`versions/` 与非破坏性 `launcher_profiles.json` |
| **多版本共存与版本隔离** | 在同一个 `.minecraft` 中管理多个 MC 版本，支持开启版本隔离（独立 `versions/<id>/mods/`、`saves/`、`config/`、`resourcepacks/`、`shaderpacks/`） |
| **单目录加载器安装** | 安装 Mod 加载器时将原版与加载器元数据合并为自包含版本目录，不再额外生成多余的原版版本条目 |
| **三档下载源与智能回退** | 自动测速 / 优先官方源 / 优先镜像源（BMCLAPI、CreeperHost 等），按白名单前缀精确重写，失败自动回退 |
| **高可靠性与实时反馈** | 实时字节/文件进度展示、卡死看门狗、全阶段可取消（含元数据规划期）、SHA-1/SHA-256 严格校验通过才报告成功 |
| **双语界面与工程级日志** | 简体中文 / English 实时切换并持久化；独立日志窗口（支持复制、清屏、自动滚动、直达日志目录），日志固定英文便于排错 |

---

## 快速开始

### 1. 下载与运行

前往 [GitHub Releases](https://github.com/bingeric/mcxz/releases) 下载最新产物（当前仓库内构建与打包均在 Windows 下验证）：

| 产物 | 体积 | 平台 | 运行方式 |
|---|---|---|---|
| `MCXZ.exe` | ~11.9 MB | **Windows** | 内嵌 `mcxz.jar` 的单文件原生启动器，双击即用（需本机或同级 `runtime\` 目录有 Java 21） |
| `mcxz.jar` | ~11.9 MB | **Windows**（发布版） | 自包含 fat jar，需 JDK 21：`java -jar mcxz.jar` |

> **Linux / macOS 说明**：JavaFX 原生二进制与构建平台绑定。发布页提供的 `mcxz.jar` 仅包含 Windows 原生库；Linux / macOS 用户请在对应系统装好 **JDK 21** 后从源码执行 `./gradlew dist` 构建（尚未在本机实测 Linux / macOS 运行，详见 [`docs/DEVELOPMENT_SETUP.md`](docs/DEVELOPMENT_SETUP.md) §7）。

#### `MCXZ.exe` 运行机制
- **Java 查找顺序**：`<exe 目录>\runtime\bin` → `%JAVA_HOME%\bin` → `PATH`。在 exe 同目录放入精简 JRE 到 `runtime\` 即可免安装使用。
- **解包缓存位置**：首次启动解压内嵌 jar 至 `%LOCALAPPDATA%\MCXZ\app\<stamp>\`（不可写时依次回退至 `%TEMP%\MCXZ\app` 与同目录 `MCXZ-data\`）；若同目录存在独立 `mcxz.jar`，会优先加载磁盘文件。
- `MCXZ.exe` 未签名，Windows SmartScreen 可能会弹出提示；源码完全公开，可随时自编译验证。

### 2. 使用流程

1. **配置游戏目录**：选择任意父文件夹（开启“自动创建 `.minecraft` 子目录”后会自动定位至 `<所选目录>\.minecraft`），或直接选择已有的 `.minecraft`；按需开启**版本隔离**（默认开启）。
2. **挑选 Minecraft 版本**：通过顶部标签（正式版 / 快照 / 远古版 / 愚人节版 / 全部）与搜索框定位目标版本，已安装在当前目录的版本会带“已安装”徽章。
3. **选择加载器与附加 API**：选择 Vanilla 或 Fabric / Quilt / Forge / NeoForge 及对应加载器版本；支持时自动提供 Fabric API / Quilted Fabric API 勾选项（隔离模式下自动放入 `versions/<id>/mods/`）。
4. **选择下载源并安装**：右上角可随时切换下载源策略与界面语言；点击安装后确认摘要，可在规划和下载期间随时取消，校验全部完成后即可在 HMCL / PCL2 中直接打开目录启动。

---

## 界面预览

> 注：当前版本已升级为卡片式分区布局（顶部目录与隔离设置卡、版本列表已安装徽章、安装概览卡、双行进度栏与带工具栏的独立日志窗口）。以下为仓库内保留的早期版本截图参考：

- [中文主界面](docs/images/ui-zh.png) | [English UI](docs/images/ui-en.png) | [独立日志窗口](docs/images/ui-log-zh.png)

---

## 技术栈与架构设计

| 层 | 选型 |
|---|---|
| 语言与运行时 | **Java 21 LTS** |
| UI 框架 | **JavaFX 21.0.6**（classpath 模式 + 平台 classifier，支持高 DPI 自适应缩放） |
| 构建工具 | **Gradle Wrapper 8.14.3**（`-Xlint:all -Xlint:-serial -Werror` 零告警门禁） |
| JSON / HTTP | **Jackson 2.18.2** / JDK 原生 `java.net.http.HttpClient` |
| 测试与打包 | **JUnit 5** / Gradle `fatJar` + .NET Framework `csc` 单文件 exe |

核心工程约束：
- **严格校验不欺骗**：任何文件缺失、体积不匹配、SHA-1/SHA-256 校验失败、处理器未产出目标文件或版本 `id` 不匹配，均拒绝报成功。
- **非破坏性兼容**：自动保留已有 `launcher_profiles.json` 中的账号与配置字段，异常格式会自动备份为 `.bak`；不覆盖其他启动器已有的合法原版元数据。
- **会期级缓存与并发隔离**：支持会话元数据缓存与手动刷新清理；每个目标目录通过锁文件隔离防止并发踩踏。
- **双语 UI + 英文日志**：界面随时支持语言热切换，UI 日志窗与 `<配置目录>/logs/mcxz.log`（4 MB 轮转 × 3 代）共用脱敏英文日志流，方便问题排查与贴入 Issue。

---

## 从源码构建

前置要求：**JDK 21**（仓库自带 Gradle Wrapper 8.14.3，无需预装 Gradle）。

```powershell
# Windows
.\gradlew.bat test      # 运行离线单元测试（39 个套件 / 434 个测试）
.\gradlew.bat check     # 编译（零告警门禁）+ 全部检查
.\gradlew.bat run       # 直接启动 GUI
.\gradlew.bat dist      # 构建 dist\mcxz.jar 与 dist\MCXZ.exe
```

```bash
# Linux / macOS
./gradlew check
./gradlew dist          # 生成 dist/mcxz.jar
```

- `integrationTest` 会访问真实网络并下载数百 MB 文件（超时 45 分钟），不包含在 `check` / `build` 与 CI 中，需手动触发：
  ```powershell
  .\gradlew.bat integrationTest
  ```

---

## 支持状态与验证边界

| 加载器 | 实现完成 | 真实安装验证 | 启动器识别验证 |
|---|:---:|---|---|
| Vanilla（原版） | ✅ | ✅ MC 1.20.1 | ✅ HMCL + PCL |
| Fabric | ✅ | ✅ 0.20.1 + MC 1.20.1（含 Fabric API） | ✅ HMCL + PCL |
| Quilt | ✅ | ✅ 0.20.0-beta.9 + MC 1.20.1（含 Quilted Fabric API） | ✅ HMCL + PCL |
| Forge | ✅ | ✅ 47.4.28 + MC 1.20.1 | ✅ HMCL + PCL |
| NeoForge | ✅ | ✅ 21.1.264 + MC 1.21.1 | ✅ HMCL + PCL |
| 远古版 | ✅ | ✅ 1.6.4（旧版资源物化） | — |

> **验证范围说明**：
> - 上述 6 项真机安装与启动器识别记录来自 [`docs/LAUNCHER_COMPATIBILITY.md`](docs/LAUNCHER_COMPATIBILITY.md) 的阶段性手工实测（未记录具体 HMCL / PCL 版本号）。
> - 近期的单版本合并 JSON、`.minecraft` 版本隔离目录、UI 改版与进度修复均已通过 **39 个套件 / 434 个离线单元测试**（0 失败）与 Windows `dist` 构建；真机联网安装与桌面 GUI 交互建议结合实际游戏环境进一步实测。

---

## 常见问题

- **版本列表或下载缓慢 / 失败**：右上角将下载源从「自动选择」切换为「优先镜像源」或「优先官方源」，并在日志窗口查看具体超时的 host。
- **Linux / macOS 无法运行发布版 `mcxz.jar`**：发布版内嵌 Windows 原生库，请在该平台检出源码后执行 `./gradlew dist` 重新打包。
- **双击 `MCXZ.exe` 提示缺少 Java**：请安装 JDK 21，或将 JRE 放到 `MCXZ.exe` 同级的 `runtime\` 文件夹中。
- **更多更新历史**：见 [`CHANGELOG.md`](CHANGELOG.md)。

---

## 文档索引

| 文档 | 内容 |
|---|---|
| [`CHANGELOG.md`](CHANGELOG.md) | 版本更新日志与 Releases 发布说明 |
| [`docs/ARCHITECTURE.md`](docs/ARCHITECTURE.md) | 模块边界、依赖方向与关键流程 |
| [`docs/INSTALLATION_PIPELINE.md`](docs/INSTALLATION_PIPELINE.md) | 从版本查询到落盘校验的完整流水线 |
| [`docs/LAUNCHER_COMPATIBILITY.md`](docs/LAUNCHER_COMPATIBILITY.md) | HMCL / PCL 兼容性实测记录与边界 |
| [`docs/SOURCES_AND_MIRRORS.md`](docs/SOURCES_AND_MIRRORS.md) | 下载源清单、镜像路由规则与说明 |
| [`docs/RELEASING.md`](docs/RELEASING.md) | 版本号规则、打包与 Release 发布流程 |
| [`CONTRIBUTING.md`](CONTRIBUTING.md) / [`AGENTS.md`](AGENTS.md) | 协作规范、代码要求与架构规则 |

---

## 许可证与免责声明

- 本项目以 **GPL-3.0-only** 开源（见 [`LICENSE`](LICENSE)），第三方依赖声明见 [`THIRD_PARTY_NOTICES.md`](THIRD_PARTY_NOTICES.md) 与 [`THANKS.md`](THANKS.md)。
- 设计层面参考了 HMCL、Prism Launcher 等开源项目的公开目录规范，但**不包含**其源代码，且与 Mojang、Microsoft、HMCL、PCL、Prism Launcher 均无隶属关系。
- Minecraft 是 Mojang Studios 的商标；请遵守 Minecraft 最终用户许可协议（EULA）。
