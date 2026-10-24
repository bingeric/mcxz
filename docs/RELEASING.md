# 发布流程（RELEASING）

> 这份文档回答什么问题：**MCXZ 的版本号怎么定、发一个版本之前必须逐项确认什么、三大平台各产出什么形态的安装包、GPL 要求的源码包怎么给？**

- 版本号来源：[`build.gradle.kts`](../build.gradle.kts) 第 9 行 `version = "0.1.0-SNAPSHOT"`
- 分发任务：`dist`（打 `dist/mcxz.jar` + `dist/MCXZ.exe`，见 §3.0）
- 打包任务：`jpackageImage`（备选路线，见 §3.1）
- 许可证义务：[`docs/LICENSING.md`](LICENSING.md) §6
- 组件声明：[`THIRD_PARTY_NOTICES.md`](../THIRD_PARTY_NOTICES.md)

**当前状态：尚未发布过任何版本，但分发产物已经能构建并冒烟通过**（`dist` 的 jar 与 exe
均实测启动 GUI，见 §3.0）。下文 §2 的检查清单仍是流程规范，不是历史记录；
发布前请按 §2 逐项打勾，**打不了勾的项如实写「未完成」**。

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
      （实测注意：`check` 不含 `integrationTest`；`test` 当前是 **37 suite / 418 tests**，
      全部离线可跑。报告时贴真实计数，不得只写「全绿」）
- [ ] `.\gradlew.bat integrationTest` 手动跑过，结果记录（最长 45 分钟）
- [ ] `.\gradlew.bat dist` 产出 `dist/mcxz.jar` 与 `dist/MCXZ.exe`，并按 §3.0 冒烟过
- [ ] 编译器告警为零 —— 构建已开 `-Xlint:all -Werror`，任何告警都会直接失败
- [ ] `.\gradlew.bat dependencies --configuration runtimeClasspath` 输出与
      `THIRD_PARTY_NOTICES.md` §1 逐条一致（**必须联网跑**；离线缓存里
      JUnit 只到 5.10.2，无法验证 5.11.4）

### 2.2 文档

- [ ] `README.md` 的「当前支持状态」与真实情况一致（不得把「设计支持」写成「已支持」）
- [ ] `docs/LOADER_SUPPORT_MATRIX.md`、`docs/LAUNCHER_COMPATIBILITY.md` 已更新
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

#### 自动化路线（已配置，未在真实 GitHub 上跑过）

`.github/workflows/release.yml` 已经写好并在本地校验过（YAML 解析、结构断言、`${{ }}` 配平、
内嵌 PowerShell 实际执行过），但**从未在 GitHub 上运行**——本机无网络，触发条件、
`actions/*` 与 `softprops/action-gh-release@v2` 的真实行为都未验证。

它会做的事：

1. `push` 一个 `v*` tag（或手动 `workflow_dispatch`）触发。
2. `windows-latest` + Temurin JDK 21 + `gradle/actions/setup-gradle@v4`。
3. `.\gradlew.bat --no-daemon --stacktrace clean build -x integrationTest` —— **`build` 会重跑全部单元测试**，所以坏 commit 出不了发布。
4. `.\gradlew.bat --no-daemon --stacktrace dist` —— 产出 `dist/mcxz.jar` + `dist/MCXZ.exe`。
5. 写 `dist/SHA256SUMS.txt`（`<hash>␠␠<文件>`，LF，`sha256sum -c` 可直接用；缺任一产物就抛错而不是写半份校验和）。
6. 上传 `dist/` 为 Actions artifact（`if: always()`，保留 14 天）。
7. `softprops/action-gh-release@v2` 发 Release，附件即 §3.0 的三个文件。

**手动运行是安全的**：没有 tag 时会合成 `v0.0.0-build.<run_number>` 并标记为 prerelease，
所以手动跑只验证流水线，不会冒充正式版本。

**必须人工做的部分**（自动化不覆盖）：

- `-src.zip` 源码包（GPL-3.0 §6 义务，见 §6）**不由 workflow 生成**，需人工附上。
- `integrationTest` 真实安装验证**不在 CI 里**（需要数百 MB 下载与十分钟级耗时，且依赖第三方端点），
  发布前手动跑并在检查清单里记录结果。
- 发布说明正文（§9 模板）由 `generate_release_notes: true` 起草，**必须人工复核**：
  它按 PR/commit 生成，不会替你写「已知问题」与「未验证的部分」。
- tag 推上去之前先确认版本号已按 §1 改好。

**CI（非发布）**：`.github/workflows/ci.yml` 在 `main` 的 push 与 PR 上跑
`.\gradlew.bat --no-daemon --stacktrace check`，并总是上传测试报告。它同样不跑 `integrationTest`，
理由见该文件头部注释。

## 3. 打包

### 3.0 快速分发：单 jar + 单 exe（`dist`）——**推荐给最终用户**

一条命令产出两个文件到一个独立目录：

```powershell
.\gradlew.bat dist
```

产物（`D:\mcxz\dist\`，已在 `.gitignore` 里）：

| 文件 | 大小（实测） | 说明 |
|---|---|---|
| `dist/mcxz.jar` | ≈11.9 MB（实测 11 934 574 B） | **可执行 fat jar**，内含 MCXZ 全部类 + Jackson + JavaFX（win 分类器）+ `messages*.properties` + `mcxz.css`；`java -jar mcxz.jar` 直接启动 GUI |
| `dist/MCXZ.exe` | ≈11.9 MB（实测 11 944 960 B） | 原生 Windows 启动器，**已把 `mcxz.jar` 作为资源内嵌**，单文件即可运行 |

> 字节数每次构建会差几十字节：fat jar 里的 `META-INF/MANIFEST.MF` 与条目时间戳不同。上表是某次实测值，判断产物是否正常请用「> 11 MB 且 `java -jar` 能起 GUI」而不是逐字节比对。

`dist` 依赖两个子任务：`fatJar`（打 fat jar）与 `windowsLauncher`（用 .NET Framework 自带的
`csc.exe` 编译 C# 启动器，源码在 [`packaging/windows/McxzLauncher.cs`](../packaging/windows/McxzLauncher.cs)）。
非 Windows 上 `windowsLauncher` 与 `MCXZ.exe` 会被跳过并打印说明，只产出 `mcxz.jar`。

**设计取舍（写下来是为了让后来者不必重新推一遍）**

- **exe 内嵌 jar，而不是让用户并排放两个文件。** 首次启动时把内嵌 jar 解压到一个缓存目录再复用：
  `<stamp> = 资源字节数 + exe 的最后写入时间`，换 exe 必然得到新目录，**绝不复用写了一半的 jar**。
- **缓存目录有三级回退**：①`%LOCALAPPDATA%\MCXZ\app` ②`%TEMP%\MCXZ\app` ③`<exe 所在目录>\MCXZ-data`。
  理由：首选位置是用户配置目录，但受锁的机器存在，**启动失败前必须试过所有可行位置**。
- **exe 旁边若已有 `mcxz.jar`，磁盘上的那份优先于内嵌的。** 这样换重建的 jar 不必重编 exe。
- **exe 不含 Java 运行时。** 把 jlink 运行时压进 exe 会让体积翻数倍，而且覆盖不了游戏本身需要的 JVM。
  Java 查找顺序：①`<exe 目录>\runtime\bin` ②`%JAVA_HOME%\bin` ③`PATH` 各目录。
  找不到时弹对话框给出**具体到路径**的说明（无声失败是最差答案）。
- **退出码非 0 才弹错误框**，正常关窗静默退出。

**实测验证（2026-10-24，本机）**

| 场景 | 结果 |
|---|---|
| `java -jar dist/mcxz.jar` | ✅ GUI 起来（`MainWindowTitle = MCXZ — Minecraft 安装器`） |
| 只有 `MCXZ.exe` 的目录里运行 | ✅ 回退到 `%TEMP%\MCXZ\app\<jar-bytes>-<ticks>\mcxz.jar` 并拉起 GUI |
| exe 旁边放一个**故意损坏**的 `mcxz.jar` | ✅ 退出码 1、无 GUI → 证明磁盘 jar 优先级生效 |

**已知限制**：`MCXZ.exe` **只适用于 Windows**（用 `csc.exe` 编译的原生启动器）。Linux/macOS 用户
目前只能用 `java -jar mcxz.jar`，需要自备 JDK 21。要交叉平台单文件安装包，仍需 §3.2 的 jpackage 路线。

### 3.1 jpackage 路线（仍未验证）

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
错误: 目标目录 <java.io.tmpdir>/dsh-.../mcxz-jpkg 不可写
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
| **Windows** | Windows + JDK 21（含 `jpackage`） | `app-image` → 用 `jpackage --type exe`（WiX 3.x）或 `--type msi` | `MCXZ-<ver>-windows-x64.exe` / `.msi` | 首发目标；**已有 `dist` 单文件方案可先用**（§3.0） |
| **Linux** | 对应发行版 + `fakeroot` + `dpkg-deb`（deb）/ `rpm-build`（rpm） | `jpackage --type deb` / `--type rpm` | `mcxz_<ver>_amd64.deb` / `mcxz-<ver>-1.x86_64.rpm` | 首发目标（较易） |
| **macOS** | macOS + Xcode CLT（含 `codesign`） | `jpackage --type dmg`；分发前需签名与公证 | `MCXZ-<ver>.dmg` | 首版可先只发 `app-image` zip |

**平台验证状态**（来自 `docs/DEVELOPMENT_SETUP.md` §7，实测过的事实）：

| 平台 | 构建 | 测试 | GUI 启动 | 打包 |
|---|---|---|---|---|
| Windows | ✅ 已验证 | ✅ 37 suite / 418 tests | ✅ 已验证 | ✅ `dist`（fat jar + exe）已验证；⚪ jpackage 未验证（§3.1） |
| Linux | ⬜ 未验证 | ⬜ 未验证 | ⬜ 未验证 | ⬜ 未验证 |
| macOS | ⬜ 未验证 | ⬜ 未验证 | ⬜ 未验证 | ⬜ 未验证 |

**未验证不等于不支持**，但发布说明里不得写「支持 Linux/macOS」，只能写「未验证」。

### 3.4 建议的执行顺序

```powershell
# 1. 干净构建
.\gradlew.bat clean check build

# 2. 生成可分发的单文件产物（推荐路径，已验证）
.\gradlew.bat dist
#    → dist\mcxz.jar（跨平台，需 JDK 21）
#    → dist\MCXZ.exe（Windows 单文件，内嵌 jar）

# 3. 人工冒烟：把 dist\MCXZ.exe 单独拷到空目录跑起来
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
| `jpackageImage` 的 `--main-jar` 路径缺陷 | ✅ 已修好（不再报「找不到主 JAR」）；当前阻塞是**沙箱权限**，见 §3.1 |
| 单文件分发形态 | ✅ 已定并实测：`gradlew dist` 产出 `mcxz.jar` + `MCXZ.exe`（exe 内嵌 jar），见 §3.0 |
| `MCXZ.exe` 的 Linux / macOS 对应物 | ⚪ 未做（当前只有 Windows 原生启动器；其他平台暂用 `java -jar`） |
| exe 是否需要代码签名（SmartScreen 可能拦截未签名 exe） | 待确认（负责人：lead） |
| 预发布版本（`-rc.N`）是否要体现在产物文件名里 | 待确认（负责人：lead） |
| Windows 安装包用 `exe`（WiX）还是 `msi`，以及是否需要代码签名证书 | 待确认（负责人：lead） |
| macOS 是否具备签名与公证条件（Apple Developer 账号） | 待确认（负责人：lead） |
| Linux 首发目标发行版（deb 优先还是 rpm 优先） | 待确认（负责人：lead） |
| 发布渠道（GitHub Releases？是否有其他镜像） | **GitHub Releases（`bingeric/mcxz`）**，由 `.github/workflows/release.yml` 发布；是否需要其他镜像仍待确认（负责人：lead） |
| GitHub Actions 的两条 workflow 是否真的能跑通 | ⚪ **未验证**：本机无网络，只做了本地静态校验与内嵌脚本试跑（详见 §2.5） |
| `-src.zip` 源码包是否也交给 workflow 生成 | ⚪ 未做：当前需人工附上（GPL §6 义务，见 §6） |
| 项目版权持有人与年份（`LICENSE` 无版权行，影响 §5 与 GPL §5(a)） | 待确认（负责人：lead） |
