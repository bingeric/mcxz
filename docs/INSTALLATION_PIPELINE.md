# 安装流水线（INSTALLATION_PIPELINE）

> 这份文档回答什么问题：**一次「从选版本到装完」在 MCXZ 里到底经过哪几个阶段、每个阶段由哪个类负责、失败时停在哪一步、Forge / NeoForge 的 processor 具体要跑哪几个？**

- 本文档事实截止时间：**2026-10-23**
- 验证等级：**源码已逐行阅读**（`app.application` / `app.download` / `app.loader` / `app.runtime` / `app.filesystem`）；Forge / NeoForge 的 processor 细节来自研究阶段**真实调用的官方 installer 与字节码**，见 [`docs/research/forge-neoforge-install.md`](research/forge-neoforge-install.md)。**MCXZ 已对五种加载器各完成至少一次端到端真实安装**（§11）。
- 事实来源：[`docs/ARCHITECTURE.md`](ARCHITECTURE.md) §4.1 六步流程、[`Installer.java`](../src/main/java/io/github/mcxz/app/application/Installer.java)、[`InstallPlanner.java`](../src/main/java/io/github/mcxz/app/application/InstallPlanner.java)、[`DownloadEngine.java`](../src/main/java/io/github/mcxz/app/download/DownloadEngine.java)、[`InstallVerifier.java`](../src/main/java/io/github/mcxz/app/application/InstallVerifier.java)、[`ProcessRunner.java`](../src/main/java/io/github/mcxz/app/runtime/ProcessRunner.java)

## 1. 六个阶段一览

| # | 阶段 | 入口 | 主要协作类 | 网络 | 写磁盘 | 失败后状态 |
|---|---|---|---|---|---|---|
| 1 | 查询版本 | `AppService.listMinecraftVersions` / `listLoaderVersions` | `MetadataService`、`app.source.SourceResolver`、各 `LoaderProvider` | 是（元数据） | 否 | 抛 `AppServiceException`，无副作用 |
| 2 | 规划 | `AppService.plan` → `InstallPlanner.plan` | `VanillaFileCollector`、`LoaderProvider.prepare` | 是（加载器 profile） | 否 | 规划是纯函数，失败即无产物 |
| 3 | 下载 | `Installer.execute` → `DownloadEngine.downloadAll` | `FileDownloader`、`StagingArea`、`DownloadTask` | 是（全部 payload） | 只写 `.mcxz-staging/` | 有文件失败 → 整个安装中止，最终路径不受影响 |
| 4 | 后处理 | `Installer.execute` 的 step 循环 | `ProcessRunner`、`InstallPlan.ProcessorStep` | Forge 的 `DOWNLOAD_MOJMAPS` 会联网 | 写 `versions/`、`libraries/` | `LOADER_INSTALL_FAILED` / `VERIFICATION_FAILED` |
| 5 | 验证 | `InstallVerifier.verify` | `GameDirectory` | 否 | 否 | `VERIFICATION_FAILED` |
| 6 | 提交收尾 | `Installer.execute` 的 `finally` | `StagingArea.cleanup` | 否 | 删除 staging | 无论成败都清理暂存区 |

要点：**第 2 阶段（规划）不联网、不写盘**——这是 UI 能在用户点「开始」之前就显示「几个文件、多少 MB、几个步骤」的原因（`InstallPlanner` 类注释）。第 3 阶段是唯一大量写盘的阶段，且**只写暂存区**。

## 2. 阶段 1：版本查询

| 动作 | 实现 | 备注 |
|---|---|---|
| 拉版本清单 | `MetadataService.loadManifest(preferMirror)`，逻辑组 `minecraft/manifest` | 解析后日志「版本清单加载完成，共 N 个版本，最新正式版 X」 |
| 取某版本 JSON | `MetadataService.loadVersionJson(version, preferMirror)` | URL **取自 manifest**，不拼接、不猜路径（Mojang 现在给 `/v1/packages/<hash>/<version>.json`） |
| 版本 ID 自检 | 解析出的 `id` 必须等于请求的版本 | 不等则 `METADATA_INVALID`「版本元数据内容与请求不符」 |
| 取资源索引 | `MetadataService.loadAssetIndex` | 缺少 `url` → `METADATA_INVALID`「该版本没有资源索引」 |
| 加载器版本列表 | `LoaderProvider.listVersions(mcVersion)` | 原版（`VANILLA`）**故意返回空表**，不是错误 |

元数据有 per-instance 缓存（`AppService.resetMetadataCache()` 可清）。取文档时按 `SourceResolver` 给出的候选源依次尝试，**返回第一个能解析且通过基本健全检查的文档**——镜像返回 HTML 错误页会被拒绝而不是当成 JSON 传下去。

## 3. 阶段 2：规划（纯函数）

`InstallPlanner.plan(...)` 输入已解析的原版 JSON、资源索引、加载器 provider 的 `LoaderAddition`，输出一个 `InstallPlan`。

### 3.1 版本目录 id 规则

| 加载器 | `versions/<id>/` 的 id | 出处 |
|---|---|---|
| 原版 | 等于 MC 版本号，如 `1.20.1` | `VanillaLoaderProvider.resultingVersionId` |
| Fabric | `fabric-loader-<loader>-<mc>`，如 `fabric-loader-0.16.9-1.20.1` | `FabricLoaderProvider.resultingVersionId`，沿用 Fabric 自己的约定 |
| Quilt | `quilt-loader-<loader>-<mc>`，如 `quilt-loader-0.30.1-1.20.1` | `QuiltLoaderProvider.resultingVersionId`，与 Fabric 同构 |
| Forge | `<mc>-forge-<loader>`，如 `1.20.1-forge-47.4.0` | installer jar 内 `install_profile.json` 的 `version` 字段（实测） |
| NeoForge | `neoforge-<loader>`，如 `neoforge-21.1.264` | installer jar 内 `version.json` 的 `id` 字段（实测） |

若加载器算出的 id 恰好等于原版版本号，planning 会加一条 warning「加载器版本 id 与原版相同，可能覆盖已有安装」，而不是静默覆盖。

### 3.2 原版文件先、加载器文件后

原版文件清单由 `VanillaFileCollector` 产出，**排在列表最前**；合并规则见 `InstallPlanner.mergeFiles`：

| 情况 | 处理 | 理由 |
|---|---|---|
| 同路径，一方有 hash 一方没有 | **有 hash 的一方胜**（不看先后） | 「用一个我们校验不了的文件覆盖能校验的文件」永远是退步 |
| 同路径，双方都有 hash 且不一致 | **抛 `IllegalStateException`**，拒绝猜 | 说明元数据本身在自相矛盾，用户必须知道 |
| 同路径，双方 hash 一致但只有一方可下载 | 取可下载的那条 | 内容相同，能取到才有意义 |
| 一方只有 sha1、另一方只有 sha256 | 接受，退化为比较 size | 两者都是对同一文件的有效声明 |

### 3.3 计划的强制不变量（`InstallPlan` compact 构造器）

| 不变量 | 违反时 |
|---|---|
| `gameDirectory` 必须是**绝对路径** | `IllegalArgumentException("gameDirectory must be absolute: ...")` |
| `gameDirectory` 不能是文件系统根 | `IllegalArgumentException("refusing to install into a filesystem root")` |
| 模组加载器必须有 `loaderVersion`；`VANILLA` 必须为空 | `IllegalArgumentException` |
| `files` 不能为空 | `IllegalArgumentException` |
| `requiredJavaMajor >= 0` | `IllegalArgumentException` |

## 4. 阶段 3：下载

`Installer.execute` → `DownloadEngine.downloadAll(files, gameDirectory, staging, tasks, cancelled)`。

| 参数 | 值 | 出处 |
|---|---|---|
| 并发数 | **8** | `AppContext.defaultConcurrency()` |
| 每个 URL 的最大尝试次数 | **3**（`MAX_ATTEMPTS`） | `DownloadEngine.java:49` |
| 重试间隔 | `500ms` → `2s` → `5s`（`RETRY_DELAYS`） | `DownloadEngine.java:50-52` |
| 连接 / 读超时 | 15s / 60s | `FileDownloader`、`HttpClients` |
| 线程名前缀 | `mcxz-download`（daemon） | 便于日志辨认 |

### 4.1 单个文件的判定顺序

1. `gameDirectory.resolve(relativePath)` —— 路径逃逸直接 `INTERNAL_ERROR`「安装计划包含非法路径，已拒绝写入」。
2. 已取消 → `CANCELLED`。
3. **目标已存在且 hash 校验通过** → 跳过（`SKIPPED`，任务标 `SUCCEEDED`）。重跑安装因此很便宜，也不会重写用户已有文件。
4. **文件不可下载**（例如由 processor 生成的 patched jar）且不存在 → `VERIFICATION_FAILED`「安装产物缺失，安装未完成」。（不可下载 ≠ 可跳过。）
5. 否则按候选 URL 逐个下载，每个 URL 最多 3 次。

### 4.2 候选 URL 的顺序

`DownloadEngine.candidateUrls`（`DownloadEngine.java:394-415`）：

```
镜像的重定向结果（按 allSources() 顺序，去重）… → 官方 URL（永远最后）
```

- 关闭镜像时（`officialOnly()`）只有原 URL 一条。
- 官方 URL **始终保留在最后**：镜像缺件不能让安装失败。
- 镜像的重定向来自 `SourceResolver.retarget`，只能命中已验证的前缀（见 [`docs/SOURCES_AND_MIRRORS.md`](SOURCES_AND_MIRRORS.md)）。

### 4.3 重试 vs 换源

| 失败类型 | 行为 |
|---|---|
| `isRetryable() == true`（`TIMEOUT`、`HTTP_ERROR`、`NETWORK_UNREACHABLE`、`CHECKSUM_MISMATCH`、`LOCAL_IO_ERROR`） | 同一 URL 重试，间隔 500ms→2s→5s，任务 `RUNNING → RETRYING → RUNNING` |
| `isRetryable() == false`（`NOT_FOUND`、`METADATA_INVALID`、`INTERNAL_ERROR`、`VERIFICATION_FAILED`、`CANCELLED` 等） | **立即放弃该 URL，换下一个候选源** |

设计意图（源码注释）：404 与校验不符是确定性的，镜像可能就是不托管这个构件，直接换源比原地重试有价值。

### 4.4 一个文件失败会不会中止整批

**不会。** `DownloadEngine` 记录失败、继续下载其余文件，返回 `BatchResult`（`completed` / `skipped` / `failures` / `totalBytes`）。**由 `Installer` 检查 `failures` 后拒绝宣告成功**——失败的文件仍留在暂存区之外，最终路径没有被写坏。

## 5. 阶段 4：后处理（仅模组加载器）

### 5.1 Fabric / Quilt：没有子进程

Fabric 的「安装」在事实层面只有两件事（`FabricLoaderProvider` 类注释）：把官方 profile 原样写到 `versions/<id>/<id>.json`，并保证 profile 里的 libraries 存在。**没有 installer，没有补丁，没有子进程。**

- profile 文本**逐字节照搬**（`LoaderSupport.withNormalizedProfileId` 只改 `id` 字段），Fabric 自己的 `arguments` 得以完整保留。
- profile 必须带 `inheritsFrom` 且**等于请求的 MC 版本**，否则抛 `IOException`（否则会产出一个「能启动但没有游戏代码」的版本）。
- 因此**原版安装是硬前提**：`versions/<mc>/<mc>.jar` 不存在时，启动器解析 `inheritsFrom` 会失败。

Quilt 在结构上与 Fabric 完全同构（`/v3/versions/loader/<mc>/<loader>/profile/json`），但有三处**必须知道的差异**（`QuiltLoaderProvider` 类注释）：

| 差异 | 影响 |
|---|---|
| Quilt 元数据**没有任何可用的镜像路由** | 该 provider 永远走 `https://meta.quiltmc.org/`；只有 `maven.quiltmc.org/repository/release` 下的构件仓库被镜像 |
| Quilt profile 的 libraries **只有 `name` 与 `url`，没有 hash 也没有 size** | 这些库**未校验就落盘**，只能靠启动器层面的检查发现损坏——这是被记录下来的真实限制，不是遗漏 |
| 一个 profile 里同时出现三个 Maven 主机 | Quilt 自己的 `hashed` / `quilt-loader`、Fabric 的 `intermediary` / `sponge-mixin` |

### 5.2 Forge / NeoForge：方案 B（自建流程 + 官方 processor）

**不调用厂商 installer。** 流程是：

1. 下载 installer jar（`LOADER_INSTALLER`），从 jar 里读出 `version.json` 与 `install_profile.json`——这是 Forge/NeoForge 唯一的元数据来源，两者都不另外发布元数据文档。
2. 按 `install_profile.json` 的 `libraries` 把所有构件经 `DownloadEngine` 下到 `libraries/`（processor 的 jar 本身就是普通 Maven 构件）。
3. 按 `install_profile.json` 的 `processors` **逐条起子进程**：`java -cp <classpath> <jar 主类> <args>`，占位符自己替换。
4. `version.json` 原样写到 `versions/<id>/<id>.json`。
5. 校验 processor 的产物（§5.4）。

**为什么不用 `java -jar forge-installer.jar --installClient`：**

| 理由 | 实测依据 |
|---|---|
| 联网形态在本机根本不存在 | 对 `maven.minecraftforge.net` 全部 `SocketTimeoutException` |
| `--mirror` 对 NeoForge **完全无效** | 字节码确认 `DownloadUtils.downloadLibrary` 没有 `Mirror` 形参；`Install.getMirror()` 唯一消费者是赞助商横幅。实测 82 次直连 `maven.neoforged.net` 超时后失败 |
| 调用 installer 会绕过我们自己的下载层 | 违反「一套下载系统服务所有加载器」的架构约束 |

**方案 B 必须吸收的三条**（研究结论）：

1. 用**官方 processor jar**，绝不自研 jarsplitter / FART / binarypatcher 的算法。
2. 照抄 `install_profile.data` 的三种值语法与占位符规则（只读语义，不复制代码）。
3. 照抄 `.cache` 三行格式与 `outputs` 的 `@{k=v;...}` 语法，以换取幂等性。

### 5.3 客户端要跑的 6 个 processor（以 Forge 1.20.1 为例）

`install_profile.json` 里有 10 条 processor，其中 4 条 `sides: ["server"]`，客户端实跑 **6 条**（`InstallerProfile.clientProcessors()`）。`sides` 为空表示「两端都跑」，**不等于 server**，不能归一化。

| # | 工具 | 任务 | 联网 |
|---|---|---|---|
| P4 | `installertools` | `--task MCP_DATA`：从 `mcp_config` 里解出 mappings | 否 |
| P5 | `installertools` | `--task DOWNLOAD_MOJMAPS`：拉 Mojang 官方 mappings | **是** |
| P6 | `installertools` | `--task MERGE_MAPPING`：合并两套 mappings | 否 |
| P7 | `jarsplitter` | 把 client jar 切成 `-slim` / `-extra`，并按 srg 重命名 | 否 |
| P9 | `ForgeAutoRenamingTool` | 生成 `-srg.jar` | 否 |
| P10 | `binarypatcher` | 打二进制补丁，产出最终的 `forge-…-client.jar` | 否 |

各版本差异见 §9。

### 5.4 processor 退出码不可信

`ProcessRunner` 类注释的原话：「Forge installertools 捕获 option 错误、打印帮助、仍然 `exit 0`」，所以 **`exit 0` 只证明进程结束了**。`install_profile` 里带 `outputs` 就是为了覆盖这一点。

三级校验策略：

| 优先级 | 依据 | 实现 |
|---|---|---|
| 1 | `processors[].outputs` 的 `@{<key>=<sha1>; …}` 表达式 | `InstallPlan.ProcessedOutput` 带期望 sha1，`InstallVerifier` 重算比对 |
| 2 | `data` 里的 `*_SHA` 键（如 `MC_SLIM_SHA`） | 同上 |
| 3 | 都没有（NeoForge 21.1.264 的 10 条 processor **全部没有 `outputs`**） | 检查存在 + 非空 + 尺寸合理 |

### 5.5 幂等

| 场景 | 现状 | 需要谁处理 |
|---|---|---|
| Forge `installertools` 1.4.1 有 `--skipIfExists`，但官方 `args` 不传 | 重跑会重下（`size 8001795`） | 编排层可自行追加该选项 |
| NeoForge `installertools` 2.1.2 **没有** `--skipIfExists` | 字节码是 `exists() → delete() → 重下` | **必须在编排层跳过这条 processor** |
| `jarsplitter` 的 `.cache` 三行（`Input:` / `Srg:` / `Output:`） | 已存在则可跳过 | 编排层读 `.cache` |
| Forge 26.3 的 `binarypatcher --marker .forge_patched_minecraft` | 自带幂等标记 | 无需额外处理 |

### 5.6 processor 的 Java 用哪一个

**用运行 MCXZ 自己的 JVM**（`JavaRuntimes.currentJavaExecutable()`），不扫描 PATH，也不用 `java.home` 之外的候选。

理由（`JavaRuntimes` 类注释「Two different Javas」）：能启动一个 JavaFX 21 应用的人，其 JVM 一定跑得动这些 processor jar；扫描 PATH 的结果不可控。**游戏需要的 Java 是另一回事**——那是版本属性，只用于提示（`gameRuntimeWarning`），不用于跑我们自己的代码。

### 5.7 step 的执行顺序与写入方式

| step 类型 | 行为 |
|---|---|
| `WriteTextStep` | 写临时文件 → `StagingArea.commit` 原子替换 |
| `VerifyStep` | 缺文件 → `VERIFICATION_FAILED`「缺少必要文件」 |
| `ProcessorStep` | 起子进程；`needsArchiveExtraction()` 时先从 installer jar 解出 `data/client.lzma` 到暂存区，跑完删掉 |

顺序有语义：`Installer` 类注释「Order matters」——**所有下载先于任何 step**，且 planner 保证原版 version JSON 的 `WriteTextStep` 在最前，加载器 step 在后，避免互相覆盖。

processor 的工作目录是**游戏目录根**，不是 `versions/<id>/`。超时 600 秒（`PROCESSOR_TIMEOUT_SECONDS`）。

## 6. 阶段 5：验证

`InstallVerifier` 按成本递增做三道检查，**故意不做全量 hash 重算**（下载层已校验过，重算几百 MB 会让 UI 看起来像卡死）：

| # | 检查 | 失败错误 |
|---|---|---|
| 1 | `versions/<id>/<id>.json` 存在，且文件内的 `id` 等于目录名 | 「`<path>` 里的 id 是 X，与目录名 Y 不一致」 |
| 2 | 每个 `ProcessorStep` 的 `outputs` 存在；有 hash 的重算 sha1 比对 | 「`<path>` 内容校验失败」 |
| 3 | 已知 size 的文件大小相符 | 同上 |

失败汇总为一条 `VERIFICATION_FAILED`「安装结果校验未通过（N 项）」，detail 最多列 6 条 + 「另有 K 个问题」。

## 7. 阶段 6：提交与暂存区

- 暂存目录名：`StagingArea.STAGING_DIR_NAME = ".mcxz-staging"`，位于**目标游戏目录下**。
  - ⚠️ 已知不一致：`StagingArea` 的类 Javadoc 写的是 `<gameDir>/.mcxz-tmp/`，与常量不符。以常量为准，Javadoc 待修（负责人：lead）。
- 提交：建父目录 → `Files.move(REPLACE_EXISTING, ATOMIC_MOVE)`；文件系统不支持原子移动时回退为普通 move。
- 无论成败，`Installer.execute` 的 `finally` 都会 `staging.cleanup()`（递归删除，永不抛）。
- 校验失败的文件会被 `FileDownloader` 自己删除，不会进入暂存区残留。

## 8. 取消语义

| 环节 | 行为 |
|---|---|
| 下载中 | 每个 64 KiB chunk 检查一次 `AtomicBoolean cancelled`；命中则删临时文件、返回 `CANCELLED`「下载已取消」 |
| 重试等待中 | 每 50 ms 轮询一次，命中立即返回 `CANCELLED` |
| 批处理 | 线程池 `shutdownNow()`，最多等 5 秒；超时只 warn「下载线程池未在 5 秒内退出」 |
| step 之间 | 每个 step 开始前检查，命中返回 `CANCELLED`「安装已取消」 |
| **正在运行的 processor** | **不中途 kill**，允许跑完（协作式取消） |
| UI | 取消后**不得**产生任何成功提示；终态必须画出来 |

## 9. 按 MC 版本的实际差异

| MC 版本 / 加载器 | 客户端 processor 数 | 关键差异 |
|---|---|---|
| 1.14.4 / Forge 28.2.30（spec 0） | 4 | 无 `sides` 字段；`data` 用旧命名；`install_profile.path` 有值；installer 内有 `/maven/` |
| 1.20.1 / Forge 47.4.0（spec 1） | 6 | 最复杂：两套 mappings 合并 + `DOWNLOAD_MOJMAPS` 联网；`path=null` |
| 1.21.1 / NeoForge 21.1.264（spec 1） | 6 | 工具全换成 `net.neoforged.*`；processor 无 `outputs`；`data` 无 `*_SHA` |
| 26.3 / Forge 66.0.13 | 1 | `binarypatcher --marker .forge_patched_minecraft`；`mainClass=net.minecraftforge.bootstrap.ForgeBootstrap` |
| 26.3 / NeoForge 26.3.0.95 | 1 | `installertools --task PROCESS_MINECRAFT_JAR`；`mainClass=net.neoforged.fml.startup.Client` |

规律：**复杂度随 MC 版本下降**；1.20.1 最难；1.14.4 的安装只多一个 spec 0 分支，真正的门槛是**启动需要 Java 8**（ModLauncher 4.1.0 在 JDK 21 抛 `NoSuchFieldException: ucp`）。

`data` 值有三种语法，`InstallerProfile.DataValue` 建模为互斥变体：

| 语法 | 含义 | 例子 |
|---|---|---|
| `[group:artifact:version[:classifier][@ext]]` | Maven 构件，必须下载后按**路径**传入 | `[net.minecraft:client:1.20.1-20230612.114412:slim]` |
| `'literal'`（单引号） | 字面量，实践中是 SHA-1 | `'deadbeef…'` |
| `/data/client.lzma` | installer jar 内的资源条目 | `data/client.lzma` |

把三者当同一种东西处理，正是「把校验和当文件路径传」这类 bug 的来源。

## 10. 流水线不变量（改代码之前先读）

| 不变量 | 违反后果 |
|---|---|
| 规划阶段不联网、不写盘 | UI 无法在做大下载前给出准确预估，且 planner 不可测 |
| 下载只写暂存区，成功后原子 move | 中断会留下半个文件在最终路径 |
| 未校验的文件绝不进入最终路径 | 这是 `FileDownloader` 类注释里承诺的「no code path」 |
| `exit 0` 不作为成功判据 | Forge processor 会吞异常仍 exit 0 |
| 取消是协作式的，不 kill 运行中的 processor | 半途 kill 会留下 corrupt 的 patched jar |
| 任何失败都不得显示成功 | 失败安全原则（`ARCHITECTURE.md` §4.3） |

## 11. 未实测 / 待确认

| 项 | 状态 |
|---|---|
| MCXZ 自身完成一次端到端真实安装（任一加载器） | ✅ **五种加载器全部已实测**：Vanilla 1.20.1 / Fabric 0.20.1 / Quilt 0.20.0-beta.9 / Forge 47.4.28 / NeoForge 21.1.264；另加远古版 1.6.4（`Legacy assets: 1120 linked`）与两种 companion API。产物在 `D:\mcxz\.test-game*`，记录见 [`LOADER_SUPPORT_MATRIX.md`](LOADER_SUPPORT_MATRIX.md) §2 |
| Forge / NeoForge provider | ✅ **已实现并实测**：`loader/forge/`（`ForgeLoaderProvider` 758 行、`InstallerProfile`、`InstallerProfileReader`、`ForgeVersionDiscovery`）与 `loader/neoforge/NeoForgeLoaderProvider`；109 → 现 8 个 loader suite 全绿 |
| 26.3 的实际启动 | ⚪ 未实测——本机只有 JDK 21，26.3 需要 Java 25 |
| 真断网下 `DOWNLOAD_MOJMAPS` 的行为 | ⚪ 未实测——已知它是独立 JVM，会绕开 installer 自己的 `OFFLINE_MODE` |
| Windows 用 `javaw` 隐藏窗口跑 processor | ⚪ 未实测——当前一律用 `java`，子进程控制台窗口不显示（`ProcessBuilder` 默认无窗口） |
| 多个加载器共存同一目录时的库覆盖/冲突 | ⚪ 未实测 |
| 1.14.4 spec 0 的 `path` 语义对落盘路径的影响 | ⚪ 未实测（`spec=0` 的 `install_profile` 形状已作为 fixture 覆盖测试） |
| Quilt 的 `resultingVersionId` 命名 | ✅ 已确认：`quilt-loader-<loader>-<mc>`（`QuiltLoaderProvider`） |
| `-DignoreList` 里的 `${version_name}` 该替换成什么 | **已确认**：必须是**原版版本号**（如 `1.20.1`），不是 profile id（如 `1.20.1-forge-47.4.0`），否则 `java.lang.module.ResolutionException` |
| 中文 / 英文以外的日志与文案 | ✅ **已定**：日志行永远英文；界面按 `SourceMode` 旁的 `language` 设置切换（`auto` / `zh` / `en`），持久化在 `UserConfig` |
| 加载器伴生 API（Fabric API / Quilted Fabric API） | ✅ 已实测落盘且 SHA-1 与厂商公布值一致；作为 `mods/` 下的普通文件，**不改 profile** |
