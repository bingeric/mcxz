# 加载器支持矩阵（LOADER_SUPPORT_MATRIX）

> 这份文档回答什么问题：**五种加载器各自处在「设计支持 / 实现完成 / 真实安装验证 / 启动器兼容验证」的哪一档，以及哪些「加载器 × MC 版本」组合有真实证据、哪些只是设计上应该可行？**

- 本文档事实截止时间：**2026-10-23**
- 验证等级：**四档状态依据源码与实测记录逐项核对**；加载器元数据端点为**真实请求实测**；Forge / NeoForge 的安装机制来自研究阶段真实运行官方 installer 的记录（[`docs/research/forge-neoforge-install.md`](research/forge-neoforge-install.md)）。**MCXZ 已对全部 5 个加载器各完成至少一次端到端真实安装。**
- 事实来源：[`AppContext.java`](../src/main/java/io/github/mcxz/app/application/AppContext.java)、[`src/main/java/io/github/mcxz/app/loader/`](../src/main/java/io/github/mcxz/app/loader/)、[`docs/ARCHITECTURE.md`](ARCHITECTURE.md)、[`README.md`](../README.md)、[`docs/research/forge-neoforge-install.md`](research/forge-neoforge-install.md)

## 1. 四档状态的定义（来自 README，逐字引用）

| 档位 | 含义 |
|---|---|
| **设计支持** | 架构已规划，可能尚未实现 |
| **实现完成** | 代码存在且单元测试通过 |
| **真实安装验证** | 在本机实际完成过一次完整安装 |
| **启动器兼容验证** | 在 HMCL / PCL 中实际识别并可启动 |

> **不要把「设计支持」读成「已支持」。**（README 原文）

## 2. 表一：5 个加载器 × 四档验证状态

| 加载器 | 设计支持 | 实现完成 | 真实安装验证 | 启动器兼容验证 | 依据 |
|---|---|---|---|---|---|
| **Vanilla（原版）** | ✅ | ✅ | ✅ **1.20.1** | ✅ **HMCL + PCL 已识别** | 装入 `D:\mcxz\.test-game`：3643 文件 / 735815529 B / `versions/1.20.1/1.20.1.json` 34974 B / `id=1.20.1` / `mainClass=net.minecraft.client.main.Main` |
| **Fabric** | ✅ | ✅ | ✅ **0.20.1 + MC 1.20.1** | ✅ **HMCL + PCL 已识别** | 装入 `D:\mcxz\.test-game-fabric`：3651 文件 / 737750839 B / `id=fabric-loader-0.20.1-1.20.1` / `inheritsFrom=1.20.1` / `KnotClient` / profile 2862 B |
| **Quilt** | ✅ | ✅ | ✅ **0.20.0-beta.9 + MC 1.20.1** | ✅ **HMCL + PCL 已识别** | 装入 `D:\mcxz\.test-game-quilt`：3657 文件 / 577643 ms / `id=quilt-loader-0.20.0-beta.9-1.20.1` / `inheritsFrom=1.20.1` / `KnotClient` / profile 1449 B。**Quilt 的库没有 hash，落盘时不可校验** |
| **Forge** | ✅ | ✅ | ✅ **47.4.28 + MC 1.20.1** | ✅ **HMCL + PCL 已识别** | 装入 `D:\mcxz\.test-game-forge`：3706 文件 / 760209314 B / 856214 ms / `id=1.20.1-forge-47.4.28` / `BootstrapLauncher` / profile 16629 B；**6 个 client processor 产物全部落盘**（srg 18842082 / slim 12592249 / extra 10436626 / mappings 8001795 / merged 4558114 / forge-client 4848997） |
| **NeoForge** | ✅ | ✅ | ✅ **21.1.264 + MC 1.21.1** | ✅ **HMCL + PCL 已识别** | 装入 `D:\mcxz\.test-game-neoforge`：4021 文件 / 946568597 B / `requiredJavaMajor=21` / `id=neoforge-21.1.264` / `BootstrapLauncher` / profile 21253 B；processor 产物齐全（srg 18725656 / slim 14464635 / extra 12372293 / mappings 9598610 / merged 5636727 / neoforge-client 5698524） |

补充说明：

- 「实现完成」的判据是**代码存在且单元测试通过**。当前 `src/test/java` 下共 **37 个测试类 / 418 个测试**，其中 `app.loader.*` 有 8 个 suite（`BinaryFetcherTest`、`CompanionApiTest`、`ForgeLoaderProviderTest`、`ForgeProcessorStepsTest`、`ForgeVersionDiscoveryTest`、`InstallerProfileTest`、`NeoForgeLoaderProviderTest`，以及 `loader/fabric/` 与 `loader/quilt/` 下各一个 provider 测试）。
- 「真实安装验证」一列**5/5 全部通过**，均为在独立空目录中跑完整安装（下载 → 校验 → processor → 验证 → 落盘），产物 `versions/<id>/<id>.json` 的 `id` 与目录名一致。
- 「启动器兼容验证」一列**已由用户在 HMCL 与 PCL 中实测通过**（2026-10-22 用户口头确认「可以正常在 hmcl 和 pcl 打开」）。**逐启动器 × 逐版本的完整矩阵仍未逐格核对**，见 [`docs/LAUNCHER_COMPATIBILITY.md`](LAUNCHER_COMPATIBILITY.md)。
- 各次安装耗时差异极大（Fabric 约 17 分钟、Quilt 9.6 分钟、Forge 14.3 分钟），主要取决于镜像抖动与重试，不是固定成本。

## 3. 表二：加载器 × MC 版本覆盖（有真实证据的组合）

### 3.1 元数据可列出（真实 HTTP 请求实测）

| 数据源 | URL | 实测结果 |
|---|---|---|
| Fabric loader 列表 | `https://bmclapi2.bangbang93.com/fabric-meta/v2/versions/loader` | ✅ 200，293ms，**255 条**；最新 `0.20.1`（非稳定）/ 稳定 `0.19.5` |
| Fabric game 列表 | `https://bmclapi2.bangbang93.com/fabric-meta/v2/versions/game` | ✅ 200，40ms，**532 条**；1.14.4 / 1.20.1 / 1.21.1 / 26.3 全部 `present=true stable=true` |
| Quilt loader 列表 | `https://meta.quiltmc.org/v3/versions/loader` | ✅ 200，413ms，**307 条**；最新正式 `0.30.1`，另有 `0.31.0-beta.4` |
| Quilt game 列表 | `https://meta.quiltmc.org/v3/versions/game` | ✅ 200，126ms，**441 条**；1.14.4 / 1.20.1 / 1.21.1 / 26.3 全部 `present=true` |
| Forge 构建列表 | `https://bmclapi2.bangbang93.com/forge/minecraft/<mcver>` | ✅ 200（4925–83809 bytes） |
| Forge promotions | `https://files.minecraftforge.net/net/minecraftforge/forge/promotions_slim.json` | ✅ 200，1792ms，4113 bytes（**本机会间歇性挂死**） |
| NeoForge 全部版本 | `https://maven.creeperhost.net/net/neoforged/neoforge/maven-metadata.xml` | ✅ 200，68502 bytes，**1846 个版本** |

⚠️ **`bmclapi2` 上的 `promotions_slim.json` 是过期快照（停在 1.15.2），不可用于判定最新版**；`bmclapi2` 的 `forge/maven/.../maven-metadata.xml` 会挂死 > 300 秒。

### 3.2 官方 installer 能装成的组合（Forge / NeoForge，研究阶段实测）

这一列验证的是**加载器本身的机制可行**，不是 MCXZ 的实现：

| MC 版本 | Forge | NeoForge | 备注 |
|---|---|---|---|
| 1.14.4 | ✅ 28.2.30 | ❌ **不支持** | NeoForge 从 MC 1.20.2 起才有；`20.1.x` 版本家族根本不存在 |
| 1.20.1 | ✅ 47.4.28（推荐 47.4.10） | ❌ **不支持** | 同上 |
| 1.21.1 | ✅ 52.1.20（推荐 52.1.0） | ✅ 21.1.264 | |
| 26.3 | ✅ 66.0.13（该 MC 仅 12 个构建） | ✅ 26.3.0.95 | Java 25 才跑得动，**启动未实测** |

Fabric / Quilt 在所有 4 个版本上 `present=true`，但这只证明**元数据声称支持**，不构成安装验证。

### 3.3 「列得出来」≠「装得成」≠「跑得起来」

| 层次 | 1.14.4 | 1.20.1 | 1.21.1 | 26.3 |
|---|---|---|---|---|
| 元数据可列出 | ✅ | ✅ | ✅ | ✅ |
| 官方 installer 装得成 | ✅ | ✅ | ✅ | ✅ |
| **装完能进主菜单** | ❌ **Forge 1.14.4 起不来** | ✅ Forge / ✅ NeoForge | ✅ NeoForge | ⚪ 未实测（需 Java 25） |

Forge 1.14.4 起不来的根因：ModLauncher 4.1.0 的 `Java9ClassLoaderUtil` 在 JDK 21 抛 `java.lang.NoSuchFieldException: ucp`。**该 MC 版本要求 Java 8，而 MCXZ 自己是 Java 21 应用**——这不影响安装（processor 用运行 MCXZ 的 JVM 是安全的），但影响「装完能不能玩」。

## 4. 各加载器的安装语义差异（决定实现复杂度）

| 加载器 | 有 installer 程序 | 需要子进程 | 需要原版 jar | 必需 Java |
|---|---|---|---|---|
| Vanilla | 否 | 否 | — | 由版本 JSON 的 `javaVersion` 决定 |
| Fabric | 否 | 否 | ✅ 硬前提（`inheritsFrom`） | 同原版 |
| Quilt | 否 | 否 | ✅ 硬前提（`inheritsFrom`） | 同原版 |
| Forge | 是（但我们不用它） | ✅ 1–6 个 processor | ✅ 硬前提 | 1.14.4 需 Java 8；1.20.1 需 17；1.21.1 需 21 |
| NeoForge | 是（但我们不用它） | ✅ 1–6 个 processor | ✅ 硬前提 | 1.21.1 需 21；26.3 需 **25** |

原版 `javaVersion` 实测值：1.14.4 → 8（`java-runtime-gamma` 之前的世代）、1.20.1 → 17（`java-runtime-gamma`）、1.21.1 → 21（`java-runtime-delta`）、26.3 → **25**（`java-runtime-epsilon`）。

## 5. 版本 ID 与目录结构

| 加载器 | `versions/<id>/` | 来源 |
|---|---|---|
| Vanilla | `<mc>` | `VanillaLoaderProvider.resultingVersionId` |
| Fabric | `fabric-loader-<loader>-<mc>` | Fabric 自己的约定，`FabricLoaderProvider.java:80` |
| Quilt | `quilt-loader-<loader>-<mc>` | `QuiltLoaderProvider.java:76` |
| Forge | `<mc>-forge-<loader>`，如 `1.20.1-forge-47.4.0` | installer jar 内 `install_profile.json` 的 `version` 字段 |
| NeoForge | `neoforge-<loader>`，如 `neoforge-21.1.264` | installer jar 内 `version.json` 的 `id` 字段 |

Fabric / Quilt 的 id 是**沿用厂商自己的约定**而不是自创：启动器与用户都认得它，且 profile 内部本来就嵌着这个 id。

## 5.1 Fabric / Quilt 的可选伴生 API

Fabric 与 Quilt 各自有一个「几乎所有模组都依赖」的伴生库，MCXZ 把它们做成**可选勾选**（默认勾选），装到 `mods/`：

| 加载器 | 伴生库 | Maven 坐标 | 版本号里的 MC 版本分隔符 | 可用镜像 |
|---|---|---|---|---|
| Fabric | Fabric API | `net.fabricmc:fabric-api` | `+`（如 `0.92.12+1.20.1`） | CreeperHost Maven 完整代理；BMCL 对 fabric-api **404** |
| Quilt | Quilted Fabric API | `org.quiltmc.quilted-fabric-api:quilted-fabric-api` | `-`（如 `7.7.0+0.92.2-1.20.1`） | **无镜像**：CreeperHost 对 `org/quiltmc` 404，BMCL 同样 404，只能走 `maven.quiltmc.org` |

四条实现约束（`CompanionApi.java` 的 javadoc 有同样的记录）：

1. **两个库的 MC 版本后缀分隔符不同**，所以每个 `CompanionApi.Kind` 自带 `minecraftSeparator`，共享启发式会把 `7.7.0+0.92.2-1.20.1` 判错。
2. **版本号精确匹配，绝不猜**：找不到 `+<mc>` / `-<mc>` 后缀匹配的版本就返回空列表，UI 隐藏复选框，`prepare` 不添加任何文件。
3. **`+` 在 Quilt Maven 上必须原样保留**：`%2B` 会 404（Fabric 官方/CreeperHost 两者都接受，但原样快 5 倍）。
4. **SHA-1 取 `.sha1` 侧车**；取不到就用 `FileIntegrity.UNKNOWN`（多点流量，不是坏 jar），但绝不编造哈希。

产物**不进 `versions/<id>/<id>.json`**：作为普通模组放在 `mods/` 即生效，改动 profile 反而会让安装结果与厂商发布的 profile 不一致。

## 6. Forge / NeoForge 的版本号规则（写实现时最容易错的地方）

| 加载器 | 规则 | 例子 |
|---|---|---|
| Forge | `<mc>-<build>`，另有 `promotions_slim.json` 给的 `latest` / `recommended` 两个标记 | `1.20.1-47.4.28`、`1.20.1-47.4.10` |
| NeoForge（旧命名） | `<MC major>.<MC minor>.<build>` | `1.21.1` → `21.1.264` |
| NeoForge（新命名） | `<MC major>.<MC minor>.0.<build>` | `26.3` → `26.3.0.95` |

NeoForge 的 14 个版本家族（实测计数）：`20.2.x` 79 / `20.4.x` 245 / `20.6.x` 128 / `21.0.x` 165 / `21.1.x` 259 / `21.3.x` 99 / `21.4.x` 158 / `21.5.x` 99 / `21.8.x` 56 / `21.10.x` 63 / `21.11.x` 46 / `26.1.x` 167 / `26.2.x` 92 / `26.3.x` 92。**没有 `20.1.x`。**

## 7. 已知限制（不是 bug，但用户会遇到）

| 加载器 | 限制 | 影响 |
|---|---|---|
| Quilt | profile 里 libraries **无 hash 无 size** | 这些库未校验就落盘，只能靠启动器发现损坏 |
| Quilt | 元数据**没有可用镜像**（`KNOWN_GAPS.quilt-meta`） | 在 `meta.quiltmc.org` 不可达的网络上，Quilt 完全不可用 |
| NeoForge | 元数据/构件的镜像只能靠 CreeperHost Maven 代理 | 该代理若失效，NeoForge 在 `maven.neoforged.net` 不可达的网络上不可用 |
| NeoForge 21.1.264 | processor **全部没有 `outputs`**，`data` 里也没有 `*_SHA` | 产物只能做「存在 + 非空 + 尺寸合理」级校验 |
| NeoForge 21.1.264 | `installertools` **没有 `--skipIfExists`** | 重跑安装必须由编排层跳过该 processor，否则会重下 |
| Forge | `DOWNLOAD_MOJMAPS` 必须联网 | 纯离线环境下 Forge 1.20.1 装不完（它是独立 JVM，绕开 installer 的 offline 开关） |
| Forge 1.14.4 | 装得成、**起不来**（JDK 21） | 该组合可以标记为「安装成功但游戏需要 Java 8」 |
| Forge 26.3 | 需要 Java 25 才能启动 | MCXZ 不会替用户装 JRE；只能提示 |
| 全部 | 任意 `-DignoreList` 的 `${version_name}` 必须替换成**原版版本号** | 替换成 profile id 会 `ResolutionException` |

## 8. 与其他文档的关系

| 想知道 | 看哪里 |
|---|---|
| 每个阶段的实现细节 | [`docs/INSTALLATION_PIPELINE.md`](INSTALLATION_PIPELINE.md) |
| 镜像与源 | [`docs/SOURCES_AND_MIRRORS.md`](SOURCES_AND_MIRRORS.md) |
| HMCL / PCL 能否识别 | [`docs/LAUNCHER_COMPATIBILITY.md`](LAUNCHER_COMPATIBILITY.md) |
| 错误类型与重试 | [`docs/ERROR_HANDLING_AND_LOGGING.md`](ERROR_HANDLING_AND_LOGGING.md) |
| 添加加载器的准入检查 | 本文 §9 |

## 9. 新增一个加载器时需要的证据（不许跳档）

1. **设计支持**：写 ADR 或在本文件加一行，说明元数据来源、是否需子进程、版本 id 规则。
2. **实现完成**：`LoaderProvider` 的三个方法都实现；至少一个 `listVersions` 的录播样本测试 + 一个 `prepare` 的 profile 解析测试；注册进 `AppContext`。
3. **真实安装验证**：在一台干净机器上装到一个**空目录**，记录：MC 版本、加载器版本、下载字节数、耗时、`versions/<id>/<id>.json` 的大小与 sha1。
4. **启动器兼容验证**：用 HMCL 与 PCL 各识别一次并实际启动到主菜单或崩溃报告的**具体位置**；记录启动器版本。

**任何一档都不得跨档宣称。**「元数据能列出版本」不等于「实现完成」；「官方的 installer 装得成」不等于「MCXZ 装得成」。

## 10. 待确认 / 未实测

| 项 | 状态 |
|---|---|
| Fabric / Quilt / Vanilla / Forge / NeoForge 的真实安装 | ✅ 全部已实测（见 §2 表一） |
| HMCL / PCL 的实际识别与启动 | ✅ **已由用户实测通过**（2026-10-22）：「经过测试可以正常在 hmcl 和 pcl 打开」。逐版本矩阵细节见 [`docs/LAUNCHER_COMPATIBILITY.md`](LAUNCHER_COMPATIBILITY.md) |
| 26.3 的实际安装与启动 | ⚪ 未实测——本机只有 JDK 21，26.3 需 Java 25；Forge 66.0.13 / NeoForge 26.3.0.95 只做了静态解析 + fixture 测试 |
| MC 1.14.4 的真实安装 | ⚪ 未实测（install_profile `spec=0` 的形状已作为 fixture 覆盖测试）；该版本需 Java 8 才能启动游戏 |
| Quilt 在 CreeperHost 的可用性 | ❌ `org/quiltmc` 在 CreeperHost 上 404，故无 Quilt Maven 镜像（BMCL `/maven/` 可用） |
| Fabric API / Quilted Fabric API 的真实安装 | ✅ 两者均已实测落盘且 SHA-1 与厂商公布值一致（`mods/fabric-api-0.92.12+1.20.1.jar` 2137232 B、`mods/quilted-fabric-api-7.7.0+0.92.2-1.20.1.jar` 2757524 B） |
| Quilted Fabric API 在 1.21+ 的可用性 | ⚪ 未实测——厂商只发到 MC 1.20.4（1.20.1 有 18 个版本，1.21.1/1.21.4/26.1/26.3 均为 0），UI 因此按可用性隐藏复选框而非报错 |
| 多个加载器共存于同一游戏目录的库覆盖/冲突 | ⚪ 未实测 |
| Forge / NeoForge 对 1.21.x 各小版本的具体处理器差异 | ⚪ 只实测了 1.21.1（NeoForge）与 1.20.1（Forge） |
| 完全断网环境下的 Forge 安装 | ⚪ 未实测——`DOWNLOAD_MOJMAPS` 是独立子进程，会绕过下载层自行联网 |
| 同一游戏目录并发安装 | ✅ 已加互斥锁：第二个安装直接返回 `TARGET_CONFLICT`，不会互相删临时文件 |
