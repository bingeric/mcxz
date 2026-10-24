# 架构（ARCHITECTURE）

> 本文档描述**当前已实现**的结构。未实现的部分会显式标注 `[规划]`。
> 修改模块边界或依赖方向必须同时更新本文档并新增 ADR。

## 1. 系统边界

MCXZ 是一个**安装器**，输入是"用户选择的版本 + 加载器 + 目标目录"，输出是
"可被外部启动器识别的一套标准版本文件"。

```
┌──────────────────────────────────────────────────────────────┐
│                          app.ui (JavaFX)                     │
│   新建安装  |  下载任务  |  安装结果  |  设置/日志             │
└───────────────────────────┬──────────────────────────────────┘
                            │ 只调用应用服务，不发 HTTP、不解析 MC JSON
┌───────────────────────────▼──────────────────────────────────┐
│                      app.application                         │
│   用例编排：查询版本 → 构建 InstallPlan → 执行 → 校验 → 提交   │
└───┬───────────────┬───────────────┬───────────────┬──────────┘
    │               │               │               │
┌───▼───────┐ ┌─────▼──────┐ ┌──────▼──────┐ ┌──────▼────────┐
│app.metadata│ │ app.loader │ │ app.source  │ │ app.filesystem │
│  版本清单  │ │ vanilla    │ │ 官方/BMCLAPI│ │ 目标目录/提交  │
│  版本 JSON │ │ fabric     │ │ host 白名单 │ │ 原子写入/记录  │
│            │ │ quilt      │ │ 映射/回退   │ │                │
│            │ │ forge      │ │             │ │                │
│            │ │ neoforge   │ │             │ │                │
└───┬────────┘ └─────┬──────┘ └──────┬──────┘ └──────┬─────────┘
    │                │               │               │
    └────────────────┴───────┬───────┴───────────────┘
                             │
                    ┌────────▼─────────┐
                    │  app.download    │
                    │ 队列/并发/重试   │
                    │ 取消/临时文件    │
                    │ SHA1 校验/进度   │
                    └────────┬─────────┘
                             │
        ┌────────────────────┼────────────────────┐
   ┌────▼─────┐        ┌─────▼──────┐      ┌──────▼─────┐
   │app.domain│        │ app.runtime│      │ app.logging│
   │ 契约模型 │        │ OS/JDK 检测│      │ 日志/脱敏  │
   └──────────┘        └────────────┘      └────────────┘
```

## 2. 依赖方向（单向，禁止反向）

```
ui → application → {metadata, loader, source, download, filesystem}
                     ↓
                   domain  (被所有层依赖，自己不依赖任何层)
runtime / logging 是被依赖的横切关注点，只依赖 domain 与 JDK
```

**硬性约束：**

- `app.domain` **不依赖**任何其他 `app.*` 包，也不依赖 Jackson/JavaFX
- `app.ui` **不依赖** `app.source` / `app.download` 内部实现，只依赖 `app.application`
- `app.loader.*` **不依赖** `app.source`（镜像规则不得进加载器）
- `app.metadata` **不依赖** `app.download`（只产出"要下载什么"，不负责"怎么下"）
- `app.loader.*` **可以依赖** `app.metadata`（Maven 坐标语法由元数据格式定义，见
  `app.metadata.MavenCoordinates`）；除此之外加载器之间不互相依赖

`ERROR: 发现反向依赖视为架构缺陷，必须修复后再合并。`（可在评审中人工检查；
后续可引入 ArchUnit 自动校验。）

## 3. 包职责

| 包 | 职责 | 不该做的事 |
|---|---|---|
| `app.ui` | JavaFX 视图、ViewModel、UI 事件绑定、i18n 文案 | 发 HTTP、解析 MC JSON、执行安装器、算哈希 |
| `app.application` | 用例编排、任务生命周期、进度聚合、DTO 转换、**组合根 `AppContext`** | 直接做 HTTP 请求或文件 I/O 细节 |
| `app.domain` | 契约类型：`LoaderId`、`InstallPlan`、`DownloadTask`、`AppError`、`Note`、`SourceMode` | 依赖框架 |
| `app.metadata` | 版本清单/版本 JSON 解析，规则（rules）求值，生成文件清单，Maven 坐标与 `maven-metadata.xml` | 下载、写目标目录 |
| `app.source` | 官方源/BMCLAPI 的 URL 解析与映射、host/path 白名单、来源选择与回退 | 解析业务 JSON、写文件 |
| `app.download` | 队列、并发限制、重试、取消、临时文件、哈希校验、进度事件 | 决定"下载什么"（由上层给任务） |
| `app.filesystem` | 目标目录校验、冲突检测、原子提交、安装记录、远古版资源物化 | 网络访问 |
| `app.runtime` | OS/架构识别、目标 Java 版本需求检查、用户设置持久化 | UI 展示逻辑 |
| `app.logging` | 日志、诊断、脱敏、文件 sink | 业务决策 |
| `app.i18n` | 文案查表（`Messages`）与两套 bundle | 业务决策、拼装路径 |

**跨层约定（M8 之后新增）：**

- **文案不进领域类型**。`AppError` 携带的是 `messageKey + args`，不是已渲染的字符串；`Note` 同理。渲染发生在 UI 或日志边界（`describe()` / `describe(Locale)`），因此同一份错误对象在中文界面显示中文、在英文日志里显示英文。
- **日志行永远是英文**，界面文案跟随用户语言。这是刻意的：日志要能被贴进 issue 让所有人读懂。
- **组合根只有一个**：`AppContext` 手写装配，无反射无容器。镜像/源的知识全部留在 `app.source`，加载器只拿到按优先级排好的候选 URI 列表（`LoaderMetaSource`）。

## 4. 关键流程

### 4.1 安装流程（端到端）

```
用户输入(版本, 加载器, 目标目录)
   │
   ├─1. AppService.listVersions()          → metadata: 拉 version_manifest_v2
   │                                          source: 解析实际 URL（官方/镜像）
   │
   ├─2. AppService.buildPlan(...)          → metadata: 拉版本 JSON，解析 libraries/assets
   │                                          loader: 追加加载器 profile/安装器
   │                                          runtime: 检查 Java 需求
   │                                          domain: 产出 InstallPlan
   │
   ├─3. AppService.execute(plan)           → filesystem: 预检目标目录与冲突
   │       │                                  download: enqueue 所有 ManagedFile
   │       │                                    ├─ 并发下载到临时文件
   │       │                                    ├─ SHA1/大小校验
   │       │                                    └─ 重试/切源/取消
   │       └─ 进度事件 → application 聚合 → ui 更新（JavaFX 线程）
   │
   ├─4. loader.install()（仅 Forge/NeoForge）→ 调用安装器子进程，隔离临时目录
   │
   ├─5. 验证                              → 版本 JSON 存在、关键文件存在、
   │                                          版本 ID 正确、libraries 齐全
   │
   └─6. 原子提交 + 写安装记录              → 失败则清理/隔离不完整产物
```

### 4.2 下载任务生命周期

```
PENDING → QUEUED → RUNNING → {SUCCEEDED | FAILED | CANCELLED}
                        ↑         │
                        └─RETRY───┘ （可重试错误且未超次数）
```

- `CANCELLED` 是**终态**，不得回退
- 只有"写入成功 **且** 校验通过"才能进入 `SUCCEEDED`
- 同一个 `ManagedFile` 在同一 `InstallPlan` 内只下载一次（按目标路径去重）

### 4.3 失败安全

| 场景 | 行为 |
|---|---|
| 下载 200 但 SHA1 不符 | FAILED，删除临时文件，可切源重试 |
| 部分文件下载中断 | 不落盘到最终路径，临时文件丢弃 |
| 加载器安装器非 0 退出 | FAILED，保留日志到诊断目录，不提交产物 |
| 提交阶段异常 | 回滚已提交文件或标记目录为"不可用" |
| 用户取消 | 停止后续任务，清理临时文件，不产生成功 UI |

## 5. 共享契约（`app.domain`）

首版必须稳定的契约类型（变更需 Lead 批准 + ADR）：

| 类型 | 说明 |
|---|---|
| `LoaderId` | `VANILLA` / `FABRIC` / `QUILT` / `FORGE` / `NEOFORGE`，携带 `nameKey` 供 i18n 查表 |
| `MinecraftVersion` | 版本 id、类型（release/snapshot/old_beta/old_alpha）、发布时间 |
| `VersionCategory` | 界面选项卡的分类：`RELEASE` / `SNAPSHOT` / `OLD` / `APRIL_FOOLS` / `ALL`，`accepts(...)` 与 `classify(...)` 必须互相一致 |
| `ManagedFile` | 目标相对路径、大小、哈希(sha1/sha256)、下载 URL；路径逐段拒绝 `.`/`..`/空段 |
| `FileIntegrity` | `(size, sha1, sha256)`；`isVerifiable()` **只认 hash**，size 单独不算校验 |
| `DownloadSource` | 来源标识、基础 URL、支持的 `ResourceKind`、priority、**是否镜像**（`isOfficial() == !mirror`） |
| `SourceMode` | `AUTO` / `OFFICIAL_FIRST` / `MIRROR_FIRST` + `prefersMirrorMetadata()` |
| `DownloadTask` | 一个 `ManagedFile` 的下载状态与进度 |
| `InstallPlan` | 版本 id、加载器、目标目录、文件列表、步骤列表（`WriteTextStep` / `VerifyStep` / `ProcessorStep` / `MaterializeAssetsStep`） |
| `LoaderOptions` | 用户对加载器的可选要求（当前只有 `includeApi`） |
| `Note` | 可本地化的提示（`messageKey + args + detail`），取代裸 `String` warning |
| `InstallResult` | 成功/失败、产物路径、验证结果、错误 |
| `TaskState` | 任务状态枚举 |
| `AppError` | 错误类型 + `messageKey + args + detail + cause`，见 `ERROR_HANDLING_AND_LOGGING.md` |

`InstallPlan.InstallStep` 是 `sealed interface`，四种实现各有明确语义：

| 步骤 | 作用 | 由谁产出 |
|---|---|---|
| `WriteTextStep` | 把计划期生成的文本（版本 JSON / profile JSON）写到目标路径 | `InstallPlanner`、各 `LoaderProvider` |
| `VerifyStep` | 声明「这些文件必须已存在」 | `LoaderProvider` |
| `ProcessorStep` | 起一个 JVM 子进程跑 Forge/NeoForge 的 processor jar | `ForgeLoaderProvider` / `NeoForgeLoaderProvider` |
| `MaterializeAssetsStep` | 把远古版（`virtual` / `map_to_resources`）的资源对象物化到 `assets/virtual/<index>/` 或 `resources/` | `InstallPlanner` |

**为什么「物化资源」是步骤而不是文件**：`VanillaFileCollector` 的契约是「要下载哪些文件」；物化是在**已下载**的对象上做的本地文件操作，放进去会让下载层出现「不需要下载却要占一行」的假条目。

## 6. 关键设计决策

| 决策 | 理由 | ADR |
|---|---|---|
| GPL-3.0-only | 与参考的 HMCL 同代 GPL，兼容复用 | [0001](adr/0001-license-and-code-provenance.md) |
| JDK 21 + JavaFX | LTS、JavaFX 与 21 兼容良好、长期可维护 | [0002](adr/0002-jdk-and-ui-stack.md) |
| 单 Gradle 模块 | 首版规模不需要多模块，避免过度工程 | [0003](adr/0003-single-module-build.md) |
| `java.net.http` 而非 OkHttp | JDK 自带、无额外依赖、满足需求 | [0002](adr/0002-jdk-and-ui-stack.md) |
| 来源映射集中且白名单 | 防止 SSRF 与错误镜像映射 | [0004](adr/0004-source-mirror-strategy.md) |

## 7. 可扩展点（首版不做）

- 微软 OAuth 认证 → `app.auth`（新增）
- 启动游戏 → `app.launch`（新增）
- 整合包导入 → `app.modpack`（新增）
- 英语以外的语言 → 只需新增 `messages_<tag>.properties` 并在 `Messages.normalize` 里加一条映射；**i18n 框架本身已完成**（`app.i18n`，中英各 290 key）

扩展时**不得**把新逻辑塞进现有 loader 或 download，按新包边界添加。
