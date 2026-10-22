# ADR 0004 — 来源映射集中且白名单

- 状态：已接受
- 日期：2026-10-21
- 决策者：项目发起人 + Lead

## 背景

MCXZ 需要从多个来源下载 Minecraft 元数据与文件：Mojang 官方端点，以及社区镜像
（BMCLAPI、CreeperHost）。这些镜像在部分网络环境下是**唯一可行**的路径——研究阶段
的实测记录显示，本机直连 `meta.fabricmc.net` 与 `maven.fabricmc.net` 会挂死、
`maven.neoforged.net` 的 DNS 解析到无关地址、`maven.minecraftforge.net` 超时。

但"引入镜像"有一个已知的破坏模式：**无条件域名替换**。典型错误实现是把下载 URL
里的官方域名一律换成镜像域名，结果是把镜像不托管的路径也重定向过去，得到 404 或
更糟——把请求发到错误的 host，产生 SSRF 面。

需要回答三个问题：

1. 谁有权知道"镜像存在"这件事？
2. 镜像能用在哪条路径上——由什么决定？
3. 遇到未知的来源时，失败还是猜？

## 决策

**来源解析集中在一个地方（`app.source`），镜像映射是一张显式白名单表，表外一律安全失败。**

具体到实现（`DefaultSourceResolver`）：

| 决策点 | 落地 |
|---|---|
| 唯一知识持有者 | `app.source.DefaultSourceResolver` 持有 `MIRROR_ROUTES`（逻辑路径 → BMCLAPI 路径）、`RETARGET_RULES`（绝对 URL 前缀 → 镜像前缀）、`CREEPERHOST_ROUTES`（绝对 URL 前缀 → CreeperHost 根） |
| 加载器不碰 URL | `app.loader.*` 只描述"要什么"（逻辑 group/path），由 `SourceResolver` 转成 URL |
| 表外行为 | `resolveMirror` 查不到路由时返回 `Optional.empty()`，注释原话：「Not a verified mirror route: refuse rather than guess a URL shape.」 |
| 前缀外行为 | `retarget` 前缀不匹配返回 `Optional.empty()`，URL 保持官方 |
| 未知 host | `HttpClients.isSecure` 只接受 https；`HttpFetcher` 对非 https 直接 `INTERNAL_ERROR`「拒绝使用非加密来源」 |
| 已知不可用路由 | 记录在 `KNOWN_GAPS`（`public`、**运行时不读**），防止有人误以为"只是没实现"而重新加上 |
| 镜像开关 | `officialOnly()` / `withMirror()` 两个工厂；`sourcesFor(kind)` 在镜像关闭时过滤 `isOfficial()` |

`MIRROR_ROUTES` 七条（全部在开发期对真实服务验证过）：

| 逻辑 group | BMCLAPI 路径 |
|---|---|
| `minecraft/manifest` | `mc/game/version_manifest_v2.json` |
| `minecraft/version-json` | `version/{0}/json`（唯一需要重排路径形状的路由，由 `resolveMirror` 特判） |
| `fabric/meta` | `fabric-meta` |
| `forge/meta` | `forge` |
| `forge/maven` | `maven` |
| `minecraft/asset` | `assets` |
| `minecraft/library` | `maven` |

`RETARGET_RULES` 五条（绝对前缀 → `https://bmclapi2.bangbang93.com/maven/` 与 `/assets/`）：
`resources.download.minecraft.net`、`libraries.minecraft.net`、`maven.minecraftforge.net`、
`maven.fabricmc.net`、`maven.quiltmc.org/repository/release/`。

`CREEPERHOST_ROUTES` 三条：`maven.neoforged.net/releases/` → `maven.creeperhost.net/`
（**必须剥掉 `releases/`**，否则 51 个 404）、`maven.minecraftforge.net/`、`libraries.minecraft.net/`。

## 理由

1. **安全失败优先于可用性**：猜一个 URL 形状的代价是"看起来在工作但内容是错的"，
   而拒绝映射的代价只是"这个文件从官方源下"——后者永远正确。
2. **单一知识点是可审计的前提**：所有镜像事实集中在一张表里，才能被测试
   （`DefaultSourceResolverTest`）、被文档引用（`docs/SOURCES_AND_MIRRORS.md`）、
   被人一眼看完。散落在 loader / UI 里的映射规则无法审计。
3. **`KNOWN_GAPS` 是负向知识**：知道"什么不能用"与知道"什么能用"同样重要。
   没有它，下一个 agent 会重新试探 `/quilt-meta` 并再踩一次 404。
4. **镜像必须可整体关闭**：镜像出问题时用户需要一条"只用官方"的退路，而不需要
   重新构建。`officialOnly()` 提供了这条退路。
5. **SSRF 面必须收敛**：URL 只能由白名单前缀 + 逻辑路径拼成，不能由任意用户输入
   决定 host。

## 后果

- **每次新增镜像路由都必须先实测**：把一条没验证过的路径写进 `MIRROR_ROUTES` 等于
  把"猜测"伪装成"事实"。验证方法见 `docs/SOURCES_AND_MIRRORS.md` §验证流程。
- **镜像不可用要靠"候选回退"而不是"预判断"**：`DownloadEngine.candidateUrls` 把
  官方 URL **始终追加在最后**，注释原话："the official host is always tried last so
  that a mirror missing an artifact cannot fail an install."
- **镜像缺失的构件会多花时间**：镜像命中 404 时该文件会继续走官方源与重试，用户
  感知为"慢一点"。这是刻意换取正确性的代价。
- **`KNOWN_GAPS` 会过时**：它是 2026-10 的快照，镜像可能修好也可能新增缺口。任何
  变更都必须同时更新这张表与 `docs/SOURCES_AND_MIRRORS.md`。
- **Forge / NeoForge 的库下载走 `retarget` 而非 `resolve`**：版本 JSON 里的 `url`
  字段是绝对 URL，只能做前缀改写。这就是 `RETARGET_RULES` 存在的原因，也是
  `libraries.minecraft.net` 与 `maven.minecraftforge.net` 必须同时出现在两张表里的原因。

## 被否决的方案

| 方案 | 否决理由 |
|---|---|
| **无条件域名替换**（把所有官方 host 换成镜像 host） | 会把镜像不托管的路径也重定向过去。实测证据：`bmclapi2 /quilt-meta/v3/...` 返回 404 `COMMON_NO_SUCH_OBJECT`；`bmclapi2 /maven/net/neoforged/...` 返回 404。无条件替换会把这些变成"安装失败且原因不明" |
| **镜像规则写在 loader 里** | 五个加载器各自维护一套映射，冲突与不一致不可避免；违反 `ARCHITECTURE.md` §2「`app.loader.*` 不依赖 `app.source`」 |
| **镜像规则写在 UI 里** | 违反分层；且 UI 不该知道 HTTP 语义 |
| **从 `mirrorList` 动态挑选镜像**（Forge installer 的做法） | MCXZ 不做动态发现：镜像必须是**经过验证的常量**。`mirrorList` 的内容不由我们控制，动态采用等于把 host 决定权交给远端 |
| **遇到未知 host 时按"最相似的规则"猜测映射** | 猜测出的 host 组合是未验证的请求目标，正是 SSRF 与错误下载的来源 |
| **允许 http 降级以兼容老旧镜像** | 所有源都是 https；`HttpClients.isSecure` 与 `HttpFetcher` 双重拒绝非 https。明文下载的游戏文件无法保证完整性来源 |

## 相关文档

| 想知道 | 看哪里 |
|---|---|
| 每一条路由的实测结果与状态 | [`docs/SOURCES_AND_MIRRORS.md`](../SOURCES_AND_MIRRORS.md) |
| 镜像如何参与下载回退 | [`docs/INSTALLATION_PIPELINE.md`](../INSTALLATION_PIPELINE.md) §下载阶段 |
| 模块边界与依赖方向 | [`docs/ARCHITECTURE.md`](../ARCHITECTURE.md) §2 |
| 错误类型与可重试性 | [`docs/ERROR_HANDLING_AND_LOGGING.md`](../ERROR_HANDLING_AND_LOGGING.md) |

## 待确认 / 未实测

| 项 | 状态 |
|---|---|
| `bmclapi2` 各路由的长期可用性 | 待确认（负责人：lead）——当前是 2026-10 快照，无自动巡检 |
| 是否要引入自动化的镜像健康检查 | 待确认（负责人：lead）——首版未实现 |
| Linux / macOS 上各镜像的可达性 | ⚪ 未实测——本机只在 Windows 上验证过 |
| `CREEPERHOST` 是否应成为默认开启 | 待确认（负责人：lead）——目前与 BMCLAPI 同为可关闭的镜像层 |
| `KNOWN_GAPS` 中三条（`quilt-meta` / `neoforge-meta` / `bmcl-maven`）的复查周期 | 待确认（负责人：lead） |
