# 工作看板

> 多 Agent 协作的唯一进度真相。任何 Agent 开工前必须确认自己的任务在此表为
> `In Progress` 且负责人是自己。状态变更即时写回。
>
> 状态语义：`Pending` 未开始 / `In Progress` 进行中 / `Blocked` 被阻塞 /
> `Review` 待评审 / `Done` 完成。**`Done` 必须有真实执行过的验证记录**，
> 未运行的检查必须写"未运行"。

## 当前里程碑

**M7–M14 全部完成**（最近提交 `e76fed2`；M14 的改动尚未提交）

| 里程碑 | 内容 | 状态 |
|---|---|---|
| M0 | 仓库、构建、强制文档、CI 门禁 | Done |
| M1 | domain 契约 + source + filesystem + metadata | Done |
| M2 | download + vanilla 安装全链路 | Done |
| M3 | Fabric / Quilt 加载器 | Done |
| M4 | Forge / NeoForge 加载器 | Done |
| M5 | JavaFX UI + 应用编排 | Done |
| M6 | 打包、真机安装验证、启动器兼容验证 | Done（安装验证 ✅；启动器兼容由用户 2026-10-22 实测通过） |
| M7 | 配置持久化（`UserConfig`） | Done |
| M8 | 多语言基础设施 + 英语（`app.i18n`，中英各 290 key） | Done |
| M9 | 下载源三档（`SourceMode`：自动 / 优先官方 / 优先镜像） | Done |
| M10 | 版本选项卡 + 远古版资源物化 | Done |
| M11 | Fabric / Quilt 可选伴生 API + 元数据源排序修复 | Done |
| M12 | 文档同步与全量真机回归 | Done |
| M13 | 单文件分发：`dist` 任务（`mcxz.jar` + 内嵌 jar 的 `MCXZ.exe`） | Done（jar 与 exe 均已冒烟启动 GUI；exe 仅 Windows） |
| M14 | 日志独立窗口 + GitHub Actions + README/致谢 + 目录整理 | Done（workflow 未在真实 GitHub 上跑过） |

## 任务表

| ID | 任务 | 负责人 | 状态 | 文件所有权 | 依赖 | 验收标准 |
|---|---|---|---|---|---|---|
| T-001 | 仓库与构建骨架 | lead | Done | `build.gradle.kts`、`settings.gradle.kts`、`gradle/**`、`.gitignore` | — | `gradlew.bat build` 通过 ✅ |
| T-002 | 强制文档（LICENSE/AGENTS/README/CONTRIBUTING/ARCHITECTURE/SETUP） | lead | Done | 上述文件、`docs/*.md`、`docs/adr/**` | — | 24 份强制文档齐全且互相引用正确 ✅ |
| T-003 | 领域契约 `app.domain` | lead | Done | `src/main/java/io/github/mcxz/app/domain/**` | T-001 | 所有跨层类型可编译、失败安全不变量有约束 ✅ |
| T-004 | 来源解析 `app.source` | lead | Done | `src/main/java/io/github/mcxz/app/source/**` | T-003 | 镜像按已验证路径映射，未知失败安全 ✅ |
| T-005 | 文件系统层 `app.filesystem` | lead | Done | `src/main/java/io/github/mcxz/app/filesystem/**` | T-003 | 路径逃逸被拒、暂存区原子提交、目录互斥锁 ✅ |
| T-006 | 版本元数据解析 `app.metadata` | lead | Done | `src/main/java/io/github/mcxz/app/metadata/**` | T-003 | 能从真实 manifest 解析出版本列表与版本 JSON ✅ |
| T-007 | 下载引擎 `app.download` | lead | Done | `src/main/java/io/github/mcxz/app/download/**` | T-003,T-005 | 校验失败不当成功、并发、重试、停滞看门狗 ✅ |
| T-008 | Vanilla 安装器 | lead | Done | `src/main/java/io/github/mcxz/app/loader/vanilla/**` | T-006,T-007 | 真实生成可被启动器识别的版本目录 ✅ 3643 文件 |
| T-009 | Fabric/Quilt 加载器 | lead | Done | `src/main/java/io/github/mcxz/app/loader/{fabric,quilt}/**` | T-008 | 真实安装 profile ✅ Fabric 3651 / Quilt 3657 文件 |
| T-010 | Forge/NeoForge 加载器（方案 B，自实现 processor 链） | loader-researcher | Done | `src/main/java/io/github/mcxz/app/loader/{forge,neoforge}/**`、`loader/BinaryFetcher.java` 及其测试 | T-008 | 真实运行 processor 并落地 ✅ Forge 3706 / NeoForge 4021 文件，109 个测试 |
| T-011 | 应用编排 `app.application` | lead | Done | `src/main/java/io/github/mcxz/app/application/**` | T-007,T-009,T-010 | 端到端安装一次成功 ✅ 六次 |
| T-012 | JavaFX UI `app.ui` | lead | Done | `src/main/java/io/github/mcxz/app/ui/**`、`src/main/resources/**` | T-011 | GUI 可启动、可完成一次安装 ✅ 截图验收 |
| T-013 | 打包与发行 | lead | Review | `build.gradle.kts`、`docs/RELEASING.md` | T-012 | jpackage 任务已配置；**沙箱内无法验证产物（目标目录不可写）** |
| T-014 | 真实安装验证（5 类加载器） | lead | Done | `.test-game*/**`、`docs/LOADER_SUPPORT_MATRIX.md` | T-012 | 5 类加载器 + 远古版 1.6.4 真实安装 + 产物核验 ✅ 全部通过 |
| T-015 | 启动器兼容验证 | user | Done | 外部 HMCL/PCL | T-014 | ✅ 用户实测通过：可正常在 HMCL 和 PCL 打开（2026-10-22） |
| T-016 | 配置持久化（`UserConfig`） | lead | Done | `runtime/UserConfig.java`、其测试 | T-012 | 语言与下载源选择在重启后保留 ✅ |
| T-017 | 多语言基础设施 + 英语 | lead | Done | `i18n/**`、`resources/**/i18n/**`、`domain/{Note,AppError}.java` | T-012 | 中英各 290 key 对齐、无 CJK 残留、13+ 个 Messages 测试 ✅ |
| T-018 | 下载源三档 | lead | Done | `domain/SourceMode.java`、`source/**`、`AppContext`、UI 下拉 | T-017 | 三档可热切换并持久化；元数据排序按模式 ✅ 5+7 测试 |
| T-019 | 版本选项卡 + 远古版资源物化 | lead | Done | `metadata/AprilFools.java`、`domain/VersionCategory.java`、`filesystem/LegacyAssets.java`、`InstallPlan.MaterializeAssetsStep` | T-018 | 五选项卡计数自洽；1.6.4 真机安装落 1120 个虚拟资源 ✅ |
| T-020 | Fabric / Quilt 可选伴生 API | lead | Done | `loader/CompanionApi.java`、`loader/LoaderOptions.java`、`metadata/MavenMetadata.java`、各 provider | T-019 | 两个 API 真实落盘且 SHA-1 与厂商一致；UI 按可用性显示复选框 ✅ |
| T-021 | 文档同步与本轮回归 | lead | Done | `docs/**`、`README.md` | T-015..T-020 | 六次真实安装 + 418 测试 + 双语截图全部记录进文档 |
| T-022 | 单文件分发（`dist`） | lead | Done | `build.gradle.kts`、`packaging/windows/**`、`docs/RELEASING.md` | T-021 | `gradlew dist` 产出 `dist/mcxz.jar`（≈11.9 MB）与 `dist/MCXZ.exe`（≈11.9 MB，内嵌 jar，体积随 jar 内时间戳略有浮动）；两者均已冒烟启动 GUI ✅ |
| T-023 | 日志独立窗口（`LogWindow` + 视图菜单） | lead | Done | `ui/LogWindow.java`、`ui/MainController.java`、`ui/mcxz.css`、两个 bundle、`ui/LogWindowTest.java` | T-022 | 主窗口无日志区；菜单「视图 → 查看日志」开独立窗口；关窗后再开仍能看到整轮日志 ✅ 6 个测试 |
| T-024 | GitHub Actions（CI + Release） | ci-writer | Done | `.github/workflows/**` | T-022 | 两个 workflow 通过 YAML 解析与结构断言、内嵌脚本在真实产物上试跑 ✅（**未在 GitHub 上运行过**） |
| T-025 | README 重写 + `THANKS.md` | readme-writer | Done | `README.md`、`THANKS.md` | T-023 | 21 个相对链接全部可达；产物字节数、日志轮转常量、许可证保留均对源码核实 ✅ |
| T-026 | 目录整理与发布前清扫 | lead | Done | 仓库根、`.gitignore` | T-022 | 根目录 13 个文件 + 4 个目录；删掉 4 个 2.8 MB 的误产生 `*.log`；`.bootstrap` 从 2714.9 MB 降到 379.8 MB ✅ |

## 契约变更请求

（暂无）

## 已完成任务的交接记录

- T-010：`loader-researcher` 交付 Forge/NeoForge provider（方案 B）。它修掉两个真实产品缺陷：install_profile 与 version.json 的库重叠导致重复下载；`candidates()` 被传入落盘路径而非源根相对路径导致候选全部 404。
- `docs-writer`：交付 14 份文档（THIRD_PARTY_NOTICES、LICENSING、THIRD_PARTY_CODE、TESTING、RELEASING、ERROR_HANDLING_AND_LOGGING、INSTALLATION_PIPELINE、LAUNCHER_COMPATIBILITY、LOADER_SUPPORT_MATRIX、SOURCES_AND_MIRRORS、adr/0004、agents 模板三件）。
- `test-writer`：交付 download/filesystem 两包共 53 个测试，并发现两个真实缺陷（镜像优先级排序、worker 异常导致文件从 BatchResult 消失）。
- `ci-writer`：交付 `.github/workflows/ci.yml`（77 行）与 `release.yml`（114 行）。本地做了 YAML 解析（PyYAML 6.0.3）、结构断言、`${{ }}` 配平、内嵌 PowerShell 在真实 `dist/` 产物上试跑（确实抓到一个 `Set-Content` 参数解析 bug 并修掉）。**两条 workflow 都从未在 GitHub 上运行。**
- `readme-writer`：重写 `README.md` 与新建 `THANKS.md`。它对着源码核实后**推翻了我任务书里的两处说法**并反馈：①发布版 `mcxz.jar` 不是跨平台的（内含 Windows JavaFX 原生库，因为分类器在构建期按当前 OS 选择），README 已改为「Windows 发布 + 其他平台自行构建」；②JUnit 是 EPL-2.0、与 GPL 不兼容，只是因为它不出现在 `testImplementation` 之外才安全，不能描述为「与分发兼容」。

## 质量门禁实况（2026-10-24）

| 命令 | 结果 |
|---|---|
| `.\gradlew.bat test` | ✅ BUILD SUCCESSFUL，**37 suites / 418 tests / 0 failures / 0 errors**（本轮 `--rerun-tasks` 真实重跑，非缓存命中） |
| `.\gradlew.bat check` | ✅ BUILD SUCCESSFUL（`--rerun-tasks` 真实重跑） |
| `.\gradlew.bat clean check build` | ✅ BUILD SUCCESSFUL |
| `.\gradlew.bat dist` | ✅ BUILD SUCCESSFUL，`dist/mcxz.jar` ≈11.9 MB + `dist/MCXZ.exe` ≈11.9 MB（每次构建字节数有几十字节浮动，来自 jar 内时间戳） |
| `.\gradlew.bat integrationTest` | ✅ 六次真实安装全部 PASSED（vanilla 1.20.1 / fabric+API / quilt+API / forge 1.20.1 / neoforge 1.21.1 / 远古版 1.6.4） |
| `jpackageImage` | ⚪ **未运行**——沙箱内 jpackage 对任何目录报「目标目录不可写」 |
| GUI 双语截图 | ✅ `scene.snapshot` 各 960×680，中英两套均已核对（`docs/images/ui-{zh,en}.png`）+ 日志窗口 `ui-log-zh.png` 780×420 |
| exe 冒烟 | ✅ 单文件 `MCXZ.exe` 回退到 `%TEMP%\MCXZ\app\` 解压 jar 并拉起 GUI；exe 旁边放损坏 jar 时按磁盘 jar 优先而失败退出（设计如此） |
| GitHub Actions 本地校验 | ✅ 两个 workflow 通过 PyYAML 解析与结构断言、`${{ }}` 配平、内嵌 PowerShell 在真实 `dist/` 产物上试跑；⚪ **未在 GitHub 上运行** |

## M7–M11 详情（2026-10-23 完成）

| 里程碑 | 交付物 | 关键真实缺陷 |
|---|---|---|
| M7 | `runtime/UserConfig`（`%APPDATA%\MCXZ\config.properties`，原子保存） | — |
| M8 | `i18n/Messages`、`domain/Note`、`AppError` 改为 `messageKey + args`、两个 bundle | `ResourceBundle` 回退污染（英文界面显示中文） |
| M9 | `domain/SourceMode`、`SourceResolver.mode()`、UI 下拉三档 | 镜像候选排序违反 priority；资源对象反过来该优先官方（慢 10×） |
| M10 | `metadata/AprilFools`、`domain/VersionCategory`、`filesystem/LegacyAssets`、`InstallPlan.MaterializeAssetsStep` | 五个选项卡在 386px 列宽下被 `HBox` 静默截断 |
| M11 | `loader/CompanionApi`、`LoaderOptions`、`metadata/MavenMetadata`、`FABRIC_MAVEN`/`QUILT_MAVEN` | `mavenSource` 写死 `LOADER_INSTALLER` 导致 Quilt API 无源；`orderedSources` 不看 `SourceMode` 导致 AUTO 先撞挂死主机（61.6s → 2.3s） |
| M12 | 六份文档同步、README、本看板 | — |
| M13 | `build.gradle.kts` 的 `fatJar`/`windowsLauncher`/`dist`、`packaging/windows/McxzLauncher.cs` | 沙箱禁写 `%LOCALAPPDATA%` 暴露「单文件 exe 无回退路径」，加三级缓存目录回退后才真正可用 |
| M14 | `ui/LogWindow`、视图菜单、`.github/workflows/{ci,release}.yml`、`README.md`、`THANKS.md`、`docs/images/*.png` | ①`LogWindow` 误 import 了 `javafx.beans.value.ReadOnlyBooleanProperty`（该类不在这个包里）导致编译失败，改为主动查询 `isShowing()`；②`readme-writer` 指出我任务书把发布版 jar 说成跨平台的，实际内含 Windows 原生库 |
