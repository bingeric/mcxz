# 下载源与镜像（SOURCES_AND_MIRRORS）

> 这份文档回答什么问题：**MCXZ 允许从哪些主机取数据、镜像只覆盖哪些路径、镜像不可用时退到哪里、以及为什么不允许「无条件替换域名」？**

- 本文档事实截止时间：**2026-10-23**
- 验证等级：**代码表已逐行核对**（`DefaultSourceResolver.java` 的 10 个源 + 4 张映射表）；**镜像可达性为本机实测**（含失败样本）。凡未实测的条目在表格中显式标注。
- 事实来源：[`DefaultSourceResolver.java`](../src/main/java/io/github/mcxz/app/source/DefaultSourceResolver.java)、[`SourceResolver.java`](../src/main/java/io/github/mcxz/app/source/SourceResolver.java)、[`MetadataService.java`](../src/main/java/io/github/mcxz/app/metadata/MetadataService.java)、[`DownloadEngine.java`](../src/main/java/io/github/mcxz/app/download/DownloadEngine.java)、[`docs/research/forge-neoforge-install.md`](research/forge-neoforge-install.md)、决策记录 [`docs/adr/0004-source-mirror-strategy.md`](adr/0004-source-mirror-strategy.md)

## 1. 一句话规则

**只有 `MIRROR_ROUTES` / `RETARGET_RULES` / `CREEPERHOST_ROUTES` 里显式列出的路径前缀允许被改写；其余一律回退官方，绝不猜 URL 形状。**

这段规则对应的代码是 `DefaultSourceResolver.resolveMirror` 的注释原文：

> `// Not a verified mirror route: refuse rather than guess a URL shape.`

以及 `SourceResolver` 接口的类注释：

> The mapping is *per-path-template*, never per-domain. Rewriting `meta.fabricmc.net` wholesale would break any endpoint whose mirror counterpart has a different shape.

## 2. 十个下载源（`DownloadSource` 常量）

| 常量 | id | 显示名 | baseUri | 支持的 `ResourceKind` | priority | 是镜像 |
|---|---|---|---|---|---|---|
| `MOJANG` | `mojang` | Mojang 官方 | `https://piston-meta.mojang.com/` | VERSION_MANIFEST / VERSION_JSON / CLIENT_JAR | 0 | 否 |
| `MOJANG_RESOURCES` | `mojang-resources` | Mojang 资源 CDN | `https://resources.download.minecraft.net/` | ASSET | 0 | 否 |
| `FABRIC_OFFICIAL` | `fabric-official` | Fabric 官方 | `https://meta.fabricmc.net/` | LOADER_METADATA | 0 | 否 |
| `QUILT_OFFICIAL` | `quilt-official` | Quilt 官方 | `https://meta.quiltmc.org/` | LOADER_METADATA | 0 | 否 |
| `FABRIC_MAVEN` | `fabric-maven` | Fabric Maven | `https://maven.fabricmc.net/` | LOADER_METADATA / LIBRARY | 0 | 否 |
| `QUILT_MAVEN` | `quilt-maven` | Quilt Maven | `https://maven.quiltmc.org/repository/release/` | LOADER_METADATA / LIBRARY | 0 | 否 |
| `FORGE_OFFICIAL` | `forge-official` | Forge 官方 Maven | `https://maven.minecraftforge.net/` | LOADER_METADATA / LOADER_INSTALLER / LIBRARY | 0 | 否 |
| `NEOFORGE_OFFICIAL` | `neoforge-official` | NeoForged 官方 Maven | `https://maven.neoforged.net/releases/` | LOADER_METADATA / LOADER_INSTALLER / LIBRARY | 0 | 否 |
| `BMCLAPI` | `bmclapi` | BMCLAPI 镜像 | `https://bmclapi2.bangbang93.com/` | 全部 7 种 | 10 | **是** |
| `CREEPERHOST` | `creeperhost` | CreeperHost Maven 代理 | `https://maven.creeperhost.net/` | LOADER_METADATA / LOADER_INSTALLER / LIBRARY | 20 | **是** |

`FABRIC_MAVEN` / `QUILT_MAVEN` 与 `FABRIC_OFFICIAL` / `QUILT_OFFICIAL` 是**不同的主机**：前者是构件仓库（承载 Fabric API / Quilted Fabric API 的 jar 与 `maven-metadata.xml`），后者是元数据服务（`meta.*`，承载 loader 版本列表与 profile）。混用会让 companion API 的候选源列表为空——见 §14 的实测记录。

`ResourceKind` 共 7 种：`VERSION_MANIFEST`、`VERSION_JSON`、`ASSET`、`LIBRARY`、`CLIENT_JAR`、`LOADER_METADATA`、`LOADER_INSTALLER`。

**硬约束**：`DownloadSource` 的 compact 构造器强制 `"https".equalsIgnoreCase(baseUri.getScheme())`，否则抛 `IllegalArgumentException("Download sources must use https, got: ...")`。没有任何明文源可以作为「降级方案」被注册进来。

`priority` 只用于展示与排序意图；**实际尝试顺序由 `sourcesFor(kind)` 的注册顺序决定**（§4）。

## 3. 按资源种类注册的候选源

| `ResourceKind` | 候选顺序（`sourcesFor`） |
|---|---|
| `VERSION_MANIFEST` | `MOJANG` → `BMCLAPI` |
| `VERSION_JSON` | `MOJANG` → `BMCLAPI` |
| `CLIENT_JAR` | `MOJANG` → `BMCLAPI` |
| `ASSET` | `MOJANG_RESOURCES` → `BMCLAPI` |
| `LOADER_METADATA` | `FABRIC_OFFICIAL` → `QUILT_OFFICIAL` → `FABRIC_MAVEN` → `QUILT_MAVEN` → `FORGE_OFFICIAL` → `NEOFORGE_OFFICIAL` → `CREEPERHOST` → `BMCLAPI` |
| `LOADER_INSTALLER` | `FORGE_OFFICIAL` → `NEOFORGE_OFFICIAL` → `CREEPERHOST` → `BMCLAPI` |
| `LIBRARY` | `FABRIC_MAVEN` → `QUILT_MAVEN` → `FORGE_OFFICIAL` → `NEOFORGE_OFFICIAL` → `CREEPERHOST` → `BMCLAPI` |

**`LIBRARY` 必须包含 `FABRIC_MAVEN` / `QUILT_MAVEN`**：companion API（Fabric API / Quilted Fabric API）的 `maven-metadata.xml` 与 jar 都是 `LIBRARY` 请求。早期版本漏注册导致候选列表恒为空，最终报「找不到可用的下载源」——而文件其实就在 `maven.quiltmc.org` 上公开着。`CompanionApiWiringTest` 专门守这条不变量。

当用户选择「仅官方」（`SourceMode.OFFICIAL_FIRST` 对应 `forMode(OFFICIAL_FIRST)`）时，`sourcesFor` 会 **filter 掉所有 `isMirror()` 的源**，只剩 8 个官方源。**`isOfficial()` 的定义是 `!mirror`**（不是 `id.equals("mojang")`）——六个厂商主机（`meta.fabricmc.net`、`meta.quiltmc.org`、`maven.fabricmc.net`、`maven.quiltmc.org`、`maven.minecraftforge.net`、`maven.neoforged.net`）都是官方源，必须留在这条路径上。

## 4. 两种解析入口

`SourceResolver` 提供两条路径，用途不同：

| 方法 | 用途 | 候选来源 |
|---|---|---|
| `resolve(kind, source, ResourceRequest)` | **逻辑请求 → URL**（元数据、按种类拉取） | 按 `sourcesFor(kind)` 顺序逐个 `resolve`，取第一个非 empty |
| `retarget(absolute, source)` | **厂商给的绝对 URL → 镜像 URL**（payload、版本 JSON 里带的下载地址） | 只匹配已验证前缀，不匹配返回 `Optional.empty()` |

`MetadataService` 里两者都用到：

- `fetchFirst(what, kind, group, path)` → `sourcesFor(kind)` 循环 + `resolve()`；空则抛 `NOT_FOUND`「找不到可用的下载源」。
- `fetchAbsolute(official, preferMirror, what)` → 镜像 `retarget` 结果**在前**，官方 URL **追加在最后**。

`DownloadEngine.candidateUrls` 的同一条原则：**官方永远是最后一个候选**，镜像缺件不能让安装失败。

**`resolve()` 返回 `Optional.empty()` 不是错误**——它表示「这个源帮不了这个请求」，调用方继续试下一个（`SourceResolver` 接口注释明写）。

## 5. `MIRROR_ROUTES`：BMCLAPI 的 7 条已验证路由

逻辑组 → BMCLAPI 路径（前缀匹配，尾部原样拼接）。

| 组（group） | BMCLAPI 路径 | 用途 | 实测 |
|---|---|---|---|
| `minecraft/manifest` | `mc/game/version_manifest_v2.json` | 版本清单 | ✅ 200 |
| `minecraft/version-json` | `version/{id}/json` | 单版本 JSON（**特殊形状，见 §5.1**） | ✅ 200 |
| `fabric/meta` | `fabric-meta` | Fabric 加载器元数据 | ✅ 200（`/fabric-meta/v2/versions/loader` 293ms，255 条） |
| `forge/meta` | `forge` | Forge 构建列表 | ✅ 200（`/forge/minecraft/<mcver>`，4925–83809 bytes） |
| `forge/maven` | `maven` | Forge Maven 构件 | ✅ 200 |
| `minecraft/asset` | `assets` | 资源对象 | ✅ 200（`/assets/{first2}/{rest}`） |
| `minecraft/library` | `maven` | 库构件 | ✅ 200 |

### 5.1 `minecraft/version-json` 的形状差异

BMCLAPI 提供的是 `version/{id}/json`，**不是** piston 的路径形状。`resolveMirror` 为此单开一个分支：从请求路径里剥掉 `version/` 前缀与 `.json` 后缀，再拼成 `https://bmclapi2.bangbang93.com/version/<id>/json`。

这就是为什么 piston 元数据**不能**用前缀替换处理——`RETARGET_RULES` 里关于 piston 的注释原话：

> `// Piston metadata is served under /version/{id}/json, a different shape, so it is handled by resolve() rather than by prefix substitution.`

### 5.2 `minecraft/manifest` 的路径强制

`MOJANG` 源的 `minecraft/manifest` 分支**不读 `logical.path()`**，直接返回硬编码的 `https://piston-meta.mojang.com/mc/game/version_manifest_v2.json`。对应的 BMCLAPI 分支则把 tail 置空（`tail = ""`），因此最终 URL 正好是 `https://bmclapi2.bangbang93.com/mc/game/version_manifest_v2.json`。

## 6. `RETARGET_RULES`：能被改写到 BMCLAPI 的绝对前缀（5 条）

| 原始前缀 | 改写为 | 验证覆盖 |
|---|---|---|
| `https://resources.download.minecraft.net/` | `https://bmclapi2.bangbang93.com/assets/` | 资源 CDN 的两字符分片目录原样可用（**但实测比官方 CDN 慢 10 倍，见 §11.1**） |
| `https://libraries.minecraft.net/` | `https://bmclapi2.bangbang93.com/maven/` | 纯 Maven 路径 |
| `https://maven.minecraftforge.net/` | `https://bmclapi2.bangbang93.com/maven/` | Forge 构件及其传递依赖 |
| `https://maven.fabricmc.net/` | `https://bmclapi2.bangbang93.com/maven/` | fabric-loader、intermediary、sponge-mixin、`org/ow2/asm`；**不包含 fabric-api**（BMCL 对其 404） |
| `https://maven.quiltmc.org/repository/release/` | `https://bmclapi2.bangbang93.com/maven/` | `org/quiltmc/quilt-loader`、`hashed`、`quilt-json5`、`quilted-fabric-api` |

只做**精确前缀**匹配。任何不在此表中的主机（例如某个库把 URL 指向第三方 Maven）保持原样——`RETARGET_RULES` 的注释原话：「a library URL that points at an unknown Maven host still works when the mirror is enabled」。

## 7. `CREEPERHOST_ROUTES`：CreeperHost 的 4 条前缀

| 原始前缀 | 改写为 |
|---|---|
| `https://maven.neoforged.net/releases/` | `https://maven.creeperhost.net/`（**必须剥掉 `releases/`**） |
| `https://maven.minecraftforge.net/` | `https://maven.creeperhost.net/` |
| `https://libraries.minecraft.net/` | `https://maven.creeperhost.net/` |
| `https://maven.fabricmc.net/` | `https://maven.creeperhost.net/` |

存在的理由（`DefaultSourceResolver` 类注释）：`maven.neoforged.net` 在某些网络上解析到无关地址并直接超时。

覆盖范围（实测）：`net/neoforged`、`net/minecraftforge`、`com/mojang`、`net/fabricmc`、`org/ow2/asm`；**`org/quiltmc` 返回 404，所以 Quilt 路由被故意排除在 `CREEPERHOST_ROUTES` 之外**。

第四条（`maven.fabricmc.net`）的实测依据：同一份 2 MB 的 Fabric API jar，官方主机 **11999ms**，该代理 **1492ms**；`.sha1` 侧车同样可用（307ms）。

> 剥 `releases/` 不是可选项：不剥会让 NeoForge 的 51 个构件的 URL 全部 404。

## 8. `KNOWN_GAPS`：四个「试过、确认不可用」的缺口

`KNOWN_GAPS` 是 `public static final Map`，**运行时不读取**，唯一作用是让人不要再把它当成「只是还没实现」而加回去。

| key | 内容 |
|---|---|
| `quilt-meta` | `bmclapi2 /quilt-meta/v3/... returns 404 COMMON_NO_SUCH_OBJECT as of 2026-10; use https://meta.quiltmc.org directly` |
| `neoforge-meta` | `bmclapi2 /neoforge/minecraft/{ver} returns 404; there is no verified NeoForge mirror route, use maven.neoforged.net` |
| `bmcl-maven` | `bmclapi2 /maven/net/neoforged/... returns 404; Forge under /maven/ does work` |
| `assets-root` | `bmclapi2 /assets/ returns 404; the asset CDN route is bmclapi2 /assets/{first2}/{rest}` |

## 9. 本机实测的「已知不可用」主机（2026-10-23 复核）

这不是镜像路由问题，而是本机网络环境的既有事实。文档保留它们，是因为用户的网络环境同样可能如此，且它们解释了为什么必须有镜像。

| 主机 | 现象 |
|---|---|
| `meta.fabricmc.net` | 间歇性挂死可达 138 秒；一次修复实测中 `listLoaderVersions` 在 AUTO 模式下耗 61.6 秒（见 §11.2） |
| `maven.fabricmc.net` | 同一 2 MB 的 `fabric-api` jar 官方要 **11999 ms**，creeperhost 只要 1492 ms |
| `maven.neoforged.net` | DNS 被解析到无关地址（Facebook IP）后超时 |
| `maven.minecraftforge.net` | **能完成 TLS 握手，但 6 MB 的 body 永不返回**；`HttpRequest.timeout(2min)` 实测 148 秒仍不触发（见 [`docs/ERROR_HANDLING_AND_LOGGING.md`](ERROR_HANDLING_AND_LOGGING.md) 的看门狗一节） |
| `files.minecraftforge.net/net/minecraftforge/forge/promotions_slim.json` | 超时；曾出现 0 字节、曾 hang 超过 12 分钟 |
| `bmclapi2.bangbang93.com/forge/promotions_slim.json` | **404** |
| `bmclapi2.bangbang93.com/maven/net/minecraftforge/forge/maven-metadata.xml` | **挂死 > 300 秒** |
| `maven.creeperhost.net/.../promotions_slim.json` | **403** |

**后果（Forge 版本发现）**：走 `maven-metadata.xml`，候选源顺序由 `SourceResolver` 决定，实测可达者只有
`https://maven.creeperhost.net/`（**513 ms / 213313 B**，首选）与 `https://bmclapi2.bangbang93.com/maven/`
（**3869 ms / 136799 B**）；官方主机 **21724 ms** 且 6 MB 级别响应体会卡死，只作兜底。
**不能用** `promotions_slim.json`（官方超时、BMCL 404、creeperhost 403），也不能把 BMCL 的 `/maven/` 当首选——它会挂死。

> ⚠️ 陷阱：BMCL 镜像上确实存在一份 `promotions_slim.json`，但它是**过期快照**（1782 bytes，数据停在 1.15.2）。用它判定「最新版」会给出错误答案。

## 10. 「禁止无条件域名替换」到底在防什么

| 风险 | 无条件替换的后果 | 本项目的做法 |
|---|---|---|
| 路径形状不同 | `piston-meta` 的 `/v1/packages/<hash>/<v>.json` 被换成镜像上不存在的路径 → 404 | 只对 `MIRROR_ROUTES` 里的组做映射 |
| 镜像不覆盖某类资源 | Quilt 元数据被送往 BMCLAPI → 404 且**没有任何回退** | `quilt-meta` 写进 `KNOWN_GAPS`，永不改写 |
| 元数据里带有第三方主机 | 未知 Maven 主机的库被改写到镜像 → 404 | 前缀不匹配即保留原 URL |
| 降级到明文 | 有人「顺手」加一个 http 源 | `DownloadSource` 构造器强制 https；`HttpFetcher` 对非 https 直接 `INTERNAL_ERROR`「拒绝使用非加密来源」 |
| SSRF | 服务端可控 URL 打到内网 | `GameDirectory.resolve` 拒绝绝对路径/盘符/逃逸；来源白名单集中 |

## 11. 元数据镜像 vs payload 镜像的区别

| 维度 | 元数据（JSON） | payload（jar / asset） |
|---|---|---|
| 走哪条路径 | `MetadataService.fetchFirst` / `fetchAbsolute` | `DownloadEngine.candidateUrls` |
| 首选顺序 | `AppContext.orderedSources(...)` 按 `SourceMode.prefersMirrorMetadata()` 重排 | 镜像 retarget 结果按 `priority` 排序（`candidateUrls`） |
| 官方位置 | `fetchFirst` 中按重排结果；`fetchAbsolute` 中是**最后** | **永远最后**（除非 `preferOfficialFirst`） |
| 失败处理 | 每个候选都试，全失败抛最后一个 error | 每个候选 3 次；确定性错误（404、校验不符）直接换下一个 |
| 开关 | `SourceMode`（三档） | `SourceMode`（三档）+ `preferOfficialFirst(URI)` 逐路由偏好 |

### 11.1 `preferOfficialFirst`：为什么资源对象反过来优先官方

`DefaultSourceResolver.preferOfficialFirst(URI)` 对 `https://resources.download.minecraft.net/` 前缀返回 `true`，即**这一个路由上官方优先于镜像**，与其它所有路由相反。

实测依据：同一批资源对象，官方 CDN **26.5 files/s / 5339 KB/s**，BMCL 镜像 **2.5 files/s / 503 KB/s**——镜像慢一个数量级。资源对象占安装体积的绝大部分（一个 1.20.1 安装约 3575 个对象 / 约 400 MB），所以这个路由的排序错误会让整个安装慢十倍。

### 11.2 元数据排序的实测代价

`AppContext.orderedSources` 曾经只在 `MIRROR_FIRST` 时把镜像提前，而 `AUTO` 模式的首位仍是厂商官方主机。本机 `meta.fabricmc.net` 会挂死，实测列出 Fabric loader 版本：

| `SourceMode` | 修复前 | 修复后 |
|---|---|---|
| `AUTO` | **61648 ms** | **2304 ms** |
| `MIRROR_FIRST` | 4877 ms | 3346 ms |
| `OFFICIAL_FIRST` | 68199 ms 失败（`Reading from meta.fabricmc.net stalled`） | 65041 ms 失败（同样诚实） |

`OFFICIAL_FIRST` 的失败是**正确行为**：用户明确要求官方源，而官方源在本机不可达；静默回退到镜像会违背 §12 的承诺。`AppContextTest` 用离线断言守住这三条排序规则。

## 12. 用户可见的开关：三档 `SourceMode`

| 档位 | `messageKey` | `prefersMirrorMetadata()` | 效果 |
|---|---|---|---|
| `AUTO`（默认） | `source.mode.auto` | `true` | 元数据走镜像优先、官方兜底；payload 按 §11 的规则 |
| `OFFICIAL_FIRST` | `source.mode.officialFirst` | `false` | 元数据先问厂商官方主机；payload 官方优先 |
| `MIRROR_FIRST` | `source.mode.mirrorFirst` | `true` | 所有候选都按镜像优先 |

实现入口：

| 入口 | 作用 |
|---|---|
| `DefaultSourceResolver.forMode(SourceMode)` | 构造对应档位的解析器 |
| `DefaultSourceResolver.setMode(SourceMode)` | **可热切换**（`volatile` 字段），UI 改档位后无需重建 `AppContext` |
| `AppContext.create(SourceMode, Consumer<String>...)` | 组合根按档位装配；启动日志 `MCXZ starting, download source mode: <MODE>` |
| `AppContext.setSourceMode(SourceMode)` | 运行时切换并记录一行日志 |
| `AppService.listMinecraftVersions(boolean includeSnapshots, boolean preferMirror)` | 元数据层是否优先用镜像 |
| `AppService.plan(..., boolean preferMirror, LoaderOptions)` | 规划阶段的加载器 profile 是否优先用镜像 |

**用户选择「优先官方」时，官方主机不可达就如实失败，不静默回退镜像**——这正是 §11.2 里 `OFFICIAL_FIRST` 65 秒后报 `Reading from meta.fabricmc.net stalled` 的原因（`SourceResolver` 注释：「A user who asked for official sources only must not be silently routed through a mirror」）。

**「自动」不等于「永远镜像」**：`preferOfficialFirst` 仍然让资源对象优先走官方 CDN（§11.1），因为那是实测更快的路径。

## 13. 新增一条镜像路由的准入清单

1. 用真实请求验证该路径返回 200 且内容是**预期格式**（不是 HTML 错误页、不是过期快照）。
2. 记录验证日期与响应大小/耗时。
3. 在 `MIRROR_ROUTES`（逻辑组）或 `RETARGET_RULES`（绝对前缀）里加一行，**不要**加通配。
4. 如果失败过，把它写进 `KNOWN_GAPS` 而不是留个 TODO。
5. 在 `DefaultSourceResolverTest`（`src/test/java/io/github/mcxz/app/source/DefaultSourceResolverTest.java`）补断言。
6. 更新本文件 §5 / §6 的表格与 §9 的实测记录。
7. **确认回退路径仍然存在**：官方 URL 必须仍排在最后。

## 14. 待确认 / 未实测

| 项 | 状态 |
|---|---|
| `officialOnly()` 会过滤掉厂商官方源 | ✅ **已修**（缺陷 3）：`DownloadSource` 增加 `mirror` 组件，`isOfficial()` 改为 `!mirror`，六个厂商主机都正确保留在「仅官方」路径上。`DefaultSourceResolverTest` 覆盖 |
| companion API 的 `LIBRARY` 候选源 | ✅ **已修**（缺陷 13）：`FABRIC_MAVEN` / `QUILT_MAVEN` 注册进 `LIBRARY`。此前 `mavenSource(...)` 写死用 `LOADER_INSTALLER` 查源，导致候选恒空、报「找不到可用的下载源」。`CompanionApiWiringTest` 覆盖 |
| 元数据候选源排序 | ✅ **已修**（缺陷 12）：`orderedSources` 现在按 `SourceMode.prefersMirrorMetadata()` 重排，AUTO 从 61.6s 降到 2.3s。`AppContextTest` 覆盖 |
| `CREEPERHOST` 在 `LOADER_METADATA` 中位于 `NEOFORGE_OFFICIAL` 之后 | ⚪ 仍有：`OFFICIAL_FIRST` 下会先超时一次。这是档位语义的必然结果，不视为缺陷 |
| Fabric API 与 Quilted Fabric API 的镜像路线 | Fabric API：CreeperHost ✅ / BMCL ❌ 404；Quilted Fabric API：**无任何镜像**（CreeperHost 与 BMCL 均 404），只能走 `maven.quiltmc.org` |
| Quilt 元数据的镜像路线 | ❌ 已知不可用（`KNOWN_GAPS.quilt-meta`） |
| NeoForge 元数据的镜像路线 | ❌ 已知不可用（`KNOWN_GAPS.neoforge-meta`），只能靠 CreeperHost 的 Maven 代理 |
| `bmclapi2.bangbang93.com` 的整体可用性 SLA | 待确认（负责人：lead）——无官方承诺，只能按实测记录 |
| CreeperHost 是否长期稳定提供代理 | 待确认（负责人：lead）——第三方社区主机，无 SLA |
| Linux / macOS 下的主机可达性 | ⚪ 未实测——本机只在 Windows 11 上验证 |
| `+` 在 Maven URL 中的编码 | ⚪ 实测：Quilt Maven **必须原样保留 `+`**（`%2B` → 404）；Fabric 官方与 CreeperHost 两者都接受（原样快约 5 倍）。`MavenCoordinates.artifactUrl` 不做编码，正好符合要求 |
