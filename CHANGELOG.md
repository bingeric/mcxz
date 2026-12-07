# 更新日志（Changelog）

本文档记录 MCXZ 的版本演进与 GitHub Releases 发布说明。版本号遵循 [SemVer 2.0.0](https://semver.org/)。

---

## [Unreleased]

> 以下内容可直接作为下一版 GitHub Release（如 `v0.1.0`）的更新日志。

### 新增特性（Features）
- **规范 `.minecraft` 目录与多版本共存（[#layout](src/main/java/io/github/mcxz/app/filesystem/MinecraftLayout.java)）**
  - 支持在选择任意父目录时**自动创建 `.minecraft` 子目录**（若所选目录已命名 `.minecraft` 或已具备游戏目录特征则直接复用）。
  - 自动初始化标准 `.minecraft` 结构（`assets/indexes`、`assets/objects`、`libraries/`、`versions/`），并采用原子写入方式非破坏性地初始化/更新 `launcher_profiles.json`（保留用户已有配置与账号数据，损坏 JSON 自动备份为 `.bak`）。
  - **版本隔离支持（默认开启，可持久化开关）**：为每个安装的版本创建独立隔离目录 `versions/<id>/{mods,saves,config,resourcepacks,shaderpacks}`，并在 `launcher_profiles.json` 写入对应 `gameDir`；开启隔离时，Fabric API / Quilted Fabric API 自动放入 `versions/<id>/mods/`。
- **单版本自包含 Mod 加载器安装（[#merge](src/main/java/io/github/mcxz/app/application/VersionJsonMerger.java)）**
  - 安装 Fabric / Quilt / Forge / NeoForge 时，将原版 JSON 与加载器 Profile 合并为单一自包含的 `versions/<id>/<id>.json`（去除 `inheritsFrom`，补充 `clientVersion`，正确保留原版 `logging` 与完整参数/库依赖）。
  - 客户端 JAR 与 Forge/NeoForge 处理器的 `{MINECRAFT_JAR}` 统一定向到 `versions/<id>/<id>.jar`，避免在 `versions/` 下同时额外生成冗余的原版目录条目，让 HMCL / PCL2 / 官方启动器只识别出目标版本。
- **全新卡片式 JavaFX 界面与交互升级**
  - 新增顶部**游戏目录设置卡**：支持路径输入防抖、打开目录按钮、自动 `.minecraft` 与版本隔离开关、实际安装根目录预览及已安装版本数量统计。
  - 版本列表新增**“已安装”蓝色徽章**、版本数量统计、搜索一键清空按钮，以及按比例缩放的 50/50 响应式双栏布局。
  - 新增**安装概览卡**（实时展示目标版本、目录、隔离状态与下载源说明）与**双行底部进度区**。
  - 独立日志窗口新增工具栏：**复制全部**、**打开日志目录**、**清空视图**、**自动滚动**开关；主窗口同步提供快捷日志按钮与应用图标。
- **整合包安装与 Modrinth 社区资源浏览下载（[#modpack](src/main/java/io/github/mcxz/app/modpack/ModpackInstaller.java), [#resource](src/main/java/io/github/mcxz/app/resource/ModrinthPlatform.java)）**
  - 新增顶部三模式导航栏（`游戏安装 | 整合包 | 资源下载`），三视图共享顶部的 `.minecraft` 目录设置卡、并发/主题/语言控制以及底部进度条与实时测速/取消栏。
  - **整合包安装**：支持本地选择与拖拽导入 **Modrinth (`.mrpack`)** 与 **CurseForge (`.zip`)** 整合包，以及 **Modrinth 在线搜索一键安装**；自动按“整合包名 + 版本号”生成合法可读版本名（可编辑）、安装基础 MC + 加载器独立隔离版本、过滤仅服务端文件、多候选源并发下载并校验 SHA-1/SHA-512、通过 `SafeZipExtractor`（防 Zip-Slip 与 Zip-Bomb）解压 `overrides/` 与 `client-overrides/`；单文件下载失败严格不报成功并保留已校验文件支持重试断点续传。
  - **社区资源下载**：免 API Key 完整接入 Modrinth v2 API，支持浏览、搜索、筛选、分页下载**模组（Mods）**、**整合包（Modpacks）**、**光影（Shaders）**与**材质包（Resource Packs）**；支持选择目标已安装版本（自动联动 MC 版本与加载器筛选并落盘至对应隔离目录，尚无已安装版本时可落盘至 `.minecraft` 共享目录）；下载模组时自动递归解析必需依赖并在确认框默认勾选（支持取消勾选）；采用异步内存 LRU 缓存加载项目缩略图（超时 5s 自动降级首字母徽章）。
  - **CurseForge 统一接口预留与手动下载指引**：通过 `ResourcePlatform` 抽象预留 `CurseForgePlatform`（首期提供清晰占位引导）；遇到禁止第三方直链或无 Key 的 CurseForge 整合包清单时，自动弹出手动下载清单并提供网页直达与目标目录一键打开。
- **已安装版本管理与自定义版本命名（[#installed](src/main/java/io/github/mcxz/app/filesystem/InstalledVersion.java)）**
  - 左侧版本面板新增**“已安装”切换标签**：展示当前 `.minecraft` 下所有已安装版本的基础 MC 版本、加载器类型、隔离模式、模组数量与存档提示，支持一键打开版本目录、打开 `mods/` 目录，以及带存档警告确认的安全删除（同步清理 `launcher_profiles.json` 对应配置项，不伤及共享资源库）。
  - 修复原版列表“已安装”角标对独立加载器版本及自定义命名版本的识别，并支持多版本计数显示（如 `已安装 (2)`）。
  - 加载器配置卡新增**自定义版本名**输入框：留空时以占位符展示标准生成名；填写时实时校验跨平台非法文件名/Windows 保留名及同目录重名提示，安装规划自动将版本 JSON、客户端 JAR 与隔离模式下的前置模组全部重定向至自定义目录。
- **下载并发可调、实时网速与 ETA**
  - 顶栏新增并发线程档位（`8 / 16 / 32 / 64`，默认提升至 **16 线程**并持久化）；下载引擎支持热更新并发数，并精确统计真实网络吞吐字节（排除本地校验跳过的文件），在进度栏实时展示平滑 **MB/s 网速**与**预计剩余时间（ETA）**。
- **浅色 / 深色主题与设置持久化**
  - 顶栏新增一键主题切换按钮（浅色 / 深色，主窗口、日志窗口与全部弹窗实时同步切换），修复此前部分偏好修改未及时落盘的问题。
- **单文件跨平台通用 `mcxz.jar` 与自动化发版流水线（[#universal](src/main/java/io/github/mcxz/app/ui/McxzLauncher.java)）**
  - 新增 `gradlew universalJar` 任务：将零 JavaFX 依赖的引导类 `McxzLauncher`、核心包 `mcxz-core.jar` 与四大平台 JavaFX 运行库（`win` / `linux` / `mac` / `mac-aarch64`）分目录内嵌于**单个 `mcxz.jar`**，彻底规避不同架构同名原生库互相覆盖；启动时自动识别 OS/CPU 解包至可写缓存目录（支持多级回退与 `--verify-runtime` 校验）。
  - `MCXZ.exe` 保持嵌入精简 Windows 包（~11.4 MB）不膨胀；`.github/workflows/release.yml` 升级为自动在 Windows / Ubuntu / macOS 实机验证通用 `mcxz.jar`，并自动从 `CHANGELOG.md` 提取对应版本更新日志发布 Release。
- **会话级元数据缓存**
  - `MetadataFetcher.Caching` 缓存大体积 Maven 索引，减少切换版本时的重复网络请求；点击“刷新”或切换下载源时自动清理缓存。

### Bug 修复（Fixes）
- **处理器错误日志尾部截断修复**：修复 `ProcessRunner` 仅保留前 400 行输出导致 Forge/NeoForge 处理器超长输出后真实报错尾部丢失的问题，改为环形缓冲区保留最后 400 行。
- **HTTP 错误响应看门狗与暂存文件名碰撞**：`HttpFetcher` 改为先检查 HTTP 200 状态码再启动 `StreamWatchdog` 线程；`StagingArea` 临时文件前缀改用 64 位 SHA-256 摘要替代 32 位 `String.hashCode()`。
- **下载进度条修复**：预先为每个 `DownloadTask` 写入计划文件大小防止分母突变倒退；修复 `System.nanoTime()` 与 `0L` 比较导致进度静默；下载未全部完成时进度上限封顶 `99%`；规划/后处理/校验阶段切换为不确定进度动画，并节流合并 UI 刷新。
- **UI 文字消失与窗口缩放修复**：修复 `retranslate()` 重建 `ComboBox` `buttonCell` 导致已选文字变空白、CSS 下拉菜单/菜单栏悬停白字隐身、右侧 `ScrollPane` 强行压缩换行标签高度，以及 `FlowPane` 初始化负宽度绑定；修复高 DPI 屏幕下 `fitToScreen` 对 DIP 坐标重复除缩放倍率和最小宽高越界问题。
- **NeoForge 版本匹配**：修复两段式 MC 版本号（如 `1.21` 对应 `21.0.`）误匹配 `21.1.x` 的问题及预发布/长版本号排序。
- **无 `downloads` 块依赖库与 `Content-Length: 0` 处理**：支持顶层 `"url"` 依赖库与允许列表库回退官方 Maven 仓库；提前拦截空响应体。
- **并发、取消与校验健壮性**：为版本/加载器/前置 API/已安装扫描/安装规划增加代次守卫防止乱序覆盖；支持规划期取消与阻塞流取消即时中断；修复 `InstallVerifier` 校验失败时丢失错误详情的问题；统一日志输出为英文。

### 重构与构建验证（Refactor & Verification）
- 抽取 `ForgeInstallerSupport`、`JsonLoaderSupport`、`UiDialogs`、`VersionListCell`、`InstalledVersionCell`、`McxzApplication`，精简并统一各加载器、下载层与启动引导逻辑。
- **构建与测试**：通过 `.\gradlew.bat check dist universalJar --offline --no-daemon`（`-Xlint:all -Werror` 零警告），共计 **47 个测试套件 / 457 个单元测试**全部通过（0 失败），产出精简 `dist/MCXZ.exe` 与单文件跨平台通用 `dist/mcxz.jar`，并通过 `--verify-runtime` 引导冒烟验证。

---

## [0.1.0-SNAPSHOT]（基线）— 2026-10-23

- 完成 Vanilla、Fabric、Quilt、Forge、NeoForge 五端核心安装管线与基于 `InstallVerifier` 的文件校验。
- 引入三档下载源策略（自动 / 优先官方 / 优先镜像）、`StreamWatchdog` 停滞超时检测、独立 `LogWindow` 及双语 UI / 脱敏英文日志系统。
- 配置 Windows 单文件原生启动器 `MCXZ.exe` 与 GitHub Actions（`ci.yml` / `release.yml`）。
