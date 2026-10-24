# 环境搭建指南（DEVELOPMENT_SETUP）

从**干净环境**到能构建、能运行、能测试的完整步骤。

## 1. 前置检查

```powershell
java -version
```

必须显示 **21.x**。本项目基线为 JDK 21 LTS。

```
openjdk version "21.0.11" 2026-04-21 LTS
OpenJDK Runtime Environment (Zulu21.50+19-CA)
```

若为 17 或 8，先安装 JDK 21（推荐 Eclipse Temurin / Azul Zulu）。

> **本项目已验证的环境**：Windows 11 · Azul Zulu 21.0.11 · Git 2.55。
> Linux / macOS 未在本机验证，见 §7。

## 2. 本项目已验证的 Java 路径（Windows 参考）

本机实测可用的 JDK 位于：

```
C:\Program Files\Zulu\zulu-21
```

若 `JAVA_HOME` 未设置（本机默认即未设置），Gradle 会使用 `PATH` 上的 `java`。
可用如下命令临时指定：

```powershell
$env:JAVA_HOME = 'C:\Program Files\Zulu\zulu-21'
```

## 3. 获取代码

```powershell
git clone <仓库地址> mcxz
cd mcxz
```

## 4. Gradle Wrapper

仓库自带 Wrapper，**不需要预装 Gradle**。

```powershell
.\gradlew.bat --version
```

首次运行会自动下载 Gradle 发行版（约 137 MB）与依赖，耗时取决于网络。

> **本机网络提示**：本仓库的开发环境实测 `services.gradle.org`、
> Maven Central、Gradle Plugin Portal 均可直连（1–8 秒）。若你处于受限网络，
> 见 §8 的离线/镜像排查。

## 5. 构建与测试

```powershell
.\gradlew.bat build       # 构建（含测试）
.\gradlew.bat test        # 仅单元测试（36 suite / 412 tests，离线可跑）
.\gradlew.bat check       # 全部检查（test + 校验）
.\gradlew.bat run         # 启动 GUI
.\gradlew.bat dist        # 产出 dist\mcxz.jar + dist\MCXZ.exe
```

`run` 来自 `application` 插件；`dist` 是本仓库自定义的任务（见 `build.gradle.kts`），
产物说明见 [`RELEASING.md`](RELEASING.md) §3.0。

## 6. IDE（可选）

### IntelliJ IDEA

1. `File → Open` 选择仓库根目录（含 `settings.gradle.kts`）
2. 选择 "Open as Project"，使用 Gradle Wrapper
3. Project SDK 设为 JDK 21
4. 运行配置：使用 Gradle 任务 `run`

### VS Code

安装 "Extension Pack for Java" + "Gradle for Java"，打开仓库根目录。

## 7. 平台验证状态

| 平台 | 构建 | 测试 | GUI 启动 |
|---|---|---|---|
| Windows | ✅ 已验证 | ✅ 已验证 | ✅ 已验证 |
| Linux | ⬜ 未验证 | ⬜ 未验证 | ⬜ 未验证 |
| macOS | ⬜ 未验证 | ⬜ 未验证 | ⬜ 未验证 |

**未验证不等于不支持。** JavaFX/Gradle 均为跨平台组件，但本项目尚未在 Linux/macOS
上实跑；在补上实测数据前，不要宣称这两平台"已验证"。

## 8. 排错

### `gradlew` 下载失败

校验代理设置或改用可访问的 Gradle 分发镜像：

```powershell
$env:GRADLE_OPTS = "-Dhttps.proxyHost=... -Dhttps.proxyPort=..."
```

也可以手动下载 `gradle-8.14.3-bin.zip` 放到
`%USERPROFILE%\.gradle\wrapper\dists\<hash>\`。

### `JAVA_HOME is not set`

```powershell
$env:JAVA_HOME = 'C:\Program Files\Zulu\zulu-21'
```

### `Unsupported class file major version`

Gradle 或 JavaFX 用了旧 JDK。确认 `java -version` 与 IDE SDK 都是 21。

### JavaFX 运行时 "Graphics Device initialization failed"

无头环境常见。CI 中不要运行 GUI 任务；本项目的 CI 只跑 `test`。

### 网络：Fabric / NeoForge 元数据超时

本机实测 `meta.fabricmc.net` 抖动严重（可达 138 秒），`maven.neoforged.net`
不可达。**默认测试不访问网络**；真实安装验证请参考
[`docs/SOURCES_AND_MIRRORS.md`](SOURCES_AND_MIRRORS.md) 的镜像优先级。

## 9. 本机实测记录（建立本仓库时的环境）

| 项目 | 实测值 |
|---|---|
| OS | Windows（`rog-strix-g16`） |
| JDK | `C:\Program Files\Zulu\zulu-21`，`javac 21.0.11` |
| Git | 2.55.0.windows.4 |
| 预装 Gradle | 无 |
| 磁盘 | C: 121 GB / D: 180 GB 空闲 |
| 工作目录 | `D:\mcxz` |

> 说明：Windows PowerShell 5.1 下 `Invoke-WebRequest` 与 `curl.exe` 会因
> `SEC_E_NO_CREDENTIALS` 失败，这是**本机环境问题**，不是项目问题。
> 需要网络探测时改用 Java（`java.net.http`）。
