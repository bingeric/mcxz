# 工作看板

> 多 Agent 协作的唯一进度真相。任何 Agent 开工前必须确认自己的任务在此表为
> `In Progress` 且负责人是自己。状态变更即时写回。
>
> 状态语义：`Pending` 未开始 / `In Progress` 进行中 / `Blocked` 被阻塞 /
> `Review` 待评审 / `Done` 完成。**`Done` 必须有真实执行过的验证记录**，
> 未运行的检查必须写"未运行"。

## 当前里程碑

**M0 项目骨架与文档** → 进行中

| 里程碑 | 内容 | 状态 |
|---|---|---|
| M0 | 仓库、构建、强制文档、CI 门禁 | In Progress |
| M1 | domain 契约 + source + filesystem + metadata | Pending |
| M2 | download + vanilla 安装全链路 | Pending |
| M3 | Fabric / Quilt 加载器 | Pending |
| M4 | Forge / NeoForge 加载器 | Pending |
| M5 | JavaFX UI + 应用编排 | Pending |
| M6 | 打包、真机安装验证、启动器兼容验证 | Pending |

## 任务表

| ID | 任务 | 负责人 | 状态 | 文件所有权 | 依赖 | 验收标准 |
|---|---|---|---|---|---|---|
| T-001 | 仓库与构建骨架 | lead | Done | `build.gradle.kts`、`settings.gradle.kts`、`gradle/**`、`.gitignore` | — | `gradlew.bat build` 通过 |
| T-002 | 强制文档（LICENSE/AGENTS/README/CONTRIBUTING/ARCHITECTURE/SETUP） | lead | Done | 上述文件、`docs/*.md`、`docs/adr/**` | — | 文件齐全且互相引用正确 |
| T-003 | 领域契约 `app.domain` | lead | In Progress | `src/main/java/io/github/mcxz/app/domain/**` | T-001 | 所有跨层类型可编译、失败安全不变量有约束 |
| T-004 | 来源解析 `app.source` | lead | In Progress | `src/main/java/io/github/mcxz/app/source/**` | T-003 | 镜像按已验证路径映射，未知失败安全 |
| T-005 | 文件系统层 `app.filesystem` | lead | In Progress | `src/main/java/io/github/mcxz/app/filesystem/**` | T-003 | 路径逃逸被拒、暂存区原子提交 |
| T-006 | 版本元数据解析 `app.metadata` | lead | Pending | `src/main/java/io/github/mcxz/app/metadata/**` | T-003 | 能从真实 manifest 解析出版本列表与版本 JSON |
| T-007 | 下载引擎 `app.download` | lead | Pending | `src/main/java/io/github/mcxz/app/download/**` | T-003,T-005 | 校验失败不当成功、并发、断点重试 |
| T-008 | Vanilla 安装器 | lead | Pending | `src/main/java/io/github/mcxz/app/loader/vanilla/**` | T-006,T-007 | 真实生成可被启动器识别的版本目录 |
| T-009 | Fabric/Quilt 加载器 | lead | Pending | `src/main/java/io/github/mcxz/app/loader/{fabric,quilt}/**` | T-008 | 真实安装 profile |
| T-010 | Forge/NeoForge 加载器 | lead | Pending | `src/main/java/io/github/mcxz/app/loader/{forge,neoforge}/**` | T-008 | 真实运行 installer 并落地 |
| T-011 | 应用编排 `app.application` | lead | Pending | `src/main/java/io/github/mcxz/app/application/**` | T-007,T-009,T-010 | 端到端安装一次成功 |
| T-012 | JavaFX UI `app.ui` | lead | Pending | `src/main/java/io/github/mcxz/app/ui/**` | T-011 | GUI 可启动、可完成一次安装 |
| T-013 | 打包与发行 | lead | Pending | `build.gradle.kts`、`docs/RELEASING.md` | T-012 | jpackage 产物可运行 |
| T-014 | 真实安装验证（5 类加载器） | lead | Pending | `.test-game/**`、`docs/LOADER_SUPPORT_MATRIX.md` | T-013 | 5 类加载器真实安装 + 产物核验 |
| T-015 | 启动器兼容验证 | user | Pending | 外部 HMCL/PCL | T-014 | 用户确认可被识别 |

## 契约变更请求

（暂无）

## 已完成任务的交接记录

见 `docs/agents/handoffs/`。
