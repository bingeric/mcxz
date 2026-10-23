# 发布流程（RELEASING）

> 这份文档回答什么问题：**MCXZ 的版本号怎么定、发一个版本之前必须逐项确认什么、三大平台各产出什么形态的安装包、GPL 要求的源码包怎么给？**

- 版本号来源：[`build.gradle.kts`](../build.gradle.kts) 第 9 行 `version = "0.1.0-SNAPSHOT"`
- 打包任务：`jpackageImage`（`build.gradle.kts` 第 103–120 行）
- 许可证义务：[`docs/LICENSING.md`](LICENSING.md) §6
- 组件声明：[`THIRD_PARTY_NOTICES.md`](../THIRD_PARTY_NOTICES.md)

**当前状态：尚未发布过任何版本。** git 仓库零 commit（实测 `git log` 报
"your current branch 'main' does not have any commits yet"），所以下文全部是流程规范，
不是历史记录。发布前请按 §2 逐项打勾，**打不了勾的项如实写「未完成」**。

## 1. 版本号策略

采用 **SemVer 2.0.0**：`MAJOR.MINOR.PATCH`，预发布用 `-SNAPSHOT` / `-rc.N`。

### 1.1 当前与目标形态

| 阶段 | 版本字符串 | 说明 |
|---|---|---|
| 开发中（现状） | `0.1.0-SNAPSHOT` | `-SNAPSHOT` 是**开发中**标记，**不得发布** |
| 首个技术预览 | `0.1.0-rc.1` | 候选版，允许有已知问题，发布说明必须列出 |
| 首个正式版 | `0.1.0` | 至少一个加载器完成「启动器兼容验证」才能算正式 |
| 0.x 期间 | `0.MINOR.PATCH` | `0.x` 期间 API/行为都可能变；`MINOR` 升 = 有不兼容变更 |
| 1.0.0 | — | 触发条件见 §1.3 |

### 1.2 何时升哪一位

| 变更类型 | 升位 | 例子 |
|---|---|---|
| 修 bug、不改行为契约 | `PATCH` | 修 `FileDownloader` 取消后未删临时文件 |
| 新增功能、向后兼容 | `MINOR` | 新增 Quilt 加载器支持 |
| 破坏 `app.domain` 契约、改变产物目录布局、改配置格式 | `MINOR`（0.x 期间）/ `MAJOR`（1.0 之后） | `InstallPlan` 字段变更 |
| 仅文档/构建脚本、无行为变化 | 不升版本 | 修 README 错别字 |

### 1.3 进入 1.0.0 的条件

全部满足才允许把 `MAJOR` 提到 1：

- [ ] 五类加载器（Vanilla / Fabric / Quilt / Forge / NeoForge）各自完成**真实安装验证**
- [ ] 至少 HMCL **或** PCL 完成**启动器兼容验证**（人工，负责人：user）
- [ ] `app.domain` 契约在连续两个 `MINOR` 版本内无破坏性变更
- [ ] 有可用的源码包发布流程（§6），且实际演练过一次

### 1.4 版本号出现的位置

改版本号时**只改一处**，其余派生：

| 位置 | 是否手改 |
|---|---|
| `build.gradle.kts` 第 9 行 `version = "..."` | ✅ **唯一手改点** |
| `THIRD_PARTY_NOTICES.md` 顶部「对应项目版本」行 | ✅ 同步更新 |
| jar 名 `mcxz-<version>.jar` | ❌ Gradle 派生 |
| jpackage `--app-version` | ❌ 派生自 `project.version` 去掉 `-` 之后部分（`0.1.0-SNAPSHOT` → `0.1.0`） |
| `installDist` 脚本 | ❌ 派生 |

> **注意**：`--app-version` 取的是 `substringBefore('-')`，所以 `1.0.0-rc.1` 会变成
> `1.0.0`。jpackage 的 `--app-version` 只接受 `MAJOR.MINOR[.PATCH]` 形式，
> 预发布标识是否需要单独体现在产物名里 → **待确认（负责人：lead）**。

## 2. 发布前检查清单

按顺序执行。**每项都要贴真实输出**，不得写「应该没问题」。

### 2.1 构建与测试（门禁）

- [ ] `.\gradlew.bat clean check build` **全绿**
      （实测注意：`check` 不含 `integrationTest`；`test` 当前是 `NO-SOURCE`，
      报告时必须如实写「尚无测试用例」）
- [ ] `.\gradlew.bat integrationTest` 手动跑过，结果记录（最长 45 分钟）
- [ ] 编译器告警为零 —— 构建已开 `-Xlint:all -Werror`，任何告警都会直接失败
- [ ] `.\gradlew.bat dependencies --configuration runtimeClasspath` 输出与
      `THIRD_PARTY_NOTICES.md` §1 逐条一致（**必须联网跑**；离线缓存里
      JUnit 只到 5.10.2，无法验证 5.11.4）

### 2.2 文档

- [ ] `README.md` 的「当前支持状态」与真实情况一致（不得把「设计支持」写成「已支持」）
- [ ] `docs/LOADER_SUPPORT_MATRIX.md`、`docs/LAUNCHER_COMPATIBILITY.md` 已更新
      （这两个文件目前**尚不存在**，见 §10 待确认）
- [ ] `docs/agents/WORK_BOARD.md` 中本次范围的任务均为 `Done` 且有真实验证记录
- [ ] [`THIRD_PARTY_NOTICES.md`](../THIRD_PARTY_NOTICES.md) 已更新：版本号、核对日期、
      新增/升级的依赖行、JDK 行
- [ ] [`docs/THIRD_PARTY_CODE.md`](THIRD_PARTY_CODE.md) 无未登记复用

### 2.3 许可证合规

- [ ] `LICENSE` **未被修改**：`git diff` 与上一发布比对应为空（本项目不允许换证）
- [ ] `LICENSE` 仍是 GPL-3.0 全文 674 行（实测行数）
- [ ] 没有新增未在 `THIRD_PARTY_NOTICES.md` 中声明的依赖
- [ ] 没有引入 EPL-2.0 / CDDL 等不兼容许可证到 `implementation`
- [ ] 产物名称与 HMCL / PCL 明确区分（[`docs/LICENSING.md`](LICENSING.md) §7）

### 2.4 产物

- [ ] `.\gradlew.bat installDist` 成功，`build/install/mcxz/lib/` 下 jar 齐全
- [ ] `.\gradlew.bat jpackageImage` 成功（**当前已知会失败，见 §3.1**）
- [ ] 产物能在**干净机器**上启动（不带 JDK 的系统）
- [ ] 产物里的 `LICENSE` 与 `THIRD_PARTY_NOTICES.md` 可访问（§5）
- [ ] 源码包已生成并与之对应（§6）

### 2.5 发布动作

- [ ] `main` 分支有 commit 且打 tag：`v<version>`（如 `v0.1.0`）
- [ ] tag 指向的 commit 与产出二进制的源码**完全一致**
- [ ] Release 页同时上传：二进制、`-src.zip`、`SHA256SUMS.txt`
- [ ] 发布说明按 §9 模板填写，已知问题逐条列出

## 3. 打包

### 3.1 当前可用的任务与已知缺陷

| 任务 | 作用 | 实测状态（2026-10-23） |
|---|---|---|
| `installDist` | 生成 `build/install/mcxz/`（`bin/` 启动脚本 + `lib/` 全部 jar） | ✅ 成功 |
| `jpackageImage` | 调 `jpackage --type app-image` 生成 `build/jpackage/MCXZ/` | ⚪ **无法在本沙箱验证**（外部限制，见下） |

**已修好的历史缺陷**：`--main-jar` 曾经传成 `mcxz-0.1.0-SNAPSHOT.jar` 而 `--input` 指向
`build/install/mcxz`，jpackage 因在主目录根部找不到主 jar 报

```
错误: 在指定目录中找不到指定的主 JAR 文件 mcxz-0.1.0-SNAPSHOT.jar
```

现已在 [`build.gradle.kts`](../build.gradle.kts) 改为 `--input build/install/mcxz/lib`
（`--main-jar` 相对 `--input` 解析），并把 `--app-version` 规范化成三段数字
（jpackage 不接受 `0.1.0-SNAPSHOT` 这种 SemVer 预发布后缀）。**上述报错已不再出现。**

**当前阻塞点不是配置，而是环境**：`jpackage` 在本会话的沙箱里对**任何**目标目录都报

```
错误: 目标目录 D:\mcxz\build\jpackage 不可写
错误: 目标目录 D:\mcxz\.bootstrap\jpkg-root\out 不可写
错误: 目标目录 C:\Users\eric\AppData\Local\Temp\dsh-.../mcxz-jpkg 不可写
```

而同一进程里 PowerShell 与普通 JVM **都能正常写入这些目录**（实测 `New-Item` / `Files.writeString`
均成功）。差异的线索是：`Files.isWritable(...)` 在这个沙箱内对**所有**路径（含工作区、`build/`、
`java.io.tmpdir`）一律返回 `false`——jpackage 的「目标目录可写」预检依赖的就是这类探测，
于是它在走到真正写盘之前就退出了。

结论：**`jpackageImage` 的配置已就绪，但产物必须在沙箱外验证。**
待确认（负责人：lead）：在正常权限的 Windows / Linux / macOS 上跑 `installDist` + `jpackageImage`，
确认能产出可运行的 app-image。


### 3.2 jpackage 产物内含 JDK

`--type app-image` 会把构建机 `java.home` 的整个运行时复制进产物 `runtime/` 目录：

- 运行时：Azul Zulu OpenJDK 21.0.11（`Zulu21.50+19-CA`），GPL-2.0 WITH Classpath-exception-2.0
- 后果：产物自带 JRE，用户无需装 Java；但**必须用目标平台的 JDK 构建**
  （Windows 上不能用 Linux 的 JDK 打 Linux 包，`jpackage` 不支持跨平台交叉打包）
- 声明义务：见 [`THIRD_PARTY_NOTICES.md`](../THIRD_PARTY_NOTICES.md) §6

### 3.3 三大平台产物形态

`--type app-image` 只是「一个目录」，不是可分发的安装包。正式发布需要各平台再打包。

| 平台 | 构建机要求 | app-image 后处理 | 最终产物 | 优先级 |
|---|---|---|---|---|
| **Windows** | Windows + JDK 21（含 `jpackage`） | `app-image` → 用 `jpackage --type exe`（WiX 3.x）或 `--type msi` | `MCXZ-<ver>-windows-x64.exe` / `.msi` | 首发目标 |
| **Linux** | 对应发行版 + `fakeroot` + `dpkg-deb`（deb）/ `rpm-build`（rpm） | `jpackage --type deb` / `--type rpm` | `mcxz_<ver>_amd64.deb` / `mcxz-<ver>-1.x86_64.rpm` | 首发目标（较易） |
| **macOS** | macOS + Xcode CLT（含 `codesign`） | `jpackage --type dmg`；分发前需签名与公证 | `MCXZ-<ver>.dmg` | 首版可先只发 `app-image` zip |

**平台验证状态**（来自 `docs/DEVELOPMENT_SETUP.md` §7，实测过的事实）：

| 平台 | 构建 | 测试 | GUI 启动 | 打包 |
|---|---|---|---|---|
| Windows | ✅ 已验证 | ⚠️ 无测试用例 | ✅ 已验证 | ❌ 未验证（`jpackageImage` 失败，§3.1） |
| Linux | ⬜ 未验证 | ⬜ 未验证 | ⬜ 未验证 | ⬜ 未验证 |
| macOS | ⬜ 未验证 | ⬜ 未验证 | ⬜ 未验证 | ⬜ 未验证 |

**未验证不等于不支持**，但发布说明里不得写「支持 Linux/macOS」，只能写「未验证」。

### 3.4 建议的执行顺序

```powershell
# 1. 干净构建
.\gradlew.bat clean check build

# 2. 生成可分发的目录形态
.\gradlew.bat installDist

# 3. 生成自带 JRE 的 app-image（修复 §3.1 后可用）
.\gradlew.bat jpackageImage

# 4. 人工冒烟：直接运行 app-image 里的可执行文件
#    build\jpackage\MCXZ\MCXZ.exe
```

## 4. 产物命名规范

格式：`MCXZ-<version>-<os>-<arch>.<ext>`，全小写 `os`/`arch`，版本号保留点上层级。

| 字段 | 取值 | 例 |
|---|---|---|
| `MCXZ` | 固定，全大写 | `MCXZ` |
| `version` | 与 tag 一致（去掉 `v` 前缀） | `0.1.0`、`0.1.0-rc.1` |
| `os` | `windows` / `linux` / `macos` | `windows` |
| `arch` | `x64` / `aarch64` | `x64` |
| `ext` | `exe` / `msi` / `deb` / `rpm` / `dmg` / `zip` | `exe` |

示例：

```
MCXZ-0.1.0-windows-x64.exe
MCXZ-0.1.0-windows-x64.msi
mcxz_0.1.0_amd64.deb
mcxz-0.1.0-1.x86_64.rpm
MCXZ-0.1.0-macos-x64.dmg
MCXZ-0.1.0-macos-aarch64.dmg
mcxz-0.1.0-src.zip
SHA256SUMS.txt
```

附带产物：

- `SHA256SUMS.txt`：所有产物的 SHA-256，一行一个，格式 `<hash>  <filename>`，
  便于用户校验。**不要**只给 MD5。
- `mcxz-<version>-src.zip`：**GPL 合规必需**，见 §6。

## 5. 产物内必须可访问的许可证文件

任选其一（推荐两者都做）：

| 做法 | 说明 |
|---|---|
| **A（推荐）** 发布页附 `LICENSE` 与 `THIRD_PARTY_NOTICES.md` | 最省事，且随 Release 一起被归档 |
| **B** 打进产物 | jpackage 支持 `--license-file <path>`（生成安装包的许可页）；app-image 也可把两份文件复制进产物根目录 |

**不可省略**：Apache-2.0 要求保留 `NOTICE`。Jackson 的 `META-INF/LICENSE` 与
`META-INF/NOTICE` 实测已存在于 `jackson-databind-2.18.2.jar` 内，**不得**在打包时
剔除或重命名（例如不能加 `--exclude` 规则把它们过滤掉）。

## 6. 源码包义务（GPL-3.0 §6）

分发二进制就必须能提供**对应源码**。本项目要求**每次发布都同时上传源码包**。

### 6.1 源码包内容

`mcxz-<version>-src.zip` 必须包含（缺一即不合规）：

| 必须包含 | 原因 |
|---|---|
| `src/main/java/**` | 应用源码 |
| `src/test/**`、`src/integrationTest/**`（若存在） | 测试源码，用于验证 |
| `build.gradle.kts`、`settings.gradle.kts` | 构建定义 |
| `gradle/wrapper/gradle-wrapper.jar`、`gradle-wrapper.properties` | 可复现的构建工具 |
| `gradlew`、`gradlew.bat` | 构建入口 |
| `gradle.properties` | 构建参数 |
| `gradle/libs.versions.toml`（若被使用） | 版本声明 |
| `LICENSE` | 许可证全文 |
| `THIRD_PARTY_NOTICES.md`、`docs/THIRD_PARTY_CODE.md`、`docs/LICENSING.md` | 第三方声明与许可证政策 |

**不需要**包含：`.git`、`.gradle/`、`build/`、`.bootstrap/`、`.test-game/`、`dist/`、
`jpackage-out/`、`*.log`（已在 `.gitignore` 中忽略）。

### 6.2 生成方式

优先用 `git archive`，保证源码包与 tag 严格对应：

```powershell
git archive --format=zip --prefix=mcxz-0.1.0/ -o dist\mcxz-0.1.0-src.zip v0.1.0
```

若该次发布含未提交到仓库的必需文件，则改用显式文件清单打包，
并在发布说明中说明差异——**不要**直接把工作目录整个 zip 掉。

### 6.3 硬性约束

- 源码包必须对应**所发布的那个 commit**，不能只给 `main` 分支链接。
- 不得限制为「付费/注册方可下载」。
- 产物内含的 JDK 与 JavaFX 源码由上游提供，本项目提供链接即可
  （[`THIRD_PARTY_NOTICES.md`](../THIRD_PARTY_NOTICES.md) §1 的许可证原文位置表）。

## 7. 发布后

- [ ] 在 `README.md` 的版本/状态处更新（若 README 提供版本号或状态表）
- [ ] 在 `docs/agents/WORK_BOARD.md` 记录发布完成（含 tag 与日期）
- [ ] 归档本次发布的实测记录（构建输出、冒烟结果、启动器验证结果）——
      这些是「`Done` 必须有真实验证记录」的证据
- [ ] 若发布后发现问题，**不要**移动或复用已发布的 tag；发新的 `PATCH` 版本

## 8. 回滚

| 情况 | 做法 |
|---|---|
| 产物无法启动（构建问题） | 从 Release 页撤下该产物，保留源码包，发布新的 `PATCH` |
| 安装逻辑写坏用户目录（严重） | 立即撤下全部二进制，发布公告说明影响范围与恢复方法，**不要**静默替换 |
| 许可证/声明遗漏 | 补发 Release 说明并上传修正后的产物；**不得**只改文档不重发产物 |
| tag 打错（指向错误 commit） | 删除 tag 后重新打**仅限未有人下载**；已有人下载则必须升版本号 |

回滚**不能**通过修改已发布二进制实现。任何人已下载的二进制无法回收。

## 9. 发布说明模板

复制下面这段填，删除不适用的行，**已知问题一栏不得留空或写「无」**（没有就写
"目前未发现"并附已执行的验证清单）。

```markdown
# MCXZ <version>

发布日期：<YYYY-MM-DD>
对应源码：`v<version>`（源码包 `mcxz-<version>-src.zip`）

## 本次变更

### 新增
- 

### 变更
- 

### 修复
- 

## 支持状态

| 项目 | 状态 | 依据 |
|---|---|---|
| Vanilla 安装 | 未验证 / 实现完成 / 真实安装验证 / 启动器兼容验证 | |
| Fabric | 同上 | |
| Quilt | 同上 | |
| Forge | 同上 | |
| NeoForge | 同上 | |
| Windows | 同上 | |
| Linux | 同上 | |
| macOS | 同上 | |

> 状态含义见 README「当前支持状态」。**未验证不等于不支持，但本说明不宣称未验证的能力。**

## 已知问题

- 

## 下载

| 文件 | 平台 | 大小 | SHA-256 |
|---|---|---|---|
| MCXZ-<version>-windows-x64.exe | Windows x64 | | |
| mcxz_<version>_amd64.deb | Linux amd64 | | |
| MCXZ-<version>-macos-x64.dmg | macOS x64 | | |
| mcxz-<version>-src.zip | 源码（GPL-3.0 §6 义务） | | |

## 许可证

MCXZ 以 **GPL-3.0-only** 发布，全文见 `LICENSE`。
本次产物包含的第三方组件及其许可证见 `THIRD_PARTY_NOTICES.md`。
产物内嵌 Azul Zulu OpenJDK 21 运行时（GPL-2.0 WITH Classpath-exception-2.0）。

## 校验

```powershell
# Windows
Get-FileHash MCXZ-<version>-windows-x64.exe -Algorithm SHA256
```

```bash
# Linux / macOS
sha256sum -c SHA256SUMS.txt
```

## 免责声明

Minecraft 是 Mojang Studios 的商标。本项目为独立第三方工具，与 Mojang、Microsoft
无隶属关系，也不隶属于 HMCL、PCL 项目。本项目不提供任何游戏内容。
```

## 10. 待确认事项

| 项 | 状态 |
|---|---|
| `jpackageImage` 的 `--main-jar` 路径缺陷修复（属 `build.gradle.kts`） | 待确认（负责人：lead）——已实测失败，修法见 §3.1 |
| 预发布版本（`-rc.N`）是否要体现在产物文件名里 | 待确认（负责人：lead） |
| Windows 安装包用 `exe`（WiX）还是 `msi`，以及是否需要代码签名证书 | 待确认（负责人：lead） |
| macOS 是否具备签名与公证条件（Apple Developer 账号） | 待确认（负责人：lead） |
| Linux 首发目标发行版（deb 优先还是 rpm 优先） | 待确认（负责人：lead） |
| 发布渠道（GitHub Releases？是否有其他镜像） | 待确认（负责人：lead） |
| `docs/LOADER_SUPPORT_MATRIX.md` 与 `docs/LAUNCHER_COMPATIBILITY.md` 尚不存在，而 `README.md` 与本文都引用它们 | 待确认（负责人：lead） |
| 项目版权持有人与年份（`LICENSE` 无版权行，影响 §5 与 GPL §5(a)） | 待确认（负责人：lead） |
| `docs/adr/0004-source-mirror-strategy.md` 被 `docs/ARCHITECTURE.md:156` 引用但不存在 | 待确认（负责人：lead） |
