# 致谢

MCXZ 不是从零凭空写出来的。它跑在别人的库、别人的镜像和别人的公开文档上，
这一页把那些名字列清楚。

> 本页只是**致谢**，不构成许可证声明。许可与合规以 [`LICENSE`](LICENSE)、
> [`THIRD_PARTY_NOTICES.md`](THIRD_PARTY_NOTICES.md) 与 [`docs/LICENSING.md`](docs/LICENSING.md) 为准。

## 1. 第三方库

| 项目 | 版本 | 用途 | 许可证（SPDX） |
|---|---|---|---|
| [OpenJFX / JavaFX](https://openjfx.io/) | 21.0.6 | 图形界面：场景图、渲染、窗口、控件；含平台原生库 | `GPL-2.0 WITH Classpath-exception-2.0` |
| [Jackson](https://github.com/FasterXML/jackson)（FasterXML） | 2.18.2 | 解析版本清单、版本 JSON、加载器元数据与 Maven 索引 | `Apache-2.0` |
| [JUnit 5](https://junit.org/junit5/) | 5.11.4 | 单元测试框架（**仅测试期**） | `EPL-2.0` |
| [Gradle](https://gradle.org/) | 8.14.3（Wrapper） | 构建工具（**仅构建期**） | `Apache-2.0` |

**关于与 GPL-3.0-only 的兼容性，四者要分开说**：

- **JavaFX**：`GPL-2.0 WITH Classpath-exception-2.0`。Classpath 例外允许把它与更大的程序
  一起分发，不要求那个程序也改用 GPLv2，因此与 GPL-3.0-only 兼容。它**会进入**分发产物。
  它同时是 MCXZ 能打成单个 fat jar 的前提：把 JavaFX 放在 classpath 而不是模块路径上，
  才不需要 `module-path` 与 `jlink`。
- **Jackson**：`Apache-2.0`，与 GPL-3.0 单向兼容（Apache → GPL 可行）。它**会进入**分发产物，
  因此 `META-INF/LICENSE` 与 `META-INF/NOTICE` 原样保留在产物里（Apache-2.0 §4(d)）。
- **JUnit**：`EPL-2.0`。FSF 认定 EPL-2.0 **与 GPL 不兼容**，所以它**只出现在
  `testImplementation` / `testRuntimeOnly`**，**不进入**任何分发产物，也不产生分发义务。
  这条边界是硬性的：一旦有人把 JUnit 改成 `implementation`，必须立刻停下并上报
  （见 [`THIRD_PARTY_NOTICES.md`](THIRD_PARTY_NOTICES.md) §3）。
- **Gradle** 同样只在构建期使用，不进入产物。

`jpackage` 产物另会内置一份 JDK 运行时（GPLv2+CE），当前对外分发的 `dist/mcxz.jar` 与
`dist/MCXZ.exe` 都**不包含** JRE。

关于 JavaFX 还有一处值得单独写：它需要**按平台定制**的原生库（`.dll` / `.so` / `.dylib`），
`build.gradle.kts` 在构建时按当前 OS 与架构选择 classifier。因此本项目的发布 jar
内含的是 Windows 原生库，在其他平台上请从源码构建。

各组件的许可证原文位置、版本清单与分发义务逐项列在
[`THIRD_PARTY_NOTICES.md`](THIRD_PARTY_NOTICES.md)；源码复用情况（当前为零）见
[`docs/THIRD_PARTY_CODE.md`](docs/THIRD_PARTY_CODE.md)。

## 2. 数据源与镜像

MCXZ 自己几乎不产出数据，它只是把下面这些服务上的公开文件取回来、校验、放对位置。

### 2.1 官方数据源

| 来源 | 提供什么 |
|---|---|
| Mojang `piston-meta.mojang.com` | 版本清单 `version_manifest_v2.json`、单版本 JSON |
| Mojang 资源 CDN `resources.download.minecraft.net` | 游戏资源对象（Assets） |
| [FabricMC](https://fabricmc.net/) — `meta.fabricmc.net` / `maven.fabricmc.net` | Fabric loader 版本元数据、loader 与 API 构件 |
| [QuiltMC](https://quiltmc.org/) — `meta.quiltmc.org` / `maven.quiltmc.org` | Quilt loader 版本元数据、loader 与 Quilted Fabric API 构件 |
| [MinecraftForge](https://minecraftforge.net/) — `maven.minecraftforge.net` | Forge 构建列表、安装器与构件 |
| [NeoForged](https://neoforged.net/) — `maven.neoforged.net` | NeoForge 全部版本与构件 |

### 2.2 镜像

| 镜像 | 运营方 | 在本项目中的作用 |
|---|---|---|
| [BMCLAPI](https://bmclapi2.bangbang93.com/) | **[bangbang93](https://github.com/bangbang93)** 与 BMCLAPI 项目 | Mojang 元数据/资源、libraries、Fabric 与 Forge 元数据的镜像 |
| [CreeperHost](https://maven.creeperhost.net/) Maven 代理 | CreeperHost | NeoForge 与 Fabric Maven 的加速代理 |

**没有这两个镜像，这个工具在中国大陆基本无法工作。** 这不是客套话：在本机实测中，
`meta.fabricmc.net` 会间歇挂死到 138 秒，`maven.fabricmc.net` 拉取同一个 2 MB 的
Fabric API jar 需要 12 秒（经 CreeperHost 为 1.5 秒），`maven.minecraftforge.net`
能完成 TLS 握手但 6 MB 的响应体永不返回。这些是网络环境的事实，不是任何一方的过错，
但它们解释了为什么镜像必须是核心功能而不是附加项。

同样要说明的是**边界**：MCXZ 只对**已验证可用**的 host/path 前缀做改写，
逐条路由表与实测记录见 [`docs/SOURCES_AND_MIRRORS.md`](docs/SOURCES_AND_MIRRORS.md)。
已知镜像不覆盖的资源（例如 Quilt 元数据、NeoForge 元数据、Quilted Fabric API）
一律保持原样直连，宁可慢也不乱改——未知主机原样放行是刻意的设计，不是漏做。

### 2.3 格式与协议文档

launcher profile 与版本 JSON 的字段、目录布局、资源索引的 `virtual` / `map_to_resources`
语义，参考了 **Minecraft Wiki** 与社区公开文档的说明。这些是公开的协议与数据格式描述，
不是代码。

## 3. 参考过的开源项目

| 项目 | 许可证 | 参考了什么 |
|---|---|---|
| [HMCL](https://github.com/HMCL-dev/HMCL) | `GPL-3.0` + GPLv3 §7 附加要求 | 加载器支持矩阵的组织方式、镜像源按资源类型分类的思路、版本目录布局、用户可见的安装顺序 |
| [Prism Launcher](https://github.com/PrismLauncher/PrismLauncher) | `GPL-3.0` | 把安装拆成「准备 / 提交」两阶段的行为设计 |

**必须说清楚的一点：本项目不包含这些项目的任何一行代码。**

这里的「参考」指读过其公开行为、公开文档与用户界面流程，然后**自己重新设计并实现**。
这属于 `docs/THIRD_PARTY_CODE.md` §5 定义的「仅参考设计、未复制代码」，
在该文件的 §6 参考清单里逐条登记，并注明「是否复制代码：否」。
字段级的登记格式、审计方式与「参考 ≠ 复制」的证据要求都写在
[`docs/THIRD_PARTY_CODE.md`](docs/THIRD_PARTY_CODE.md) 里。

界面上的相似之处仅停留在「解决同一个问题往往得到相似的布局」这个层面。MCXZ 使用
独立名称与独立标识，与上述项目**无任何隶属或背书关系**；再分发修改版时必须改名（见
[`docs/LICENSING.md`](docs/LICENSING.md) §7）。

## 4. 个人贡献者

| 贡献者 | 贡献 |
|---|---|
| [bingeric](https://github.com/bingeric) | 项目发起、需求与真机验证 |

上表按添加顺序排列，随时可以加行。

## 如何加入这份名单

- 提一个 issue 或 PR，说明你做了什么（代码、文档、翻译、真机测试、镜像可用性反馈都算）。
- 真机验证类的贡献同样有价值：记录下「加载器版本 + 游戏版本 + 启动器及版本」，
  比一句「能用」有用得多。
- 本名单是按贡献致谢，不是贡献者许可协议，也不改变任何文件的许可归属。

再次感谢上面所有人和项目。没有你们，这只是一个会下载文件的窗口。
