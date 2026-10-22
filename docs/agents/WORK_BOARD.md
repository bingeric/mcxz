# 工作看板

> 多 Agent 协作的唯一进度真相。任何 Agent 开工前必须确认自己的任务在此表为
> `In Progress` 且负责人是自己。状态变更即时写回。
>
> 状态语义：`Pending` 未开始 / `In Progress` 进行中 / `Blocked` 被阻塞 /
> `Review` 待评审 / `Done` 完成。**`Done` 必须有真实执行过的验证记录**，
> 未运行的检查必须写"未运行"。

## 当前里程碑

**M6 打包、真机安装验证、启动器兼容验证** → 进行中（安装验证已完成，仅剩启动器兼容验证）

| 里程碑 | 内容 | 状态 |
|---|---|---|
| M0 | 仓库、构建、强制文档、CI 门禁 | Done |
| M1 | domain 契约 + source + filesystem + metadata | Done |
| M2 | download + vanilla 安装全链路 | Done |
| M3 | Fabric / Quilt 加载器 | Done |
| M4 | Forge / NeoForge 加载器 | Done |
| M5 | JavaFX UI + 应用编排 | Done |
| M6 | 打包、真机安装验证、启动器兼容验证 | In Progress（安装验证 Done，启动器验证待用户） |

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
| T-011 | 应用编排 `app.application` | lead | Done | `src/main/java/io/github/mcxz/app/application/**` | T-007,T-009,T-010 | 端到端安装一次成功 ✅ 五次 |
| T-012 | JavaFX UI `app.ui` | lead | Done | `src/main/java/io/github/mcxz/app/ui/**`、`src/main/resources/**` | T-011 | GUI 可启动、可完成一次安装 ✅ 截图验收 |
| T-013 | 打包与发行 | lead | Review | `build.gradle.kts`、`docs/RELEASING.md` | T-012 | jpackage 任务已配置；**沙箱内无法验证产物（目标目录不可写）** |
| T-014 | 真实安装验证（5 类加载器） | lead | Done | `.test-game*/**`、`docs/LOADER_SUPPORT_MATRIX.md` | T-012 | 5 类加载器真实安装 + 产物核验 ✅ 全部通过 |
| T-015 | 启动器兼容验证 | user | Pending | 外部 HMCL/PCL | T-014 | 用户确认可被识别 |

## 契约变更请求

（暂无）

## 已完成任务的交接记录

- T-010：`loader-researcher` 交付 Forge/NeoForge provider（方案 B）。它修掉两个真实产品缺陷：install_profile 与 version.json 的库重叠导致重复下载；`candidates()` 被传入落盘路径而非源根相对路径导致候选全部 404。
- `docs-writer`：交付 14 份文档（THIRD_PARTY_NOTICES、LICENSING、THIRD_PARTY_CODE、TESTING、RELEASING、ERROR_HANDLING_AND_LOGGING、INSTALLATION_PIPELINE、LAUNCHER_COMPATIBILITY、LOADER_SUPPORT_MATRIX、SOURCES_AND_MIRRORS、adr/0004、agents 模板三件）。
- `test-writer`：交付 download/filesystem 两包共 53 个测试，并发现两个真实缺陷（镜像优先级排序、worker 异常导致文件从 BatchResult 消失）。

## 质量门禁实况（2026-10-22）

| 命令 | 结果 |
|---|---|
| `.\gradlew.bat test` | ✅ BUILD SUCCESSFUL，**294 tests / 0 failures / 0 errors**（22 suite） |
| `.\gradlew.bat check` | ✅ BUILD SUCCESSFUL |
| `.\gradlew.bat build -x integrationTest` | ✅ BUILD SUCCESSFUL |
| `.\gradlew.bat integrationTest` | ✅ 五次真实安装全部 PASSED（vanilla / fabric / quilt / forge / neoforge） |
| `jpackageImage` | ⚪ **未运行**——沙箱内 jpackage 对任何目录报「目标目录不可写」 |
