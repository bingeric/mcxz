# Forge / NeoForge 安装机制研究报告

> 研究对象：MCXZ（Minecraft Java Edition 安装工具）如何为 Forge / NeoForge 产出可被 HMCL / PCL 识别的安装结果。
> 研究方式：**全部为实测**。下载、解包、字节码阅读、离线安装、启动验证均在本机 `D:\mcxz\.bootstrap\research\` 内完成。
> 所有网络请求通过 Java `HttpClient` 单文件程序完成（本机 PowerShell `Invoke-WebRequest` / `curl.exe` 因 schannel 报 `SEC_E_NO_CREDENTIALS` 不可用）。
> 未实测的推断在文中一律显式标注「未实测」。

---

# 0. 结论先行（摘要）

## 0.1 六条核心结论

1. **必须跑 processor。不跑装不上也启动不了。** Forge 1.20.1 客户端启动时会去找三个 **只可能由 processor 生成** 的产物：
   `net.minecraft:client:1.20.1-20230612.114412:srg`、`...:extra`、`net.minecraftforge:forge:1.20.1-47.4.0:client`。
   缺失时启动直接崩在 `FMLLoader.beginModScan`。这三个 artifact **在 Maven 上全部 404**（已实测），不可能通过"多下几个库"绕过。
2. **installer jar 自带完整的、可直接落盘的 launcher profile。** jar 根目录同时含 `version.json` 与 `install_profile.json`；`version.json` 的 `id` / `inheritsFrom` / `mainClass` / `libraries` / `arguments` 齐全，installer 就是把它**原样**复制到 `versions/<id>/<id>.json`。
3. **官方 installer 可以完全离线跑通**（`--offline` + 预置 libraries），1.14.4 / 1.20.1 / 21.1.264(NeoForge) 三个样本都得到 `EXITCODE=0` 与 `Successfully installed client into launcher.`，且**零网络请求**（1.14.4 样本实测 0 次）。
4. **`--mirror https://maven.creeperhost.net/` 在 Forge 上可用、在 NeoForge 上无效。** Forge 1.20.1 / 26.3 用该 mirror 全部下载走 creeperhost（0 次 `maven.minecraftforge.net`）；NeoForge installer 对 `net.neoforged:*` 的 URL **完全无视 `--mirror`**，82 次直连 `maven.neoforged.net` 超时后失败。
5. **`--offline` 管不住 processor 内部的网络访问。** Forge 1.20.1 的 `DOWNLOAD_MOJMAPS` processor 是独立 JVM，绕开 `DownloadUtils.OFFLINE_MODE`，实测仍会去 `piston-data.mojang.com` 拉 `client.txt`。必须在安装前预置该文件。
6. **安装成功 ≠ 能启动。** Java 21 下四个 installer 全部正常（`--help` 均 `EXITCODE=0`），Forge 1.20.1 / NeoForge 21.1.264 装完实测能进主菜单；但 **Forge 1.14.4 在 Java 21 上装得成、起不来**（ModLauncher 4.1.0 的 `Java9ClassLoaderUtil` 在 JDK21 抛 `NoSuchFieldException: ucp`）。Java 版本要求是「逐 MC 版本」的，不是「逐工具」的。

## 0.2 推荐方案：**方案 B（自建安装流程，但直接调用官方 processor jar）**

不是"重写 6 个 processor"，而是：

- **下载层归我们**：解析 `version.json` + `install_profile.json`，把所有 library、所有 processor jar、以及 Mojang mappings，**全部经 `app.download.DownloadEngine`** 下载并按 `downloads.artifact.path` 落盘。
- **执行层用官方 processor**：按 `install_profile.processors` 逐条 `java -cp <classpath> <jar 主类> <args>` 起子进程跑，占位符（`{MINECRAFT_JAR}` `{BINPATCH}` `{SIDE}` `{ROOT}` `{INSTALLER}` `{LIBRARY_DIR}` `{MC_*}`）由我们自己替换。**不重写 jarsplitter / FART / binarypatcher / installertools 的算法**——它们本身就是 Maven 上的普通 jar，重写既无收益又有 GPL/正确性风险。
- **落盘归我们**：`version.json` 原样写到 `versions/<id>/<id>.json`；`launcher_profiles.json` 由我们按需创建/合并（我们不应依赖用户先跑过官方启动器）。

**一句话理由**：安装器"能离线跑通"的前提本身就是"我们得先把它要的一切都下好并放到正确路径"——那一步做完，方案 A 相对方案 B 只剩「省一次子进程编排」，却要付出「下载层被绕过、进度不可见、镜像策略不可控、`launcher_profiles.json` 依赖、任意目录下留下副作用」五项代价；而在 NeoForge 上 `--mirror` 根本不生效，方案 A 连"少做一步"的优势都没有。

**但要吸收方案 A 的两个正确做法**（见 §5.3）：用官方的 processor 可执行 jar（而非自己实现），以及用 `install_profile.data` 的 `[*]`/`'...'` 语法规则（而非自创规则）解析数据项。

## 0.3 方案在三个 MC 版本上的适用性差异

| MC 版本 | client 侧 processor 数量 | 关键差异 | 方案 B 复杂度 |
|---|---|---|---|
| 1.14.4（Forge 28.2.30，`spec: 0`） | **4**（installertools / jarsplitter / SpecialSource / binarypatcher） | 无 `sides` 字段（全侧通用）；`data` 用 `slim-stable`/`extra-stable`/`srg` 旧命名；`install_profile.path` 有值；installer 内有 `/maven/` 嵌入构件；**启动需 Java 8** | 中（要兼容 spec 0） |
| 1.20.1（Forge 47.4.0，`spec: 1`） | **6**（MCP_DATA / DOWNLOAD_MOJMAPS / MERGE_MAPPING / jarsplitter / FART / binarypatcher） | 最复杂：需要两套 mappings 合并；`DOWNLOAD_MOJMAPS` 联网；`path: null`；installer 无 `/maven/` | 高（本报告的主样本） |
| 1.21.1（NeoForge 21.1.264，`spec: 1`） | **6**（同上，工具全部换成 `net.neoforged.installertools:*`） | processor 无 `outputs`（没有输出 hash 可校验）；`data` 无 `*_SHA`；官方 installer `--mirror` 无效 | 高 |
| 26.3（Forge 66.0.13） | **1**（binarypatcher，带 `--marker .forge_patched_minecraft`） | pipeline 大幅简化，mappings/srg/slim 全部消失；`mainClass` 改为 `net.minecraftforge.bootstrap.ForgeBootstrap` | **低** |
| 26.3（NeoForge 26.3.0.95） | **1**（installertools `PROCESS_MINECRAFT_JAR`） | 同上，更简；`mainClass` = `net.neoforged.fml.startup.Client` | **低** |

> 结论：**方案 B 的复杂度是随 MC 版本下降的**。1.20.1 是最难的一档，26.3 已经简化到"一条 binarypatcher"。先把 1.20.1/1.21.1 这条最难的腿走通，26.3 是纯收益。至于 1.14.4，安装逻辑只多一个 spec 0 分支，**它真正的门槛是启动需要 Java 8**。

---

# 1. Q1：Forge 安装器 jar 的内部结构

## 1.1 样本

```
https://bmclapi2.bangbang93.com/maven/net/minecraftforge/forge/1.20.1-47.4.0/forge-1.20.1-47.4.0-installer.jar
HTTP 200  979ms  6056587 bytes
```

落盘 `D:\mcxz\.bootstrap\research\forge-1.20.1-47.4.0-installer.jar`，**共 356 个条目**。

`META-INF/MANIFEST.MF`：

```
Main-Class: net.minecraftforge.installer.SimpleInstaller
Specification-Title: Installer
Specification-Version: 2.2
Implementation-Title: SimpleInstaller
Implementation-Version: 2.2.9
```

jar 是**签名**的（`META-INF/FORGE.SF`、`META-INF/FORGE.RSA`，SHA-384 摘要）。

## 1.2 jar 根目录有哪些非 class 条目

```
CREDITS.txt
LICENSE.txt
META-INF/MANIFEST.MF (46906)
META-INF/FORGE.SF
META-INF/FORGE.RSA
META-INF/maven/com.google.code.gson/gson/...
META-INF/maven/net.sf.jopt-simple/jopt-simple/...
big_logo.png
changelog.txt
changelog
install_profile.json       39109     ← 有
version.json               16612     ← 有
data/client.lzma         2764750     ← binary patch（客户端）
data/server.lzma         2752271
data/run.bat                  373
data/run.sh                   365
data/win_args.txt            5219
data/unix_args.txt           5219
data/user_jvm_args.txt        339
```

**关键否定事实**：这个 jar **没有 `/maven/` 目录，也没有 `/cache/` 目录**。
（对比：1.14.4 的 installer 有 `/maven/net/minecraftforge/forge/1.14.4-28.2.30/`；26.3 的 installer 有 `/maven/.../forge-26.3-66.0.13-universal.jar`。）
这决定了 `DownloadUtils.downloadLibrary` 里那条 `getResourceAsStream("/maven/" + path)` 的"从 installer 内提取"分支，**在 1.20.1 上永远走不到**——1.20.1 的库必须真实下载。

## 1.3 `version.json` —— 是可直接落盘的启动 profile（**是的**）

顶层字段（顺序即文件顺序）：

```
_comment_
id
time
releaseTime
type
mainClass
inheritsFrom
logging
arguments   { game, jvm }
libraries   29 项
```

实际值：

| 字段 | 值 |
|---|---|
| `id` | `1.20.1-forge-47.4.0` |
| `time` / `releaseTime` | `2025-03-04T23:54:25+00:00` |
| `type` | `release` |
| `inheritsFrom` | `1.20.1` |
| `mainClass` | `cpw.mods.bootstraplauncher.BootstrapLauncher` |
| `logging` | `{}`（空对象） |

`_comment_` 是一个字符串数组，内容是 Forge 的免责声明：

```json
"_comment_": [
  "Please do not automate the download and installation of Forge.",
  "Our efforts are supported by ads from the download page.",
  "If you MUST automate this, please consider supporting the project through https://www.patreon.com/LexManos/"
]
```

> 这条 `_comment_` 会**原样**出现在安装后的 `versions/<id>/<id>.json` 里（实测 26.3 的产物确认，见 §4.5）。它不影响 HMCL/PCL 解析，但值得知道它来自哪里。

`arguments.game`（11 个元素）：

```json
["--launchTarget","forgeclient",
 "--fml.forgeVersion","47.4.0",
 "--fml.mcVersion","1.20.1",
 "--fml.forgeGroup","net.minecraftforge",
 "--fml.mcpVersion","20230612.114412"]
```

`arguments.jvm`（16 个元素，这里按原顺序贴出关键项）：

```
-Djava.net.preferIPv6Addresses=system
-DignoreList=bootstraplauncher,securejarhandler,asm-commons,asm-util,asm-analysis,asm-tree,asm,JarJarFileSystems,client-extra,fmlcore,javafmllanguage,lowcodelanguage,mclanguage,forge-,${version_name}.jar
-DmergeModules=jna-5.10.0.jar,jna-platform-5.10.0.jar
-DlibraryDirectory=${library_directory}
-p
  ${library_directory}/cpw/mods/bootstraplauncher/1.1.2/bootstraplauncher-1.1.2.jar
  :${library_directory}/cpw/mods/securejarhandler/2.1.10/securejarhandler-2.1.10.jar
  :.../asm-commons/9.7.1/...  :.../asm-util/9.7.1/...  :.../asm-analysis/9.7.1/...
  :.../asm-tree/9.7.1/...     :.../asm/9.7.1/...
  :${library_directory}/net/minecraftforge/JarJarFileSystems/0.3.19/JarJarFileSystems-0.3.19.jar
  （以上由 ${classpath_separator} 连接成单个参数）
--add-modules ALL-MODULE-PATH
--add-opens  java.base/java.util.jar=cpw.mods.securejarhandler
--add-opens  java.base/java.lang.invoke=cpw.mods.securejarhandler
--add-exports java.base/sun.security.util=cpw.mods.securejarhandler
--add-exports jdk.naming.dns/com.sun.jndi.dns=java.naming
```

**它是可以直接写进 `versions/<id>/<id>.json` 的 profile**，只要启动器会替换 `${library_directory}` / `${version_name}` / `${classpath_separator}` 三个占位符。HMCL/PCL 会替换（这是标准 `inheritsFrom` profile 写法）。

⚠️ **实测踩坑（写进实现备忘）**：`-DignoreList` 里的 `${version_name}` **必须替换成原版版本号 `1.20.1`，不是 profile id `1.20.1-forge-47.4.0`**。用后者实测报：

```
java.lang.module.ResolutionException: Module minecraft contains package net.minecraft.client.main,
  module _1._20._1 exports package net.minecraft.client.main to minecraft
```

原因：srg jar 的模块名是 `minecraft`，原版 jar 的模块名由文件名推出（`_1._20._1`），ignoreList 没排除掉原版 jar 就会撞包。

`libraries`（29 项）的元素形态与 Mojang 官方完全一致：

```json
{
  "name": "cpw.mods:securejarhandler:2.1.10",
  "downloads": {
    "artifact": {
      "path": "cpw/mods/securejarhandler/2.1.10/securejarhandler-2.1.10.jar",
      "url":  "https://maven.minecraftforge.net/cpw/mods/securejarhandler/2.1.10/securejarhandler-2.1.10.jar",
      "sha1": "...",
      "size": 123456
    }
  }
}
```

**关键否定事实**：这 29 个 library 里 **没有任何** `client-*-srg.jar` / `*-extra.jar` / `forge-*-client.jar`。
即：**`version.json` 描述的"要加载什么"和 `install_profile.json` 描述的"要生成什么"是两套互不重叠的东西**——这正是 Q2 的答案的根基。

## 1.4 `install_profile.json` 的结构

顶层字段：`_comment_, spec, profile, version, path, minecraft, serverJarPath, data, processors, libraries, icon, logo, mirrorList, welcome, json`

| 字段 | 值（1.20.1-47.4.0） |
|---|---|
| `spec` | `1` |
| `minecraft` | `1.20.1` |
| `version` | `1.20.1-forge-47.4.0` |
| `path` | `null` |
| `profile` | `forge` |
| `json` | `/version.json`（**installer jar 内资源路径**） |
| `serverJarPath` | `{LIBRARY_DIR}/net/minecraft/server/{MINECRAFT_VERSION}/server-{MINECRAFT_VERSION}.jar` |
| `logo` | `/big_logo.png` |
| `mirrorList` | `https://files.minecraftforge.net/mirrors-2.0.json` |
| `welcome` | `Welcome to the simple Forge installer.` |
| `icon` | `data:image/png;base64,...`（大段 base64，写进 `launcher_profiles.json`） |
| `libraries` | **36 项** |
| `processors` | **10 条** |

### 1.4.1 `libraries` 元素形态

和 `version.json` 同构：`{ name, downloads: { artifact: { path, url, sha1, size } } }`。
host 混用 `maven.minecraftforge.net` 与 `libraries.minecraft.net`。

含：`installertools:1.4.1`、`jarsplitter:1.1.4`、`binarypatcher:1.1.1`、`ForgeAutoRenamingTool:0.1.22:all`、`forge:1.20.1-47.4.0:universal`、`fmlcore/fmlloader/fmlearlydisplay/javafmllanguage/lowcodelanguage/mclanguage:1.20.1-47.4.0`、`de.oceanlabs.mcp:mcp_config:1.20.1-20230612.114412@zip`、`srgutils`、`asm` 家族、`jopt-simple`、`guava:25.1-jre`、`lzma-java:1.3`、`javaxdelta:2.0.1`、`trove:1.0.2`、`fastcsv:2.2.2`、`commons-io:2.4`。

> **注意**：`install_profile.libraries` 里有 **installertools / jarsplitter / binarypatcher / FART 这四个 processor 本体**。也就是说：**processor 的 jar 本身就是普通 Maven 构件**，直接下载即可，不需要从 installer jar 里提取。

### 1.4.2 `data` 的实际形态（题目里假设的 client/server/common 三分法是**旧规范**）

题目里问的是 `data` 下 `client` / `server` / `common` 三个 map。**1.20.1 不是这个形状。**
实际是 **单层 map：KEY → { client, server }**：

```json
"data": {
  "MAPPINGS":      { "client": "[de.oceanlabs.mcp:mcp_config:1.20.1-20230612.114412:mappings@txt]",
                     "server": "[de.oceanlabs.mcp:mcp_config:1.20.1-20230612.114412:mappings@txt]" },
  "BINPATCH":      { "client": "/data/client.lzma", "server": "/data/server.lzma" },
  "MC_UNPACKED":   { "client": "[net.minecraft:client:1.20.1-20230612.114412:unpacked]", "...": "..." },
  "MC_SLIM":       { "client": "[net.minecraft:client:1.20.1-20230612.114412:slim]", ... },
  "MC_SLIM_SHA":   { "client": "'de86b035d2da0f78940796bb95c39a932ed84834'", ... },
  "MC_EXTRA":      { "client": "[net.minecraft:client:1.20.1-20230612.114412:extra]", ... },
  "MC_EXTRA_SHA":  { "client": "'8c5a95cbce940cfdb304376ae9fea47968d02587'", ... },
  "MC_SRG":        { "client": "[net.minecraft:client:1.20.1-20230612.114412:srg]", ... },
  "PATCHED":       { "client": "[net.minecraftforge:forge:1.20.1-47.4.0:client]",
                     "server": "[net.minecraftforge:forge:1.20.1-47.4.0:server]" },
  "PATCHED_SHA":   { "client": "'b268fd6fb2c4829a72e8d0d6c75b7fefbec8479c'", ... },
  "MERGE_MAPPING": ...,
  "MOJMAPS":       { "client": "[net.minecraft:client:1.20.1-20230612.114412:mappings@txt]", ... },
  "MCP_VERSION":   { "client": "'20230612.114412'", "server": "'20230612.114412'" }
}
```

值的三种语法（由 installer 字节码确认）：

| 写法 | 含义 |
|---|---|
| `"[group:artifact:version:classifier@ext]"` | 一个 **Maven 坐标**，安装期解析为 `<libraries>/<path>` |
| `"'literal'"`（**单引号**） | **字面量**，原样使用 |
| `"/data/client.lzma"` | installer jar 内的**资源路径**，安装期从 jar 里解出来到临时目录 |

### 1.4.3 `processors` —— 逐条拆解（含 sides 统计）

元素形态：

```json
{ "sides": ["client"],          // 可选；缺省 = 两侧都跑
  "jar": "net.minecraftforge:jarsplitter:1.1.4",   // 主类所在 jar 的 Maven 坐标
  "classpath": ["...","..."],    // 坐标列表（含 jar 自身）
  "args": ["--input","{MINECRAFT_JAR}", ...],
  "outputs": { "MC_SLIM": "{MC_SLIM_SHA}", "MC_EXTRA": "{MC_EXTRA_SHA}" } }  // 可选
```

**sides 统计（1.20.1-47.4.0，10 条 processor）**：

| sides | 条数 | 编号 |
|---|---|---|
| `["client"]` | **1** | P7 |
| `["client","server"]` | **0** | — |
| `["server"]` | 4 | P1, P2, P3, P8 |
| （无 `sides` 键） | 5 | P4, P5, P6, P9, P10 |

因此 **客户端安装实际执行 6 条 processor**（1 条 client 专属 + 5 条全侧）。
文件里 `"sides"` 字面出现次数 = 5 —— 与上表一致。

| # | sides | jar | args（原文） |
|---|---|---|---|
| P1 | server | `net.minecraftforge:installertools:1.4.1` | `--task EXTRACT_FILES --archive {INSTALLER} --from data/run.sh --to {ROOT}/run.sh --exec {ROOT}/run.sh --from data/run.bat --to {ROOT}/run.bat --from data/user_jvm_args.txt --to {ROOT}/user_jvm_args.txt --optional {ROOT}/user_jvm_args.txt --from data/win_args.txt --to {ROOT}/libraries/net/minecraftforge/forge/1.20.1-47.4.0/win_args.txt --from data/unix_args.txt --to {ROOT}/libraries/net/minecraftforge/forge/1.20.1-47.4.0/unix_args.txt` |
| P2 | server | installertools | `--task BUNDLER_EXTRACT --input {MINECRAFT_JAR} --output {ROOT}/libraries/ --libraries` |
| P3 | server | installertools | `--task BUNDLER_EXTRACT --input {MINECRAFT_JAR} --output {MC_UNPACKED} --jar-only` |
| **P4** | — | installertools | `--task MCP_DATA --input [de.oceanlabs.mcp:mcp_config:1.20.1-20230612.114412@zip] --output {MAPPINGS} --key mappings` |
| **P5** | — | installertools | `--task DOWNLOAD_MOJMAPS --version 1.20.1 --side {SIDE} --output {MOJMAPS}` ← **联网** |
| **P6** | — | installertools | `--task MERGE_MAPPING --left {MAPPINGS} --right {MOJMAPS} --output {MERGED_MAPPINGS} --classes --reverse-right` |
| **P7** | **client** | `net.minecraftforge:jarsplitter:1.1.4` | `--input {MINECRAFT_JAR} --slim {MC_SLIM} --extra {MC_EXTRA} --srg {MERGED_MAPPINGS}`<br>outputs: `@{{MC_SLIM}={MC_SLIM_SHA}; {MC_EXTRA}={MC_EXTRA_SHA}}` |
| P8 | server | jarsplitter | 同 P7 但 `--input {MC_UNPACKED}` |
| **P9** | — | `net.minecraftforge:ForgeAutoRenamingTool:0.1.22:all` | `--input {MC_SLIM} --output {MC_SRG} --names {MERGED_MAPPINGS} --ann-fix --ids-fix --src-fix --record-fix` |
| **P10** | — | `net.minecraftforge:binarypatcher:1.1.1` | `--clean {MC_SRG} --output {PATCHED} --apply {BINPATCH}` |

### 1.4.4 六个占位符到底指向什么（字节码 + 实测双重确认）

来自 `net.minecraftforge.installer.actions.PostProcessors.process` 的字节码（`javap -p -c`）与实际 processor 日志：

| 占位符 | 实际值 | 实测证据 |
|---|---|---|
| `{MINECRAFT_JAR}` | `<gameDir>/versions/<minecraft>/<minecraft>.jar`，即**原版 jar** | 日志 `--input, D:\...\f14test3\gamedir\versions\1.14.4\1.14.4.jar` |
| `{ROOT}` | **游戏目录**（gameDir 根） | `--to {ROOT}/run.sh` → `D:\...\gamedir\run.sh` |
| `{INSTALLER}` | 正在运行的 **installer jar 文件路径** | `--archive {INSTALLER}` 用于 EXTRACT_FILES |
| `{LIBRARY_DIR}` | `<gameDir>/libraries` | `serverJarPath` 展开为 `<libraries>/net/minecraft/server/<ver>/...` |
| `{SIDE}` | 字符串 `client` 或 `server` | `--side client` |
| `{BINPATCH}` | `install_profile.data.BINPATCH.<side>` → 从 installer jar 解出的 `data/client.lzma` | 日志 `--apply, C:\Users\eric\AppData\Local\Temp\dsh-...\forge_installer...\data\client.lzma` |

另外 3 个不在题目里但同样要用到的：`{MINECRAFT_VERSION}`（=1.20.1）、`{MCP_VERSION}`、以及 `data` 里的全部 KEY 名（`{MC_SLIM}`、`{MC_SRG}`、`{MAPPINGS}`、`{MERGED_MAPPINGS}`、`{MOJMAPS}`、`{PATCHED}`、`{MC_UNPACKED}`…），它们的值由 `data` 表解析得到。

---

# 2. Q2：客户端安装到底需不需要跑 processors —— **需要，且不可省**

## 2.1 结论

**必须跑。** 不跑 processors 只有两种下场：装不出 `versions/<id>/<id>.json` 之外的任何东西，**游戏启动立即崩溃**。

## 2.2 证据 A：版本元数据里根本没有那三个产物，但启动时必须有

`version.json` 的 29 个 library 里没有 `client-*-srg.jar` / `*-extra.jar` / `forge-*-client.jar`（§1.3 已列）。
但这三者**不在 `version.json` 里也没关系**——它们由 FML 在**运行时**按 Maven 坐标硬算路径去找：

```
net.minecraftforge.fml.loading.LibraryFinder.getMCPaths(group, mcVer, mcpVer, forgeVer)
  → net.minecraft:<name>:<mcAndMCPVersion>:srg     (SRG MC)
  → net.minecraft:<name>:<mcAndMCPVersion>:extra   (MC Extras)
  → <forgeGroup>:forge:<mcAndForgeVersion>:<classifier>  (Forge patches)
  "SRG MC at {} is {}", "MC Extras at {} is {}", "Forge patches at {} is {}"
```

`MavenCoordinateResolver.get(...)` 拼出的路径是 `net/minecraft/client/1.20.1-20230612.114412/client-1.20.1-20230612.114412-srg.jar`——**恰好就是 jarsplitter/FART 的输出位置**。

## 2.3 证据 B：抽掉产物 → 启动崩溃（1.20.1 实测）

构造 `D:\mcxz\.bootstrap\research\fintest\gamedir`，**只**按 `version.json` + 原版 1.20.1 的 libraries 铺好 118 个 classpath 条目（0 缺失），**不跑任何 processor**，用 `version.json` 的完整启动参数启动 → **EXITCODE=1**：

```
java.io.UncheckedIOException: java.io.IOException: Invalid paths argument, contained no existing paths:
[ D:\...\gamedir\libraries\net\minecraft\client\1.20.1-20230612.114412\client-1.20.1-20230612.114412-srg.jar,
  D:\...\gamedir\libraries\net\minecraft\client\1.20.1-20230612.114412\client-1.20.1-20230612.114412-extra.jar,
  D:\...\gamedir\libraries\net\minecraftforge\forge\1.20.1-47.4.0\forge-1.20.1-47.4.0-client.jar ]
    at cpw.mods.securejarhandler/cpw.mods.jarhandling.impl.Jar.<init>(Jar.java:82)
    at cpw.mods.securejarhandler/cpw.mods.jarhandling.SecureJar.from(SecureJar.java:70)
    at net.minecraftforge.fml.loading.moddiscovery.ModJarMetadata.buildFile(ModJarMetadata.java:41)
    at net.minecraftforge.fml.loading.moddiscovery.MinecraftLocator.scanMods(MinecraftLocator.java:37)
    at net.minecraftforge.fml.loading.moddiscovery.ModDiscoverer.discoverMods(ModDiscoverer.java:78)
    at net.minecraftforge.fml.loading.FMLLoader.beginModScan(FMLLoader.java:173)
    at net.minecraftforge.fml.loading.FMLServiceProvider.beginScanning(FMLServiceProvider.java:86)
```

**三个 jar 全部缺失，一个不少**——注意 `forge-1.20.1-47.4.0-client.jar` 也在里面：它是 binarypatcher 打的补丁包，不是 `universal`。

## 2.4 证据 C：补上三个产物后 → 真的能进主菜单（1.20.1 实测）

在同一个目录上跑官方 installer `--installClient --offline`（产物见 §3.4），再用同样的启动命令行启动 → 进程**持续运行 45s 未退出后人工 kill**，日志 2089 行已进入渲染循环：

```
net.minecraftforge.client.loading.ForgeLoadingOverlay.m_88315_(ForgeLoadingOverlay.java:78) ~[forge-1.20.1-47.4.0-universal.jar%23188!/]
net.minecraft.client.renderer.GameRenderer
net.minecraft.client.Minecraft.m_91383_
net.minecraft.client.main.Main.main(Main.java:218) ~[1.20.1.jar:?]
（类从 client-1.20.1-20230612.114412-srg.jar%23183!/ 加载）
```

唯一的报错是资产缺失（不是 Forge 的问题）：

```
java.nio.file.NoSuchFileException: D:\...\gamedir\assets\objects\5f\5ff04807c356f1beed0b86cccf659b44b9983e3fa
（"Couldn't set icon"）
```

stderr 只有一条无害警告：`[LWJGL] [ThreadLocalUtil] Unsupported JNI version detected, this may result in a crash.`

## 2.5 证据 D：NeoForge 21.1.264 同样必须（A/B 对照实验）

| 实验 | 条件 | 结果 |
|---|---|---|
| A | processor 产物齐全 | 进程跑到 50s 仍在运行（人工 kill）。日志：`Found mod file "client-1.21.1-20240808.144430-srg.jar"`、`Found mod file "neoforge-21.1.264-universal.jar"`、`Launching target 'forgeclient'`、`Backend library: LWJGL version 3.3.3+5`、`NeoForge mod loading, version 21.1.264, for MC 1.21.1`、`Sound engine started`、`Created: 1024x512x4 minecraft:textures/atlas/blocks.png-atlas` → **成功** |
| B | 把 `client-...-srg.jar` / `-extra.jar` / `neoforge-21.1.264-client.jar` 移走 | 立刻崩：`java.lang.RuntimeException: java.lang.NoClassDefFoundError: net/minecraft/client/gui/screens/LoadingOverlay` at `cpw.mods.modlauncher.LaunchServiceHandlerDecorator.launch(LaunchServiceHandlerDecorator.java:32)` → **失败** |

## 2.6 对题目里"运行时打补丁所以不用 processor"假设的证伪

题目假设：*Forge 后来把客户端 patch 改成运行时处理（bootstraplauncher + bootstrap），所以 client 侧 processor 可能只产出非必需物*。

**部分正确、结论相反**：

- 对 **1.20.1**：`mainClass` 确实已经是 `cpw.mods.bootstraplauncher.BootstrapLauncher`，`-DignoreList` 里也确有 `client-extra`——说明**模块合并/类加载**是运行时做的。**但** patch（把 Mojang 混淆名转 SRG 名并打二进制补丁）**仍在安装期完成**，产出三个 jar。缺一个都起不来（§2.3）。
- 对 **26.3**：才真正接近"运行时化"——`mainClass` 变成 `net.minecraftforge.bootstrap.ForgeBootstrap`，`arguments.jvm` 只剩 3 项（无 `-p`、无 `-DignoreList`、无 `--add-opens`）。**但即便如此**，client 侧仍保留 1 条 processor（binarypatcher，带 `--marker .forge_patched_minecraft`），产物 `forge-26.3-66.0.13-client.jar` **被写进 `version.json` 的 libraries**（`url` 为空串，只能由 processor 生成）。所以**26.3 也仍需跑 processor，只是从 6 条降到 1 条**。

**为什么不可能靠"多下几个库"绕过**：三个产物在 Maven 上都不存在（实测）：

```
https://maven.creeperhost.net/net/minecraftforge/forge/1.20.1-47.4.0/forge-1.20.1-47.4.0-client.jar        → HTTP 404
https://maven.creeperhost.net/net/minecraft/client/1.20.1-20230612.114412/client-...-srg.jar               → HTTP 404
https://maven.creeperhost.net/net/minecraftforge/forge/1.14.4-28.2.30/forge-1.14.4-28.2.30.jar             → HTTP 404
https://maven.creeperhost.net/net/minecraftforge/forge/26.3-66.0.13/forge-26.3-66.0.13-client.jar          → HTTP 404
https://maven.creeperhost.net/net/neoforged/neoforge/21.1.264/neoforge-21.1.264-client.jar                 → HTTP 404
https://maven.creeperhost.net/net/neoforged/minecraft-client-patched/26.3.0.95/...jar                      → HTTP 404
```

---

# 3. Q3：官方安装器能否离线跑通

## 3.1 命令行开关（四个 installer 全部实测 `--help`）

Forge 1.14.4 / 1.20.1 / 26.3 三者一致：

```
--debug
--extract [File]
-h, --help
--installClient [File]
--installServer [File]
--makeOffline [File]
--mirror <URL>
--offline           Don't attempt any network calls
```

NeoForge 21.1.264 的开关集**不同**（多出 fat/离线生成与跳 hash）：

```
--debug
--fat, --fat-installer, --generate-fat [File]     (默认 <installer>-fat.jar)
--fat-include-installer-libs
--fat-include-minecraft
--fat-include-minecraft-libs
--fat-offline, --gen-offline, --generate-offline, --gf
-h, --help
--install-client, --installClient [File]          (默认 %APPDATA%\.minecraft)
--install-server, --installServer
--mirror <URL>
--offline
--server-jar, --server-starter, --server.jar
--skip-hash-check
```

## 3.2 **没有 `-Dforge.installer.skipDownload` 这类开关**

对 1.20.1 installer 的 **44 个 class** 做全量系统属性搜索，只用到：
`java.net.preferIPv4Stack`（被 installer 主动设为 `"true"`）、`java.vendor`、`java.version`、`java.vm.version`、`installer.log`。
`getenv` 只在 `SimpleInstaller` 里出现（无安装语义）。

**离线机制只有三条**：
1. CLI `--offline`
2. 静态字段 `DownloadUtils.OFFLINE_MODE`
3. **文件名魔法**：jar 内资源 `/` 名前缀探测 `_FORCE_OFFLINE_INSTALLER_`，命中则打印 `ENABLING OFFLINE MODE`

`--offline` 生效点在 `DownloadUtils.getConnection(String)` 的最开头：

```java
if (OFFLINE_MODE) { System.out.println("Offline Mode: Not downloading:" + url); return null; }
```

## 3.3 预置库会不会被跳过 —— **会，且不校验不改写**

`DownloadUtils.downloadLibrary` 的顺序（字节码确认）：

1. 目标文件已存在 → `File exists: Checksum validated.` / `File exists: No checksum, Assuming valid.` → **返回 true，不下载、不算 hash**
2. 若声明了 sha1，则在 `extraDirs` 里找同相对路径的副本，命中则 `Found artifact in local folder %s` + `Checksum validated` 并拷贝过来；不匹配则 `Invalid checksum. Not using.`
3. 尝试 `getResourceAsStream("/maven/" + path)`（**1.20.1/26.3 的 installer 无此目录，永远失败；1.14.4 有**）
4. 真实 HTTP 下载

**实测（1.20.1，`--installClient --offline`，预置 151 个 jar）**：`EXITCODE=0`，日志 13033 行，每一个库都是

```
Considering library com.google.guava:guava:25.1-jre
  File exists: Checksum validated.
```

没有任何一个库触发下载。**结论：预置即跳过。**

## 3.4 三次离线安装实测结果

| 目标 | 命令 | 退出码 | 结论 |
|---|---|---|---|
| Forge 1.20.1-47.4.0 | `java -jar forge-1.20.1-47.4.0-installer.jar --installClient <gd> --offline` | **0** | `Successfully installed client into launcher.` |
| Forge 1.14.4-28.2.30 | 同上（换 jar/目录） | **0** | 同上，**网络请求 0 次** |
| NeoForge 21.1.264 | `java -jar neoforge-21.1.264-installer.jar --installClient <gd> --offline` | **0** | 同上 |

⚠️ **前置条件（很容易踩）**：`ClientInstall.run` 要求 `<gameDir>/launcher_profiles.json` **或** `<gameDir>/launcher_profiles_microsoft_store.json` 存在，否则直接失败：

```
There is no minecraft launcher profile in "<dir>", you need to run the launcher first!
```

本报告所有离线实验都是先写了 `{"profiles":{},"settings":{},"version":3}` 才跑通的。

⚠️ **`--offline` 的漏洞（重要）**：`DOWNLOAD_MOJMAPS` processor 是**独立子进程**，不受 `DownloadUtils.OFFLINE_MODE` 管辖。1.20.1 的离线运行日志里照样出现：

```
Args: --task, DOWNLOAD_MOJMAPS, --version, 1.20.1, --side, client, --output, ...\client-1.20.1-20230612.114412-mappings.txt
Task: DOWNLOAD_MOJMAPS
Downloaded Mojang mappings for 1.20.1
```

且产出的文件 sha1 = `6c48521eed01fe2e8ecdadbd5ae348415f3c47da`，**与该 MC 版本 `version.json` 的 `downloads.client_mappings.sha1` 完全一致** → 证明它是真去 `piston-data.mojang.com` 拉了一遍（该文件此前不在目录里）。
21.1.1 样本同样：本地 `client-1.21.1-20240808.144430-mappings.txt` sha1 = `2244b6f072256667bcd9a73df124d6c58de77992` = 官方 `client_mappings.sha1`。

> **这就是方案 B 必须自己预置 mappings 的原因**：`{MOJMAPS}` 的落点路径可以从 `data.MOJMAPS.<side>` 坐标算出，内容可以从原版 `version.json` 的 `downloads.client_mappings` 拿到（**已实测两者 sha1 相同**）。把文件预置好，processor 就会走"已存在"分支，不再联网（此推断基于工具的 `--output` 语义，**该分支未单独实测**）。

### 3.4.1 （补测）预置 mappings 之后 processor 会不会跳过 —— **Forge 会，NeoForge 不会**

上一段的推断已补测。方法：用 `install_profile.processors[]` 里**逐字照抄的 classpath** 直接跑 `ConsoleTool`，
先把 `--output` 指向的文件写成一个 16 字节哨兵（`SENTINEL-CONTENT`），跑完看文件有没有被改写。

**Forge 1.20.1（installertools 1.4.1）—— 有 `--skipIfExists` 开关，且装机器默认不传它：**

```
=== 不带 --skipIfExists，output 已存在（哨兵）
  Skip:       false
  Downloaded Mojang mappings for 1.20.1
EXITCODE=0  size=8001795 sentinel=False        ← 哨兵被覆盖，真的重新下了

=== 带 --skipIfExists，output 已存在（哨兵）
  Skip:       true
  Skipping as output file exists
EXITCODE=0  size=16 sentinel=True              ← 完全没读没写，零网络
```

`DownloadMojmaps` 字节码对应分支（`File.exists()` && `skipIfExists`）：

```
331: aload         12
333: invokevirtual File.exists:()Z
336: ifeq          351
339: iload         15
341: ifeq          351
345: ldc           "Skipping as output file exists"
347: invokevirtual log:(Ljava/lang/String;)V
350: return                                    ← 直接返回，不联网
```

**关键陷阱**：`install_profile.processors[4].args` 里**没有 `--skipIfExists`**（逐字如下），
所以走官方 install_profile 时即使文件已存在也**会重新下载**——这正是实测日志里 `--offline` 仍联网的原因。

```
jar=net.minecraftforge:installertools:1.4.1
args= --task DOWNLOAD_MOJMAPS --version 1.20.1 --side {SIDE} --output {MOJMAPS}
```

→ **方案 B 的正确做法**：自己按 `downloads.client_mappings` 预置 `{MOJMAPS}`，
然后**对这条 processor 追加 `--skipIfExists`**（或直接跳过它），而不是原样照抄 args。

**NeoForge 21.1.264（net.neoforged.installertools 2.1.2）—— 根本没有这个开关，而且会主动删掉已有文件重下：**

```
=== 传 --skipIfExists
  joptsimple.UnrecognizedOptionException: skipIfExists is not a recognized option
  	at net.neoforged.installertools.DownloadMojmaps.process(DownloadMojmaps.java:50)

=== 不传，output 已存在（16 字节哨兵）
before: size=16      mtime=2026/10/21 23:21:29
  Task: DOWNLOAD_MOJMAPS
  Downloaded Mojang mappings for 1.21.1
after:  size=9598610 mtime=2026/10/21 23:21:32
sentinel still present=False
```

字节码里那条分支是**删除 + 重建**，不是"跳过"：

```
178: aload         9
180: invokevirtual File.exists:()Z
183: ifeq          218
186: invokevirtual File.delete:()Z
191: ifne          218
202: ldc           "Could not delete output file:"
...
218: File.getParentFile().exists() / mkdirs()
```

NeoForge 版可用的选项只有三个（`joptsimple` 帮助原文）：

```
Option (* = required)  Description
---------------------  -----------
* --output <File>
* --side <String>
* --version <String>
```

→ **NeoForge 上"预置后靠 processor 自己跳过"是不可能的**。方案 B 必须**在编排层跳过这条 processor**
（我们既然已经按坐标把文件放到 `{MOJMAPS}`，就有能力判断它存在且 sha1 正确），或者接受每次安装都多一次网络请求。
**这一条是 NeoForge 与 Forge 在实现上的实质性差异，必须写进代码分支。**

### 3.4.2 （补测）processor 的退出码可信度：**Forge 会吞掉任务级异常，NeoForge 不会**

用错误的选项名（`--bogusOption`）触发任务级异常，观察进程退出码：

```
=== Forge installertools 1.4.1
  joptsimple.UnrecognizedOptionException: bogusOption is not a recognized option
  	at net.minecraftforge.installertools.DownloadMojmaps.process(DownloadMojmaps.java:41)
  	at net.minecraftforge.installertools.ConsoleTool.main(ConsoleTool.java:41)
EXITCODE=0                                    ← 抛了异常，进程仍然 0

=== NeoForge installertools 2.1.2
  joptsimple.UnrecognizedOptionException: bogusOption is not a recognized option
EXITCODE=-1 / 非 0                             ← 异常传播到 main，正常非 0
```

**根因（字节码）**：Forge `DownloadMojmaps.process` 的异常表里显式捕获 `joptsimple/OptionException` 并 `return`：

```
Exception table:
  from   to  target type
    96  350    957  Class joptsimple/OptionException
   351  954    957  Class joptsimple/OptionException

 957: astore        9
 959: aload_2
 960: getstatic     System.out
 963: invokevirtual OptionParser.printHelpOn:(Ljava/io/OutputStream;)V
 966: aload         9
 968: invokevirtual OptionException.printStackTrace:()V
 971: return                                    ← 吞掉，main 正常返回
```

> **对方案 B 的直接影响**：**不能只用退出码判断 processor 成功与否**（至少 Forge 侧的 installertools 不行）。
> 必须像官方 installer 那样**校验产物**：有 `outputs` 就比对 sha1（`@{MC_SLIM=sha; MC_EXTRA=sha}`），
> 没有 `outputs` 的（NeoForge 21.1.264 全部没有）就比对 `data` 里声明的 `*_SHA`，再没有就检查文件存在 + 非空 + 尺寸合理。
> 这条在 26.3 的 Forge 上还额外给了 `--marker .forge_patched_minecraft` 作为幂等标记，可以一并用作成功判据。

## 3.5 安装产物（1.20.1，真实尺寸）

```
versions/1.20.1-forge-47.4.0/1.20.1-forge-47.4.0.json                    16612   （= jar 内 version.json 原样拷贝）
libraries/net/minecraft/client/1.20.1-20230612.114412/client-...-slim.jar   12592249  + .cache 141
libraries/net/minecraft/client/1.20.1-20230612.114412/client-...-extra.jar  10436626  + .cache 141
libraries/net/minecraft/client/1.20.1-20230612.114412/client-...-srg.jar    18842082
libraries/net/minecraft/client/1.20.1-20230612.114412/client-...-mappings.txt 8001795
libraries/de/oceanlabs/mcp/mcp_config/1.20.1-20230612.114412/...-mappings.txt        5653149
libraries/de/oceanlabs/mcp/mcp_config/1.20.1-20230612.114412/...-mappings-merged.txt 4558114
libraries/net/minecraftforge/forge/1.20.1-47.4.0/forge-1.20.1-47.4.0-client.jar      4826828
```

`.cache` 文件（jarsplitter 的输出校验旁挂文件，3 行）：

```
Input: c3ec587af28e5a785c0b4a7b8a30f9a8f78f838     ← 原版 client jar 的 sha1
Srg: 67dc0f086ea40e91fd4ae15124fa888e6803844f
Output: de86b035d2da0f78940796bb95c39a932ed84834  ← 即 install_profile 的 MC_SLIM_SHA
```

**注意 `.cache` 是 jarsplitter 自己的旁挂文件，不是标准 Maven 产物**。方案 B 若要复用 `install_profile.processors[].outputs` 的缓存校验语义，需要照抄这个格式。

## 3.6 `mirrorList` / `--mirror` 的真实语义（字节码 + 实测）

`DownloadUtils.download(callback, mirror, download, file)` 的替换条件：

```java
if (url.startsWith("http")
      && !url.startsWith("https://libraries.minecraft.net/")
      && mirror != null
      && url.endsWith(download.getPath())) {
    // 先试 mirror.getUrl() + download.getPath()
}
```

即：`--mirror` 的值被当作 **Maven 根**，直接与 `download.getPath()` 拼接；**不查询 mirrorList**，`libraries.minecraft.net` 的地址不参与替换。

1.20.1 installer 内嵌的 mirrorList（`https://files.minecraftforge.net/mirrors-2.0.json`，HTTP 200 / 1347 bytes）内容：第一个是 `{"name":"Forge","url":"https://maven.minecraftforge.net/"}`，其后 **9 个完全相同的 CreeperHost 条目** `{"name":"CreeperHost","homepage":"https://www.creeperhost.net/","url":"https://maven.creeperhost.net/"}`。

**实测对照（都在本机，官方 maven.minecraftforge.net 不可达）**：

| 场景 | 命令行 | 结果 |
|---|---|---|
| 不给 `--mirror` | `--installClient <gd>`（联网） | **成功**。启动横幅 `Data kindly mirrored by CreeperHost at https://www.creeperhost.net/`；下载 host 统计 **maven.creeperhost.net × 58, libraries.minecraft.net × 5, piston-data.mojang.com × 1**；`maven.minecraftforge.net` 只出现在启动的 `Host:` 解析横幅里，**从未作为下载目标** |
| 给 `--mirror` | `--installClient <gd> --mirror https://maven.creeperhost.net/` | **成功**。`Data kindly mirrored by Mirror at `（名字为空 —— 因为 `--mirror` 构造的 Mirror 只有 url 没有 name，这就是空白的来源）；host 统计 **maven.creeperhost.net × 58, libraries.minecraft.net × 5**，`maven.minecraftforge.net` **0 次** |

**字节码级证据**（`net.minecraftforge.installer.json.Install.getMirror()`，`javap -p -c`）：

```
 0: aload_0
 1: getfield      mirror:Lnet/minecraftforge/installer/json/Mirror;
 4: ifnull        12
 7: ... areturn                                  ← 已缓存则直接返回
12: getstatic     net/minecraftforge/installer/SimpleInstaller.mirror:Ljava/net/URL;
15: ifnull        46                             ← 没有 --mirror 才走下面
18: new           net/minecraftforge/installer/json/Mirror
23: ldc           "Mirror"                       ← name 硬编码 = "Mirror"
25: ldc           ""                             ← homepage = 空
27: ldc           ""                             ← image = 空
29: getstatic     SimpleInstaller.mirror
32: invokevirtual java/net/URL.toString:()      ← url = --mirror 的值
35: invokespecial Mirror."<init>":(String,String,String,String)
41: ... areturn
46: invokevirtual getMirrorList:()               ← 只有这里才读 mirrorList
50: ifnonnull     55
53: aconst_null
55: getfield      triedMirrors:Z                 ← 只尝试一次
67: invokevirtual getMirrorList:()
71: invokestatic  DownloadUtils.downloadMirrors:(String;)[Mirror
```

**结论（闭环）**：
- `--mirror` 给的 URL 被包装成 `new Mirror("Mirror", "", "", <url>)` → 日志里 `Data kindly mirrored by Mirror at `（name=`Mirror`，homepage 为空所以 `at` 后空白）**完全对上**。
- `mirrorList`（`https://files.minecraftforge.net/mirrors-2.0.json`）**只在没有 `--mirror` 时才会被下载并解析**，且 `triedMirrors` 保证只试一次。
- 因此 **`--mirror` 是"Maven 根前缀"，不是"从 mirrorList 里挑一个"**。空白名字就是这条代码路径的自证。
（`name` 字段的实际值是字符串 `"Mirror"`，而 `Data kindly mirrored by %s at %s` 里 `at` 后面填的是 `getHomepage()`，`--mirror` 构造时 homepage 传空串 → 所以打印成 `Data kindly mirrored by Mirror at `；实测日志与字节码逐字对得上。）

## 3.7 `--mirror` 的失败边界（1.14.4，**重要**）

Forge 1.14.4 用同一个 `--mirror https://maven.creeperhost.net/` → **EXITCODE=1**：

```
Considering library net.minecraftforge:accesstransformers:1.0.5-shadowed
Downloading library from https://maven.minecraftforge.net/net/minecraftforge/accesstransformers/1.0.5/accesstransformers-1.0.5-shadowed.jar
Considering library net.minecraftforge:eventbus:1.0.0-service
Downloading library from https://maven.minecraftforge.net/net/minecraftforge/eventbus/1.0.0/eventbus-1.0.0-service.jar
Failed to establish connection to https://maven.minecraftforge.net/.../eventbus-1.0.0-service.jar
These libraries failed to download. Try again.
  net.minecraftforge:accesstransformers:1.0.5-shadowed
  net.minecraftforge:eventbus:1.0.0-service
There was an error during installation
```

**根因（已验证）**：这两个库的元数据自相矛盾——
`name = net.minecraftforge:accesstransformers:1.0.5-shadowed`，
但 `path = net/minecraftforge/accesstransformers/1.0.5-shadowed/accesstransformers-1.0.5-shadowed.jar`，
而 `url  = .../accesstransformers/1.0.5/accesstransformers-1.0.5-shadowed.jar`。
`url` **不以** `path` 结尾 → 上面那条 `url.endsWith(download.getPath())` 判假 → **mirror 替换被跳过** → 直连不可达域名 → 失败。

> 这是老版本 Forge 的**元数据缺陷**，不是 mirror 的问题。对我们意味着：**若走方案 A，必须能对"元数据自相矛盾"的库做人工兜底**（这两个 jar 在 creeperhost 上按 **declared path** 是 200 可下的：444910 / 39634 bytes）。这也正好说明"预置"比"镜像"更可靠。

## 3.8 NeoForge 的 `--mirror` 无效（**关键否定结论**）

`java -jar neoforge-21.1.264-installer.jar --installClient <gd> --mirror https://maven.creeperhost.net/` → **EXITCODE=1**。

下载 host 统计：

```
maven.neoforged.net        × 82      ← 完全无视 --mirror
libraries.minecraft.net    × 19
piston-data.mojang.com     ×  1
```

失败清单：

```
These libraries failed to download. Try again.
  net.neoforged.fancymodloader:earlydisplay:4.0.45
  net.neoforged.fancymodloader:loader:4.0.45
  net.neoforged.accesstransformers:at-modlauncher:10.0.1
  net.neoforged:accesstransformers:10.0.1
  net.neoforged:bus:8.0.5
  net.neoforged:coremods:7.0.3
  cpw.mods:modlauncher:11.0.5
  ...
  net.neoforged.installertools:jarsplitter:2.1.2
  net.neoforged:neoforge:21.1.264:universal
There was an error during installation
```

异常全靠超时：`java.net.SocketTimeoutException: Connect timed out`。

**为什么（字节码级，比"URL 前缀不匹配"更根本）**：NeoForge 的 installer **重构过下载层**，`DownloadUtils` 根本没有接受 `Mirror` 参数的下载方法。

```
=== Forge 1.20.1 (forge-1.20.1-47.4.0-installer.jar)
public static boolean downloadLibrary(ProgressCallback, Mirror, Version$Library, File, List<Artifact>, List<File>);
private static boolean download(ProgressCallback, Mirror, Version$LibraryDownload, File);
public  static boolean download(ProgressCallback, Mirror, Version$Download, File);

=== NeoForge 21.1.264 (neoforge-21.1.264-installer.jar)
public static boolean downloadLibrary(ProgressCallback, Version$Library, File, Predicate<String>, List<Artifact>, List<File>);
                                          ↑↑ 没有 Mirror 形参
public static Mirror[] downloadMirrors(String);
public static Manifest downloadManifest(ProgressCallback);
```

NeoForge 的 `downloadLibrary` 内部直接 `LibraryDownload.getUrl()` → `Downloader.additionalDirectory().sha().localPath().download()`，
**整条链路没有任何 mirror 插槽**：

```
124: invokevirtual  Version$LibraryDownload.getUrl:()Ljava/lang/String;
136: invokevirtual  java/lang/String.isEmpty:()Z
143: ldc            "  Invalid library, missing url"
174: invokevirtual  Downloader.additionalDirectory:([Ljava/io/File;)Lnet/minecraftforge/installer/Downloader;
179: invokevirtual  Version$LibraryDownload.getSha1:()Ljava/lang/String;
182: invokevirtual  Downloader.sha:(Ljava/lang/String;)Lnet/minecraftforge/installer/Downloader;
187: invokevirtual  Version$LibraryDownload.getPath:()Ljava/lang/String;
190: invokevirtual  Downloader.localPath:(Ljava/lang/String;)Lnet/minecraftforge/installer/Downloader;
195: invokevirtual  Downloader.download:(Ljava/io/File;)Z
```

`Install.getMirror()` 在 NeoForge 里仍然存在（字节码与 Forge 版**逐条相同**），但**它的唯一消费者是 `Action.getSponsorMessage()`**（用于打印赞助商横幅），
下载路径不再读它。谁引用 `SimpleInstaller.mirror` 字段的实测扫描（61 个类）：

```
classes=61
=== who references SimpleInstaller.mirror field:
  net.minecraftforge.installer.json.Install          ← 只有 getMirror()，且只喂给 sponsor 横幅
```

所以 `--mirror` 对 NeoForge **不是"镜像不匹配"，是"参数被无声忽略"**：既不报错也不生效。
`neoforged.net` 系列域名在本机与用户侧同属不可达，其 `mirrorList`（`https://mirrors.neoforged.net`）同样拿不到 → **NeoForge 只能走"预置 + `--offline`"或方案 B，没有第三条路。**

**但预置 + `--offline` 可以**（实测 EXITCODE=0，见 §3.4）。预置时需要注意 URL 重写规则：

```
https://maven.neoforged.net/releases/  →  https://maven.creeperhost.net/
```
（**只替换 host 会得到 `creeperhost.net/releases/...`，全 404。** 本报告实验中第一次 51 个库因此失败，改成剥掉 `releases/` 后 `SUMMARY ok=51 skipped=105 failed=0`。）

## 3.9 Java 21 兼容性 —— 安装没问题，启动有问题

四个 installer 在 `C:\Program Files\Zulu\zulu-21`(21.0.11) 下 `--help` 全部 **EXITCODE=0**，没有任何 `--add-opens` 相关失败。
（1.20.1 installer 启动横幅自报：`JVM info: Azul Systems, Inc. - 21.0.11 - 21.0.11+10-LTS`。）

**但"装得上"和"跑得起来"是两件事**。Forge 1.14.4 安装成功（EXITCODE=0），启动失败：

```
java.lang.NoSuchFieldException: ucp
  at cpw.mods.gross.Java9ClassLoaderUtil.getSystemClassPathURLs(...)
  at cpw.mods.modlauncher.TransformationServicesHandler$TransformerClassLoader.<init>(TransformationServicesHandler.java:159)
Exception in thread "main" java.lang.NullPointerException: Cannot read the array length because "urls" is null
```

ModLauncher 4.1.0 用反射拿 `URLClassLoader.ucp`，JDK 21 已移除/改名该字段 → **1.14.4 时代的 Forge 需要 Java 8**。
（对照：Forge 1.20.1 / NeoForge 21.1.264 在 Java 21 上都实测进到主菜单。）

原版 `javaVersion`（实测自 piston-meta）：

| MC | javaVersion | runtime |
|---|---|---|
| 1.14.4 | 8 | — |
| 1.20.1 | 17 | `java-runtime-gamma` |
| 1.21.1 | 21 | `java-runtime-delta` |
| 26.3 | **25** | `java-runtime-epsilon` |

> 直接推论：**Java 21 跑不了 26.3 的 vanilla / Forge / NeoForge**（原版 26.3 要求 Java 25）。这不是加载器问题，是原版问题，但会同样体现为用户感知到的"装了跑不起来"。本机无 JRE 25，**未实测** 26.3 的实际启动。

---

# 4. Q4：NeoForge 同样的问题

## 4.1 版本 → MC 版本的映射规则（**用真实 jar 证实，不靠元数据猜**）

`https://maven.creeperhost.net/net/neoforged/neoforge/maven-metadata.xml` → HTTP 200, 68502 bytes，`latest` = `release` = **26.3.0.95**，共 1846 个版本。

| 家族 | 数量 | 最新 | 对应 MC（由 jar 内字段证实） |
|---|---|---|---|
| 20.2.x | 79 | 20.2.93 | 1.20.2 |
| 20.4.x | 245 | 20.4.253 | 1.20.4 |
| 20.6.x | 128 | 20.6.144 | 1.20.6 |
| 21.0.x | 165 | 21.0.167 | 1.21 |
| **21.1.x** | 259 | **21.1.264** | **1.21.1** |
| 21.3.x | 99 | 21.3.100 | 1.21.3 |
| 21.4.x | 158 | 21.4.161 | 1.21.4 |
| 21.5.x | 99 | 21.5.101 | 1.21.5 |
| 21.8.x | 56 | 21.8.57 | 1.21.8 |
| 21.10.x | 63 | 21.10.64 | 1.21.10 |
| 21.11.x | 46 | 21.11.48 | 1.21.11 |
| 26.1.x | 167 | 26.1.2.122 | 26.1 |
| 26.2.x | 92 | 26.2.0.93 | 26.2 |
| **26.3.x** | 92 | **26.3.0.95** | **26.3** |

**规则**：NeoForge 版本 = `<MC major>.<MC minor>.<build>`（1.21.1 → `21.1.264`，即补丁位由 build 占用）；
新编号制下变成 4 段 `<MC major>.<MC minor>.<0>.<build>`（26.3 → `26.3.0.95`）。

**用 jar 内字段证实**：

| | 21.1.264 | 26.3.0.95 |
|---|---|---|
| `install_profile.minecraft` | `1.21.1` | `26.3` |
| `version.json.inheritsFrom` | `1.21.1` | `26.3` |
| `install_profile.version` | `neoforge-21.1.264` | `neoforge-26.3.0.95` |

⚠️ **`20.1.x` 家族根本不存在** → **NeoForge 从来不支持 MC 1.20.1**（它是从 1.20.2 起的 fork）。做版本矩阵时不要假设"NeoForge 覆盖 Forge 覆盖的所有版本"。

## 4.2 NeoForge 21.1.264 installer 内部结构

```
https://maven.creeperhost.net/net/neoforged/neoforge/21.1.264/neoforge-21.1.264-installer.jar
HTTP 200  26559ms  6992411 bytes    411 个条目
```

非 class 条目：

```
META-INF/MANIFEST.MF (318)
version.json            21253
install_profile.json   130597
data/client.lzma      3250601
data/server.lzma      3226506
data/run.sh / run.bat / user_jvm_args.txt / win_args.txt / unix_args.txt
big_logo.png / url.png / lekeystore.jks
icons/neoforged_*.png
neoforged/installer.xml + 28 个本地化变体
```
**无 `/maven/`、无 `/cache/`。**

`version.json` 顶层：`id, time, releaseTime, type, mainClass, inheritsFrom, arguments, libraries`（**无 `_comment_`、无 `logging`**）
`id=neoforge-21.1.264`，`inheritsFrom=1.21.1`，`mainClass=cpw.mods.bootstraplauncher.BootstrapLauncher`，**libraries=47**

`arguments.game`：`--fml.neoForgeVersion 21.1.264 --fml.fmlVersion 4.0.45 --fml.mcVersion 1.21.1 --fml.neoFormVersion 20240808.144430 --launchTarget forgeclient`

`arguments.jvm`（15 项）关键差异：

```
-DignoreList=client-extra,${version_name}.jar        ← 比 Forge 1.20.1 短很多
-DlibraryDirectory=${library_directory}
-p  <bootstraplauncher/2.0.2 + securejarhandler/3.0.8 + asm 9.10.1 ×5 + net/neoforged/JarJarFileSystems/0.4.1>
--add-modules ALL-MODULE-PATH
--add-opens / --add-exports ×4
```

`install_profile.json`：`spec=1`，`minecraft=1.21.1`，`version=neoforge-21.1.264`，`profile=NeoForge`，`json=/version.json`，**libraries=70，processors=10**。

**与 Forge 的三个实质差异**：
1. **10 条 processor 全都没有 `outputs` 键** → 没有输出 hash 可校验（Forge 的 client jarsplitter 有 `@{{MC_SLIM}={MC_SLIM_SHA}; {MC_EXTRA}={MC_EXTRA_SHA}}`）
2. `data` 只有 10 个 key，**没有 `MC_SLIM_SHA` / `MC_EXTRA_SHA` / `PATCHED_SHA`**
3. 工具全部换成 `net.neoforged.*`：`net.neoforged.installertools:installertools:2.1.2`、`jarsplitter:2.1.2`、`net.neoforged:AutoRenamingTool:2.0.3:all`、`binarypatcher:2.1.2:fatjar`、`net.neoforged:srgutils:1.0.0`、`cli-utils:2.1.2`

**sides 统计（10 条）**：`["client"]` **1 条**（P6 jarsplitter）、`["client","server"]` **0**、`["server"]` 4 条、无 sides 5 条 → **客户端同样执行 6 条**。

| # | sides | jar | args |
|---|---|---|---|
| P0 | server | installertools:2.1.2 | `--task EXTRACT_FILES ...` |
| P1 | server | installertools | `--task BUNDLER_EXTRACT --input {MINECRAFT_JAR} --output {ROOT}/libraries/ --libraries` |
| P2 | server | installertools | `--task BUNDLER_EXTRACT --input {MINECRAFT_JAR} --output {MC_UNPACKED} --jar-only` |
| P3 | — | installertools | `--task MCP_DATA --input [net.neoforged:neoform:1.21.1-20240808.144430@zip] --output {MAPPINGS} --key mappings` |
| P4 | — | installertools | `--task DOWNLOAD_MOJMAPS --version 1.21.1 --side {SIDE} --output {MOJMAPS}` ← 联网 |
| P5 | — | installertools | `--task MERGE_MAPPING --left {MAPPINGS} --right {MOJMAPS} --output {MERGED_MAPPINGS} --classes --fields --methods --reverse-right` |
| **P6** | **client** | `jarsplitter:2.1.2` | `--input {MINECRAFT_JAR} --slim {MC_SLIM} --extra {MC_EXTRA} --srg {MERGED_MAPPINGS}` |
| P7 | server | jarsplitter | 同 P6，`--input {MC_UNPACKED}` |
| P8 | — | `AutoRenamingTool:2.0.3:all` | `--input {MC_SLIM} --output {MC_SRG} --names {MERGED_MAPPINGS} --ann-fix --ids-fix --src-fix --record-fix` |
| P9 | — | `binarypatcher:2.1.2:fatjar` | `--clean {MC_SRG} --output {PATCHED} --apply {BINPATCH}` |

## 4.3 NeoForge 26.3.0.95 —— pipeline 已经坍缩

```
https://maven.creeperhost.net/net/neoforged/neoforge/26.3.0.95/neoforge-26.3.0.95-installer.jar
HTTP 200  2786ms  3691937 bytes    410 个条目     ← 只有 21.1.264 的一半多
无 data/server.lzma
```

`version.json`：`id=neoforge-26.3.0.95`，`inheritsFrom=26.3`，**`mainClass=net.neoforged.fml.startup.Client`**（不再是 BootstrapLauncher），**libraries=27**，
`arguments.jvm` 只剩 6 项：`-Djava.net.preferIPv6Addresses=system`、`-DlibraryDirectory=${library_directory}`、2 组 `--add-opens/--add-exports`、……
**没有 `-p`、没有 `-DignoreList`、没有 bootstraplauncher / securejarhandler**。

`install_profile.json`：`minecraft=26.3`，**libraries=30，processors=2**：

| # | sides | jar | args |
|---|---|---|---|
| P0 | server | `net.neoforged.installertools:installertools:4.0.17:fatjar` | `--task EXTRACT_FILES ...` |
| **P1** | **（无）** | 同上 | `--task PROCESS_MINECRAFT_JAR --no-mod-manifest --input {MINECRAFT_JAR} --output {PATCHED} --extract-libraries-to {ROOT}/libraries/ --apply-patches {BINPATCH}` |

`data` 只有 3 个 key：`BINPATCH`（`/data/client.lzma`）、`PATCHED`（client `[net.neoforged:minecraft-client-patched:26.3.0.95]`）、`MCP_VERSION`（`'26.3-1'`）。
**没有 `sides=["client"]` 的 processor，也没有任何 mappings/srg/slim/extra 步骤。**
→ 26.3 的 NeoForge 客户端安装 = **跑一条 side-agnostic 的 processor**。

## 4.4 NeoForge 离线安装实测（21.1.264）

预置 156 个 jar（neo `version.json` 47 + `install_profile` 70 + 原版 1.21.1 97 + 原版 client jar），写 `launcher_profiles.json`，然后：

```
java -jar neoforge-21.1.264-installer.jar --installClient <gd> --offline
→ EXITCODE=0
  ... Processor: net.neoforged.installertools:binarypatcher: Loading patch files
      Patching input
      Adding new files
  Injecting profile
  Successfully installed client into launcher.
  You can delete this installer file now if you wish
```

产物：

```
versions/neoforge-21.1.264/neoforge-21.1.264.json                                21253
libraries/net/minecraft/client/1.21.1-20240808.144430/client-...-slim.jar          14464635 + .cache 142
libraries/net/minecraft/client/1.21.1-20240808.144430/client-...-extra.jar         12372293 + .cache 142
libraries/net/minecraft/client/1.21.1-20240808.144430/client-...-srg.jar           18725656
libraries/net/minecraft/client/1.21.1-20240808.144430/client-...-mappings.txt       9598610
libraries/net/neoforged/neoform/1.21.1-20240808.144430/neoform-...-mappings.txt     5601343
libraries/net/neoforged/neoform/1.21.1-20240808.144430/neoform-...-mappings-merged.txt 5636727
libraries/net/neoforged/neoforge/21.1.264/neoforge-21.1.264-client.jar             5698524
libraries/net/neoforged/neoforge/21.1.264/neoforge-21.1.264-universal.jar          3558897
```

## 4.5 安装产物对 HMCL/PCL 的可识别性（实测检查）

`D:\mcxz\.bootstrap\research\f26mirror\gamedir\versions\26.3-forge-66.0.13\26.3-forge-66.0.13.json`：

```
id           = 26.3-forge-66.0.13
inheritsFrom = 26.3
mainClass    = net.minecraftforge.bootstrap.ForgeBootstrap
type         = release
libraries    = 40
顶层 key     = _comment, id, time, releaseTime, inheritsFrom, type, logging, mainClass, libraries, arguments
```

- `id` / `inheritsFrom` / `mainClass` **全部正确**，是标准 `inheritsFrom` 风格 profile。
- **`_comment` 存在**（3 条 Forge 免责声明，见 §1.3）。它是**非标准字段**，但无副作用——HMCL/PCL 只读它们认识的字段。1.20.1 里该字段名带下划线尾巴：`_comment_`；26.3 里是 `_comment`（**拼写不一致，方案 B 拷贝时应原样搬运，不要归一化**）。
- `launcher_profiles.json` 新增：

```json
{ "profiles": { "forge": {
    "name": "forge", "type": "custom",
    "lastVersionId": "26.3-forge-66.0.13",
    "icon": "data:image/png;base64,iVBORw0KG..." } } }
```

> ⚠️ **这是方案 A 的一个具体风险**：installer 会**写用户目录里的 `launcher_profiles.json`**，profile 键名固定为 `forge`（NeoForge 为 `NeoForge`）。如果用户已经有同名的 profile，**会被覆盖**。方案 B 可以只用 `versions/` 目录（HMCL/PCL 支持扫描 `versions/` 直接列出，不依赖 `launcher_profiles.json`；**这一点未实测**）。

---

# 5. Q5：两个候选实现方案

## 5.1 方案 A：运行官方 installer

**做法**：预置所有 library（含 processor jar）→ 写 `launcher_profiles.json` → `java -jar <installer> --installClient <dir> --offline`（或 `--mirror https://maven.creeperhost.net/` 联网）。

**实测支持它可行的证据**：
- 1.14.4 / 1.20.1 / NeoForge 21.1.264 三次 `--offline` 全部 `EXITCODE=0`（§3.4）
- 1.20.1 / 26.3 两次 `--mirror` 联网全部成功且 0 次直连官方 maven（§3.6）

**优点**：
1. processor 的调用顺序、classpath 组装、占位符替换、输出校验**全部由官方维护**，我们不需要跟进 Forge/NeoForge 每一代的 pipeline 变化。
2. 已实测在 Java 21 上可用；离线模式下不联网。
3. 产物与官方启动器完全一致，HMCL/PCL 兼容性风险最低。

**缺点 / 风险（逐条对应约束）**：
1. **绕过我们的下载层**。installer 自己开 `HttpURLConnection`（字节码确认：`java.net.HttpURLConnection`），走它自己的 mirrorList，**不经过 `app.download.DownloadEngine`** → 镜像策略、重试、sha1 校验、进度显示**全部旁路**。这对"一套下载系统服务所有加载器"的架构约束是硬的违反。
2. **`--offline` 的漏洞**：`DOWNLOAD_MOJMAPS` 仍然联网（§3.4 实测）。真正的离线需要我们自己预置该文件——而"能预置"意味着我们**已经知道所有坐标**，方案 A 的"省事"打折。
3. **依赖 `launcher_profiles.json`**：`ClientInstall.run` 强制检查。任意目录（用户可能选了一个只有 `.minecraft` 内容的目录）必须先有它，否则直接失败。我们可以自己造一个，但那已经是在"帮安装器补它缺的东西"。
4. **会覆盖 `launcher_profiles.json` 里的 `forge` profile**（§4.5）。
5. **非空目录/已装另一版本**：installer 会直接覆盖 `versions/<id>`、`libraries/` 下的同名文件，**不备份**。`--debug` 能阻止它删临时文件，但不阻止覆盖。
6. **NeoForge 上 `--mirror` 无效**（§3.8 实测）→ 中国大陆用户必须走"预置 + `--offline`"，即方案 A 的联网形态对 NeoForge **不存在**。
7. **老版本元数据缺陷**（1.14.4 的 `accesstransformers:1.0.5-shadowed` / `eventbus:1.0.0-service`，§3.7）会让 `--mirror` 也失败，只能靠预置兜底。
8. **子进程黑盒**：installer 是 `java -jar`，我们只能看 stdout 抓进度（`Considering library X` / `Patching ... 1/1`），进程内进度回调拿不到。
9. **依赖"文件名魔法"**（`_FORCE_OFFLINE_INSTALLER_`）这类未文档化行为。

**未验证的假设**：installer 在**用户真的完全断网**（不是"官方 maven 不可达"而是"无网卡"）时，`--offline` 会不会在 `Util.getVanillaVersion` 那条路径上卡住。本机所有"离线"实验其实都有可用网络，只是官方 maven 不可达。**未实测。**

## 5.2 方案 B：自建安装流程（**推荐**）

**做法**（四步）：

1. **元数据**：从 installer jar 里取出 `version.json` + `install_profile.json`（jar 是公开可下的普通 zip；1.20.1 6.06MB / NeoForge 7.0MB / 26.3 8.0MB）。
2. **下载**：遍历 `version.json.libraries` + `install_profile.libraries`，把 `downloads.artifact.path/url/sha1/size` 全部灌进 `app.download.DownloadEngine`，按路径落盘到 `<dir>/libraries/`。**Mojang mappings 单独补一条**：从原版 `version.json` 的 `downloads.client_mappings` 下载（sha1 已实测与 processor 产出完全一致）。
3. **执行**：按 `install_profile.processors`（按 `sides` 过滤，缺省=两侧）逐条：
   `java -cp <resolved classpath> <jar 内主类> <args 替换占位符>`
   占位符 `{MINECRAFT_JAR} {SIDE} {ROOT} {INSTALLER} {LIBRARY_DIR} {MINECRAFT_VERSION}` + `data` 表所有 KEY。
   输出校验：有 `outputs` 就按 `@{key=sha;...}` 解析并比对；`.cache` 文件按 jarsplitter 的 3 行格式读写。
4. **落盘**：`versions/<id>/<id>.json` = `version.json` 原样字节拷贝；`launcher_profiles.json` 按需创建/合并（或不写，让 HMCL/PCL 扫描 `versions/`）。

**优点**：
1. **下载全部走我们的层**：镜像、重试、sha1、进度条、并发控制、失败安全全部生效。这是架构约束"一套下载系统服务所有加载器"的唯一满足方式。
2. **进度可见**：每一步（下库 / 解 mcp_config / 合并 mappings / jarsplit / 打补丁）都是我们自己的阶段，UI 可以真进度而不是解析 stdout。
3. **不碰用户已有文件**：我们自己决定是否覆盖、是否备份、是否拒绝装在非空目录。不会覆盖 `launcher_profiles.json`。
4. **不依赖 `launcher_profiles.json`**，也不依赖 installer 的内部行为（`/maven/`、`_FORCE_OFFLINE_INSTALLER_`、`--mirror` 语义）。
5. **对 NeoForge 是唯一可行路径**（`--mirror` 实测无效）。
6. **可以精确控制 Java 版本**：processor 用我们指定的 JVM（1.14.4 的 processor 也能在 21 上跑，因为它们只是普通 jar；实测 1.14.4 的 4 条 processor 在 Java 21 下全部成功）。
7. **可增量/可校验**：处理器有 `outputs` + `.cache` 时可以跳过重复计算（26.3 的 Forge 还给了 `--marker .forge_patched_minecraft` 这种显式幂等标记）。

**缺点 / 风险**：
1. **要跟进 pipeline 变化**：spec 0（1.14.4）→ spec 1（1.20.1/21.1）→ 简化版（26.3）三套形态都要有分支。不过实测表明**变化方向是简化**（26.3 只剩 1 条 processor）。
2. **要自己实现占位符与 `data` 解析**，含三种值语法（`[...]` 坐标 / `'...'` 字面量 / `/data/...` 资源）。这部分**有明确的字节码规则可抄**（`Install$DataEntry`），不需要猜。
3. **要自己拼 processor 的 classpath**（`install_profile.processors[].classpath` 已经是坐标列表，解析到 `libraries/` 下的路径即可）。
4. **要自己处理 Windows 上的子进程**（`javaw` vs `java`、编码、超时、kill 树）。
5. **法律/许可**：我们只是**下载并执行**官方 jar，不复制其代码，GPL 风险远低于"移植 HMCL 的实现"。但仍需在 `docs/THIRD_PARTY_CODE.md` 记录"参考了 Forge installer 的 `install_profile` 语义（非代码）"。
6. **验证成本**：每条 processor 的失败模式要自己测。

## 5.3 明确推荐：**方案 B**，但吸收方案 A 的三条正确做法

**推荐理由（按权重）**：

1. **架构约束**：MCXZ 的硬约束是"一套下载系统服务所有加载器"、"来源解析集中在 `app.source`"、"失败安全"。方案 A 把下载完全交给第三方二进制，**直接违反前两条**，且无法保证第三条（installer 下载失败时只打印一行英文，我们拿不到结构化的失败信息）。
2. **方案 A 的"省事"在事实层面不成立**：它要能离线跑通，前提是我们**已经把每个 library、每个 processor jar 都下好并按 Maven 路径放好**。这份工作做完，方案 B 剩下的只是"按坐标起子进程"——工作量差距远小于表面。
3. **NeoForge 上方案 A 的联网形态不存在**（`--mirror` 实测无效）。且这不是"镜像前缀没匹配上"这种可修补的细节：NeoForge installer 的 `DownloadUtils` **签名里就没有 `Mirror` 形参**（§3.8 字节码），`--mirror` 解析出来的 Mirror 只被 `Action.getSponsorMessage()` 拿去打印赞助商横幅。也就是说**参数被无声吞掉，没有 workaround**。NeoForge 只能靠预置 + `--offline`，而"预置"就是方案 B 的下载层。既然如此，两个加载器用两套实现是纯成本。
4. **不要重写 processor**：jarsplitter / FART / binarypatcher / installertools 都是 Maven 上的普通可执行 jar（`install_profile.libraries` 里就有），**重写它们的算法既无收益又有正确性风险**。方案 B 的边界应明确为"**我们管下载与编排，它们管计算**"。

**必须从方案 A 吸收的三条**：

- (a) 用官方 processor jar，不自己实现 patch/mapping 算法。
- (b) 严格照抄 `install_profile.data` 的三种值语法与 `{...}` 占位符替换规则（字节码可从 `net.minecraftforge.installer.actions.Install$DataEntry` / `PostProcessors` 读到语义；**只读语义、不复制代码**）。
- (c) 照抄 `.cache` 旁挂文件的 3 行格式与 `outputs` 的 `@{k=v;...}` 语法，从而获得幂等性（重复安装不重算）。

## 5.4 三个 MC 版本的适用性差异

| | 1.14.4 (Forge 28.2.30) | 1.20.1 (Forge 47.4.0) | 1.21.1 (NeoForge 21.1.264) |
|---|---|---|---|
| `install_profile.spec` | **0** | 1 | 1 |
| `path` 字段 | `net.minecraftforge:forge:1.14.4-28.2.30`（有值） | `null` | `""` |
| processor 数（client 实跑） | **4**（全部无 `sides`） | **6** | **6** |
| mappings 流程 | 单套 MCP mappings（`SpecialSource --srg-in`） | **两套合并**（MCP_DATA + DOWNLOAD_MOJMAPS + MERGE_MAPPING） | 同左 |
| 额外网络依赖 | 无（processor 内不联网） | **`DOWNLOAD_MOJMAPS` 联网** | **`DOWNLOAD_MOJMAPS` 联网** |
| patched jar 是否在 `version.json` | **是**（`forge-1.14.4-28.2.30.jar`，url 为空） | 否 | 否 |
| `outputs` 校验 | 有（`MC_SLIM_SHA`/`MC_EXTRA_SHA`/`PATCHED_SHA`） | 有 | **无** |
| installer 内 `/maven/` | **有**（可省 2 次下载） | 无 | 无 |
| 方案 B 额外工作量 | spec 0 分支 + Java 8 启动 | 两套 mappings 合并 | 沿用 1.20.1 骨架，换坐标 |
| **能否在 Java 21 启动** | **不能**（需 Java 8） | 能（实测进主菜单） | 能（实测进主菜单） |

> 对 26.3：client 侧只有 **1 条 processor**（Forge = binarypatcher，NeoForge = installertools `PROCESS_MINECRAFT_JAR`），但**原版要求 Java 25**。

**落地建议**：方案 B 的抽象应该是"**一条 processor 流水线 + 一个数据表**"，而不是"每个版本一个 if 分支"。三套 spec 的差异都能收敛到：①`spec` 决定 `path` 语义；②`processors` 数组长度与内容；③`data` 表内容。代码里唯一的版本判断应该只有 `spec == 0 / 1`。

---

# 6. Q6：各加载器支持版本矩阵的客观数据

## 6.1 数据来源与实测响应

| 加载器 | URL | 结果 |
|---|---|---|
| Fabric loader | `https://bmclapi2.bangbang93.com/fabric-meta/v2/versions/loader` | HTTP 200, 293ms, 30003 ch, **255** 条 |
| Fabric game | `https://bmclapi2.bangbang93.com/fabric-meta/v2/versions/game` | HTTP 200, 40ms, 20844 ch, **532** 条 |
| Quilt loader | `https://meta.quiltmc.org/v3/versions/loader` | HTTP 200, 413ms, 144120 ch, **307** 条 |
| Quilt game | `https://meta.quiltmc.org/v3/versions/game` | HTTP 200, 126ms, 24814 ch, **441** 条 |
| Forge promotions | `https://files.minecraftforge.net/net/minecraftforge/forge/promotions_slim.json` | HTTP 200, 1792ms, **4113** bytes |
| Forge 构建列表 | `https://bmclapi2.bangbang93.com/forge/minecraft/<mcver>` | HTTP 200（各版本 4925–83809 bytes） |
| NeoForge | `https://maven.creeperhost.net/net/neoforged/neoforge/maven-metadata.xml` | HTTP 200, 68502 bytes, **1846** 个版本 |

## 6.2 Fabric

`/v2/versions/loader` 前 8 条（`version` / `stable`）：

```
0.20.1     stable=false
0.20.0     stable=false
0.19.5     stable=true     ← 最新稳定
0.19.4     stable=false
0.19.3     stable=false
0.19.2     stable=false
0.19.1     stable=false
0.19.0     stable=false
```

- **最新 loader**：`0.20.1`（非稳定） / **最新稳定 `0.19.5`**
- `/v2/versions/game` 共 532 条，前 5 条是 `26.4-snapshot-5` … `26.4-snapshot-1`
- **1.14.4 / 1.20.1 / 1.21.1 / 26.3 全部 present=true, stable=true**
- **Fabric 支持到最新正式版 26.3** ✅

## 6.3 Quilt

`/v3/versions/loader` 前 8 条：

```
0.31.0-beta.4
0.31.0-beta.3
0.31.0-beta.2
0.31.0-beta.1
0.30.2-beta.1
0.30.1          ← 最新非预发布
0.30.1-beta.4
0.30.1-beta.3
```

- **最新 loader**：`0.31.0-beta.4`（预发布） / **最新正式 `0.30.1`**
- `/v3/versions/game` 共 441 条，前 5 条是 `26.3, 26.3-rc-3, 26.3-rc-2, 26.3-rc-1, 26.3-pre-3`
- **1.14.4 / 1.20.1 / 1.21.1 / 26.3 全部 present=true**
- **Quilt 也支持到 26.3** ✅
- ⚠️ **BMCL 的 quilt 路由 404，只能用官方 `meta.quiltmc.org`**（中国大陆可达性未实测；本次直连 413ms 成功）

## 6.4 Forge

### promotions_slim.json（官方，4113 bytes，**内容是完整的**）

关键条目（逐字）：

```
"1.14.4-latest": "28.2.30"     "1.14.4-recommended": "28.2.26"
"1.20.1-latest": "47.4.28"     "1.20.1-recommended": "47.4.10"
"1.21.1-latest": "52.1.20"     "1.21.1-recommended": "52.1.0"
"1.21.8-recommended": "58.1.0"
"26.1.2-recommended": "64.1.0"
"26.2-recommended": "65.1.0"
"26.3-latest": "66.0.13"       （26.3 尚无 recommended）
```

> ⚠️ **重要陷阱**：**BMCL 镜像上的 `promotions_slim.json` 是过期快照**（1782 bytes，`promos` 键停在 `1.15.2`，`1.20.1`/`1.21.1`/`26.3` 全都没有）。必须用 `files.minecraftforge.net` 的官方版本。
> ⚠️ 同一份官方 json 在 `maven.creeperhost.net` 上是 **403**（`x-frame-options: DENY` 等安全头），也不能用。
> ⚠️ `files.minecraftforge.net` 在本机会**间歇性挂死**（曾有一次 0 字节文件、一次 hang > 12 分钟），需要超时与重试。

### BMCL 构建列表（拿"最新 build"用，无 recommended 标记）

`https://bmclapi2.bangbang93.com/forge/minecraft/<mcver>` 返回 JSON 数组，元素为 `{_id,__v,build,files,mcversion,modified,version}`，**没有 recommended/latest 标记字段**：

| MC | 构建数 | 最新 3 个 |
|---|---|---|
| 1.14.4 | 197 | 28.2.30, … |
| 1.20.1 | 137 | 47.4.28, 47.4.27, 47.4.26 |
| 1.21.1 | 69 | 52.1.20, 52.1.19, 52.1.18 |
| **26.3** | **12** | **66.0.13, 66.0.12, 66.0.11** |

- **Forge 支持 1.14.4 / 1.20.1 / 1.21.1 / 26.3 全部四个版本** ✅
- 26.3 只有 12 个构建 → 非常新，**不要假设插件生态已就绪**

## 6.5 NeoForge

见 §4.1 的完整家族表。要点：

- **最新 `26.3.0.95`** → MC **26.3** ✅
- **`21.1.264`** → MC **1.21.1** ✅
- **`20.1.x` 不存在** → MC **1.20.1 无 NeoForge** ❌
- 映射规则：`<MC major>.<MC minor>.<build>`（1.21.1 → `21.1.x`）；新制 `<MC major>.<MC minor>.0.<build>`（26.3 → `26.3.0.x`）

## 6.6 矩阵结论（3 个 MC 版本 × 4 个加载器）

| MC | Fabric | Quilt | Forge | NeoForge |
|---|---|---|---|---|
| **1.14.4** | ✅ 支持（game 列表 present+stable） | ✅ 支持 | ✅ 支持，最新 **28.2.30**，recommended **28.2.26** | ❌ **不存在**（最早 20.2 → MC 1.20.2） |
| **1.20.1** | ✅ 支持 | ✅ 支持 | ✅ 支持，最新 **47.4.28**，recommended **47.4.10** | ❌ **不存在**（无 20.1.x 家族） |
| **1.21.1** | ✅ 支持 | ✅ 支持 | ✅ 支持，最新 **52.1.20**，recommended **52.1.0** | ✅ 支持，最新 **21.1.264** |
| **26.3**（Mojang latest release） | ✅ 支持（game 列表 stable） | ✅ 支持 | ✅ 支持但**很新**：最新 **66.0.13**，仅 12 个构建，无 recommended | ✅ 支持，最新 **26.3.0.95** |

其它可直接写进 `docs/LOADER_SUPPORT_MATRIX.md` 的事实：

- **Fabric loader** 最新稳定 **0.19.5**，最新 **0.20.1**
- **Quilt loader** 最新正式 **0.30.1**，最新 **0.31.0-beta.4**（预发布）
- **原版 26.3 要求 Java 25**（`javaVersion: 25`, runtime `java-runtime-epsilon`），1.21.1 → 21，1.20.1 → 17，1.14.4 → 8
- **"最新 MC" 不是 26.3**：piston-meta 的 `latest.snapshot` 是 `26.4-snapshot-5`；Fabric game 列表头部也是 26.4 快照。UI 上若要显示"最新正式版"应用 `latest.release`（26.3），**不要用列表第一个元素**。

---

# 7. 实测清单与未实测假设

## 7.1 已实测验证（可直接作为实现依据）

**安装器结构**
1. Forge 1.20.1 installer 356 条目、含 `version.json`(16612) + `install_profile.json`(39109)、无 `/maven/` 无 `/cache/`
2. Forge 1.20.1 `version.json`：id/inheritsFrom/mainClass(`cpw.mods.bootstraplauncher.BootstrapLauncher`)/29 libraries/arguments 全文
3. Forge 1.20.1 `install_profile`：spec=1、minecraft=1.20.1、path=null、36 libraries、10 processors
4. Forge 1.20.1 processor sides 分布：client×1 / client+server×0 / server×4 / 无 sides×5 → **client 实跑 6 条**
5. Forge 1.20.1 `data` 为单层 `KEY→{client,server}` 结构（**不是** client/server/common 三分法），含 3 种值语法
6. 六个占位符的实际指向（字节码 `PostProcessors.process` + 真实 processor 日志双重确认）
7. Forge 1.14.4 installer 354 条目、**有 `/maven/`** 内嵌 `forge-...jar` + `forge-...-universal.jar`、spec=0、4 processors 全无 sides
8. Forge 26.3-66.0.13 installer 373 条目、有 `/maven/` shim+universal、5 processors（client×1）、`arguments.jvm` 仅 3 项
9. NeoForge 21.1.264 installer 411 条目、install_profile 70 libraries / 10 processors（client×1）、**processors 全无 `outputs`**、data 无 `*_SHA`
10. NeoForge 26.3.0.95 installer 410 条目、libraries=30、**processors=2**、mainClass=`net.neoforged.fml.startup.Client`、无 `-p`/无 ignoreList

**Q2（processor 必需性）**
11. 缺 3 个产物 → `Invalid paths argument, contained no existing paths: [srg, extra, forge-client]` @ `FMLLoader.beginModScan`（1.20.1）
12. 补齐后 1.20.1 **实测进入主菜单**（2089 行日志，类从 srg.jar 加载）
13. NeoForge 21.1.264 A/B：产物在 → 进主菜单；移走 → `NoClassDefFoundError: LoadingOverlay`（**两条对照实验**）
14. 3 个产物在 Maven 上 404（1.20.1-client / srg / 1.14.4-patched / 26.3-client / neo-client / neo-patched，**6 条 404**）

**Q3（安装器离线）**
15. 四个 installer 在 Java 21 `--help` 全部 EXITCODE=0（14.4/20.1/26.3/NeoForge）
16. `--offline` 在 `DownloadUtils.getConnection` 首行短路，`OFFLINE_MODE` 静态字段
17. 预置库 → `File exists: Checksum validated.` 逐个跳过（1.20.1 13033 行日志）
18. 1.20.1 / 1.14.4 / NeoForge 21.1.264 三次 `--offline` 安装 **EXITCODE=0 + Successfully installed**
19. 1.14.4 离线安装 **网络请求 0 次**
20. 无 `-Dforge.installer.skipDownload`；离线只有 `--offline` / `OFFLINE_MODE` / `_FORCE_OFFLINE_INSTALLER_` 三条
21. 必须预置 `launcher_profiles.json`，否则 `There is no minecraft launcher profile in ...`
22. `--offline` 拦不住 `DOWNLOAD_MOJMAPS`（实测仍联网；产出文件 sha1 与官方 `client_mappings.sha1` 一致）
23. `--mirror` 语义 = `mirror.getUrl() + download.getPath()`，需 `url.endsWith(path)`，不替换 `libraries.minecraft.net`
24. 1.20.1 无 `--mirror` 联网安装：creeperhost×58 自动镜像，`maven.minecraftforge.net` 下载 0 次
25. 1.20.1 有 `--mirror`：creeperhost×58，官方 maven 0 次
26. 26.3 有 `--mirror`：creeperhost×46，官方 maven 0 次
27. 1.14.4 有 `--mirror` → EXITCODE=1（2 个 path/url 不一致的库绕过 mirror）
28. NeoForge `--mirror` → EXITCODE=1（82 次直连 maven.neoforged.net，mirror **无效**）
29. NeoForge 预置 URL 必须剥掉 `releases/` 前缀（否则 51 个 404）
30. 安装产物尺寸（1.20.1 / 1.14.4 / NeoForge 各 7–9 项，真实字节数见 §3.5 / §4.4）
31. `.cache` 文件 3 行格式（Input/Srg/Output）实测内容
32. installer 会写 `launcher_profiles.json` 的 `profiles.forge`（含 base64 icon）
33. 1.14.4 装完在 Java 21 **启动失败**（`NoSuchFieldException: ucp`，ModLauncher 4.1.0）

**Q6（矩阵）**
34. Fabric loader 255 条，最新 0.20.1 / 稳定 0.19.5；game 532 条，26.3 stable
35. Quilt loader 307 条，最新 0.30.1 正式 / 0.31.0-beta.4；game 441 条，26.3 present
36. Forge 官方 promotions_slim.json 完整（1.14.4/1.20.1/1.21.1/26.3 的 latest+recommended 实值）
37. **BMCL 的 promotions_slim.json 是过期快照**（停在 1.15.2）；creeperhost 上该文件 403
38. Forge 每个 MC 的构建数与最新号（1.14.4→28.2.30，1.20.1→47.4.28，1.21.1→52.1.20，26.3→66.0.13）
39. NeoForge 1846 个版本、14 个家族全表、latest=26.3.0.95、**无 20.1.x**
40. NeoForge 版本→MC 映射被两个真实 jar 证实（21.1.264→1.21.1，26.3.0.95→26.3）
41. 原版 javaVersion：1.14.4=8 / 1.20.1=17 / 1.21.1=21 / **26.3=25**
42. Mojang mappings 可从原版 `version.json` 的 `downloads.client_mappings` 取得，sha1 与 processor 产出**完全一致**（1.20.1 与 1.21.1 两例）

**processor 级补测（§3.4.1 / §3.4.2）**
43. Forge installertools 1.4.1 的 `DOWNLOAD_MOJMAPS` **有** `--skipIfExists`：加它 → `Skip: true` / `Skipping as output file exists` / EXITCODE=0 / 哨兵文件未被改写（size 16）；不加 → `Skip: false` / 文件被重下（size 8001795）
44. 官方 `install_profile.processors[4].args` **不传** `--skipIfExists`，因此即便预置了 `{MOJMAPS}` 也仍会联网重下（解释了 §3.4 的 `--offline` 漏洞）
45. NeoForge installertools 2.1.2 的 `DOWNLOAD_MOJMAPS` **没有** `--skipIfExists`（`joptsimple.UnrecognizedOptionException`），且字节码是 `File.exists()` → `File.delete()` → 重下：哨兵 16B/23:21:29 → 9598610B/23:21:32
46. 退出码不可信：Forge `DownloadMojmaps` 的异常表吞掉 `joptsimple/OptionException`（target 957 → `printHelpOn` + `printStackTrace` + `return`），`--bogusOption` 下 **EXITCODE=0**；NeoForge 同场景非 0
47. Forge/NeoForge `ConsoleTool --task NOT_A_TASK` 均在 enum 层抛 `IllegalArgumentException: No enum constant ...Tasks.NOT_A_TASK`，**EXITCODE=1**（说明异常表只吞 `OptionException` 一族）

## 7.2 未实测的假设（实现前需补测）

1. **真断网环境下 `DOWNLOAD_MOJMAPS` 的行为**——§3.4.1 用哨兵文件在"有网"环境证明了 Forge 的 `--skipIfExists` 分支不读不写文件，但**没有在真正断网（无网卡）环境下复验**；NeoForge 侧已确定无法跳过，只能由编排层跳过该 processor。
2. **完全断网（无网卡）下 installer `--offline` 的行为**——本机所有"离线"实验都有可用网络，只是官方 maven 不可达。`Util.getVanillaVersion` 路径未在真断网下测过。
3. **无 `launcher_profiles.json` 时 HMCL/PCL 能否识别我们写的 `versions/`**——推断可以（它们扫描 `versions/`），**未用真实 HMCL/PCL 验证**。
4. **26.3 的实际启动**——本机只有 JDK 21，而原版 26.3 需要 Java 25，无法验证。Forge 26.3 / NeoForge 26.3 同样未启动过。
5. **`--mirror` 对 Forge 26.3 的 26.3 版本 jar 是否还有别的元数据缺陷**——26.3 只测了安装成功（EXITCODE=0），未做完整启动验证。
6. **Windows 上以 `javaw` 隐藏窗口跑 processor 的可行性**——未测。
7. **Quilt 在 `maven.creeperhost.net` 上的可用性**——已知 `org/quiltmc` 是 404（前序环境探测），因此 Quilt 只能走官方 maven 或 BMCL 的 `/maven/` 代理；**本次未实测 Quilt 安装**。
8. **多个加载器共存于同一目录**（Forge + Fabric + 原版）时的库覆盖/冲突——未测。
9. **1.14.4 的 spec 0 `path` 语义对落盘路径的影响**——未做完整安装产物对比（只确认了离线安装 EXITCODE=0）。
10. **内存/磁盘占用与并发度**——未测。

---

## 附录 A：本次实验的命令与目录

```powershell
# 网络（一律用 Java）
& 'C:\Program Files\Zulu\zulu-21\bin\java.exe' 'D:\mcxz\.bootstrap\research\Fetch.java'
& 'C:\Program Files\Zulu\zulu-21\bin\java.exe' 'D:\mcxz\.bootstrap\research\BulkFetch.java' <manifest.txt>
& 'C:\Program Files\Zulu\zulu-21\bin\java.exe' 'D:\mcxz\.bootstrap\research\Q6.java'

# 安装器（离线）
& 'C:\Program Files\Zulu\zulu-21\bin\java.exe' -jar 'D:\mcxz\.bootstrap\research\forge-1.20.1-47.4.0-installer.jar' `
    --installClient 'D:\mcxz\.bootstrap\research\fintest\gamedir' --offline

# 安装器（联网 + 镜像）
& 'C:\Program Files\Zulu\zulu-21\bin\java.exe' -jar 'D:\mcxz\.bootstrap\research\forge-26.3-66.0.13-installer.jar' `
    --installClient 'D:\mcxz\.bootstrap\research\f26mirror\gamedir' --mirror https://maven.creeperhost.net/
```

实验目录（全部在 `.gitignore` 覆盖的 `D:\mcxz\.bootstrap\research\` 内）：

```
forge-1.20.1-47.4.0-installer.jar        6056587
forge-1.14.4-28.2.30-installer.jar       6490511
forge-26.3-66.0.13-installer.jar         7981966
neoforge-21.1.264-installer.jar          6992411
neoforge-26.3.0.95-installer.jar         3691937
fintest/    gamedir  1.20.1 离线安装 + 启动验证
f14test3/   gamedir  1.14.4 离线安装（唯一成功的一份）
f26mirror/  gamedir  26.3 + --mirror 联网安装（成功）
neotest/    gamedir  NeoForge 21.1.264 离线安装 + 启动验证
neomirror/  gamedir  NeoForge 21.1.264 + --mirror（失败，82 次超时）
```

## 附录 B：写实现时最容易踩的 7 个坑

1. `-DignoreList` 的 `${version_name}` 必须替换为**原版版本号**（`1.20.1`），不是 profile id。
2. classpath 去重键必须是 `group:artifact:classifier`（只按 `group:artifact` 去重会丢 `natives-windows`，报 `Module org.lwjgl not found`）；同时要应用 library 的 `rules`（os allow/disallow）。
3. NeoForge 的库 URL 要**剥掉 `releases/`** 前缀再映射到 creeperhost（`https://maven.neoforged.net/releases/` → `https://maven.creeperhost.net/`）。
4. 1.14.4 有 2 个库 `name` 的 classifier 与 `path` 不一致（`accesstransformers:1.0.5-shadowed`、`eventbus:1.0.0-service`），**必须按 `path` 而非按 `name` 落盘**，且别指望 URL 替换能救。
5. `assetsDir` 必须是**已存在的目录**，否则 jopt-simple 抛 `OptionArgumentConversionException`。
6. 启动前要建 `assets/indexes/<assetIndex>.json` 与 `assets/objects/`，否则进主菜单时刷 `NoSuchFileException .../assets/objects/5f/5ff048...`。
7. 26.3 需要 **Java 25**，1.14.4 需要 **Java 8**。安装器和 processor 本身在 Java 21 上没问题，但**启动 JVM 必须按 MC 版本选**。
