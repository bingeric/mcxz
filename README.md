# MCXZ — Minecraft Java Edition 安装器

一个轻量、跨平台、带图形界面的 **Minecraft Java Edition 下载与安装工具**。

它把原版 Minecraft 与模组加载器（Fabric / Quilt / Forge / NeoForge）安装到你指定的  
游戏目录，生成**标准版本目录结构**，使 HMCL、PCL 等现有启动器能够识别并使用它。

> **MCXZ 不是启动器。** 它不管理账号、不启动游戏、不提供模组市场。

## 它做什么 / 不做什么

**做：**

- 查询 Minecraft 版本清单，选择任意正式版/快照
- 安装原版（Vanilla）客户端：版本 JSON、客户端 JAR、Libraries、Assets
- 安装模组加载器：Fabric、Quilt、Forge、NeoForge
- 选择**任意**目标游戏目录（不假设 `.minecraft`）
- 官方源与 BMCLAPI 镜像，按已验证的 host/path 规则映射
- 下载队列：并发、重试、失败切换来源、取消、临时文件与 SHA1 校验
- 生成标准版本目录，供外部启动器使用

**不做（首版明确排除）：**

- 微软/OAuth 账号认证
- 启动游戏、管理启动参数
- 内置模组市场、整合包导入
- 服务器端安装、云同步、复杂账号系统

架构为这些功能留有扩展空间，但**首版不实现**，也不会假装实现。

## 技术栈

| 层    | 选型                         |
| ---- | -------------------------- |
| 语言   | Java 21 LTS                |
| UI   | JavaFX                     |
| 构建   | Gradle Wrapper             |
| JSON | Jackson                    |
| HTTP | `java.net.http.HttpClient` |
| 测试   | JUnit 5                    |
| 打包   | jpackage                   |

## 环境要求

- **JDK 21**（必须）。检查：`java -version` 应显示 21.x
- 首次构建需联网下载 Gradle 与依赖
- 无需预装 Gradle：仓库自带 Wrapper

## 快速开始

```powershell
# Windows
.\gradlew.bat build        # 构建
.\gradlew.bat test         # 运行测试（412 个单元测试，离线可跑）
.\gradlew.bat run          # 启动 GUI
.\gradlew.bat dist         # 产出单文件分发物（见下）
.\gradlew.bat integrationTest  # 真实网络安装验证（耗时长，默认不随 build 运行）
```

```bash
# Linux / macOS
./gradlew build
./gradlew test
./gradlew run
./gradlew dist
./gradlew integrationTest
```

详细环境搭建与排错见 [`docs/DEVELOPMENT_SETUP.md`](docs/DEVELOPMENT_SETUP.md)。

## 打包与分发

```powershell
.\gradlew.bat dist
```

产出到 `dist/`（已在 `.gitignore` 中）：

| 文件 | 用途 |
|---|---|
| `dist/mcxz.jar` | **可执行 fat jar**，内含全部依赖与资源。任何平台的 JDK 21 上 `java -jar mcxz.jar` 即可启动 |
| `dist/MCXZ.exe` | **Windows 单文件启动器**，已把 jar 内嵌。双击即用，不需要 Java 参数、也不需要旁边的 jar |

`MCXZ.exe` 的细节：首次启动把内嵌 jar 解压到 `%LOCALAPPDATA%\MCXZ\app\<stamp>\`（写不进去时依次回退到
`%TEMP%\MCXZ\app` 和 exe 同目录的 `MCXZ-data\`），之后复用；exe 旁边若放有 `mcxz.jar`，**磁盘上的那份优先**；
exe 不含 Java 运行时，按 `<exe目录>\runtime\bin` → `%JAVA_HOME%\bin` → `PATH` 的顺序找 Java。
**`MCXZ.exe` 仅适用于 Windows**；其他平台用 `mcxz.jar`。完整说明见
[`docs/RELEASING.md`](docs/RELEASING.md) §3.0。

## 使用流程

1. 启动 MCXZ
2. 选择 Minecraft 版本（选项卡分「正式版 / 快照 / 远古版 / 愚人节版 / 全部」，可再按关键字搜索）
3. 选择加载器类型与加载器版本（原版则跳过）；选 Fabric / Quilt 时可勾选一并安装 Fabric API / Quilted Fabric API
4. 选择下载源策略（自动选择 / 优先官方源 / 优先镜像源）
5. 选择目标游戏目录（例如你的 HMCL/PCL 使用的 `.minecraft`）
6. 开始安装，观察下载进度，可取消
7. 安装完成后，用你常用的启动器打开该目录，选择生成的版本

界面支持中文与英文（右上角切换，选择会保存）；日志区与日志文件始终是英文。

## 当前支持状态

**状态含义（重要）：**

- **设计支持** — 架构已规划，可能尚未实现
- **实现完成** — 代码存在且单元测试通过
- **真实安装验证** — 在本机实际完成过一次完整安装
- **启动器兼容验证** — 在 HMCL / PCL 中实际识别并可启动

权威矩阵见 [`docs/LOADER_SUPPORT_MATRIX.md`](docs/LOADER_SUPPORT_MATRIX.md) 与  
[`docs/LAUNCHER_COMPATIBILITY.md`](docs/LAUNCHER_COMPATIBILITY.md)。  
**不要把"设计支持"读成"已支持"。**

### 当前实际进度

| 加载器      | 实现完成 | 真实安装验证                      | 启动器兼容验证 |
| -------- | ---- | --------------------------- | ------- |
| Vanilla  | ✅    | ✅ MC 1.20.1                 | ✅ 用户实测  |
| Fabric   | ✅    | ✅ 0.20.1 + MC 1.20.1 + Fabric API | ✅ 用户实测  |
| Quilt    | ✅    | ✅ 0.20.0-beta.9 + MC 1.20.1 + Quilted Fabric API | ✅ 用户实测  |
| Forge    | ✅    | ✅ 47.4.28 + MC 1.20.1       | ✅ 用户实测  |
| NeoForge | ✅    | ✅ 21.1.264 + MC 1.21.1      | ✅ 用户实测  |

「真实安装验证」指在本机空目录中跑完整流程（下载 → 校验 → processor → 验证 → 落盘），  
六次安装（五类加载器 + 远古版 1.6.4）的产物都在仓库外的 `D:\mcxz\.test-game*` 目录中，可直接用启动器打开核对。  

「启动器兼容验证」已由用户于 2026-10-22 实测通过（HMCL 与 PCL 均能识别并打开）。
**边界**：验证的是上表这几个具体目录，未记录启动器版本号，也未逐格覆盖「所有加载器 × 所有 MC 版本 × 所有启动器版本」。不宣称后者的兼容性。


## 文档索引

| 文档                                                                         | 内容                   |
| -------------------------------------------------------------------------- | -------------------- |
| [`AGENTS.md`](AGENTS.md)                                                   | 所有 Agent/协作者的强制入口规则  |
| [`CONTRIBUTING.md`](CONTRIBUTING.md)                                       | 提交规则、代码风格、评审要求       |
| [`docs/ARCHITECTURE.md`](docs/ARCHITECTURE.md)                             | 模块边界、依赖方向、关键流程       |
| [`docs/DEVELOPMENT_SETUP.md`](docs/DEVELOPMENT_SETUP.md)                   | 从零搭环境、构建、运行、排错       |
| [`docs/INSTALLATION_PIPELINE.md`](docs/INSTALLATION_PIPELINE.md)           | 从版本查询到安装验证的完整流水线     |
| [`docs/SOURCES_AND_MIRRORS.md`](docs/SOURCES_AND_MIRRORS.md)               | 官方源/BMCLAPI 规则、映射与回退 |
| [`docs/LOADER_SUPPORT_MATRIX.md`](docs/LOADER_SUPPORT_MATRIX.md)           | 各加载器×版本×平台的支持状态      |
| [`docs/LAUNCHER_COMPATIBILITY.md`](docs/LAUNCHER_COMPATIBILITY.md)         | HMCL / PCL 兼容性实测矩阵   |
| [`docs/ERROR_HANDLING_AND_LOGGING.md`](docs/ERROR_HANDLING_AND_LOGGING.md) | 错误码、可重试性、日志与隐私       |
| [`docs/TESTING.md`](docs/TESTING.md)                                       | 测试策略与运行方法            |
| [`docs/RELEASING.md`](docs/RELEASING.md)                                   | 版本号、打包（含 `dist` 单文件分发）、发布、回滚 |
| [`docs/LICENSING.md`](docs/LICENSING.md)                                   | 许可证与合规规则             |
| [`docs/THIRD_PARTY_CODE.md`](docs/THIRD_PARTY_CODE.md)                     | 外部代码来源追溯             |
| [`docs/adr/`](docs/adr/)                                                   | 架构决策记录               |
| [`docs/agents/WORK_BOARD.md`](docs/agents/WORK_BOARD.md)                   | 多 Agent 任务看板         |

## 许可证

本项目以 **GPL-3.0-only** 发布，全文见 [`LICENSE`](LICENSE)。  
第三方依赖与复用代码的声明见 [`THIRD_PARTY_NOTICES.md`](THIRD_PARTY_NOTICES.md)  
与 [`docs/LICENSING.md`](docs/LICENSING.md)。

> 本项目在**设计上参考**了 HMCL 等开源启动器的公开思路，但除非在  
> `docs/THIRD_PARTY_CODE.md` 中明确记录，**不包含**其源代码。  
> 本项目与 HMCL、PCL 无隶属关系，不使用其名称或标识。

## 免责声明

Minecraft 是 Mojang Studios 的商标。本项目为独立第三方工具，与 Mojang、Microsoft  
无隶属关系。请遵守 Minecraft 最终用户许可协议。本项目不提供任何游戏内容，  
仅下载官方公开发布的元数据与文件。
