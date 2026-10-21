# 第三方组件与许可证声明（THIRD_PARTY_NOTICES）

> 这份文档回答什么问题：**MCXZ 的分发产物里到底包含哪些第三方组件、各自的许可证是什么、分发时我必须随附哪些声明？**

- 对应项目版本：`0.1.0-SNAPSHOT`（`build.gradle.kts` 声明）
- 最后核对日期：2026-10-21
- 项目自身许可证：**GPL-3.0-only**，全文见 [`LICENSE`](LICENSE)，政策见 [`docs/LICENSING.md`](docs/LICENSING.md)
- 第三方**源代码**复用情况不在此表，见 [`docs/THIRD_PARTY_CODE.md`](docs/THIRD_PARTY_CODE.md)

本文件只登记**第三方**组件。MCXZ 自身代码不在此列，其许可由 `LICENSE` 规定。
依赖发生变化时必须同步更新本文件（触发条件见 §7）。

## 1. 运行期依赖（会进入分发产物）

以下清单由 `.\gradlew.bat --offline dependencies --configuration runtimeClasspath`
实测解析得出（2026-10-21），并与 `installDist` 产物目录 `build/install/mcxz/lib/`
逐项交叉核对。

| 组件 | 版本 | 许可证 | 用途 | 是否修改 |
|---|---|---|---|---|
| `com.fasterxml.jackson.core:jackson-databind` | 2.18.2 | Apache-2.0 | 解析 Minecraft 版本清单、版本 JSON、加载器元数据 | 否 |
| `com.fasterxml.jackson.core:jackson-core` | 2.18.2 | Apache-2.0 | Jackson 流式解析底层（传递依赖） | 否 |
| `com.fasterxml.jackson.core:jackson-annotations` | 2.18.2 | Apache-2.0 | Jackson 注解（传递依赖） | 否 |
| `org.openjfx:javafx-base` | 21.0.6 | GPL-2.0 WITH Classpath-exception-2.0 | JavaFX 属性、集合、事件 API | 否 |
| `org.openjfx:javafx-graphics` | 21.0.6 | GPL-2.0 WITH Classpath-exception-2.0 | 场景图、渲染、窗口、字体；含平台原生库（`.dll`/`.so`/`.dylib`） | 否 |
| `org.openjfx:javafx-controls` | 21.0.6 | GPL-2.0 WITH Classpath-exception-2.0 | Button / ListView / ProgressBar 等控件 | 否 |
| Azul Zulu OpenJDK（jpackage 运行时镜像） | 21.0.11（`Zulu21.50+19-CA`） | GPL-2.0 WITH Classpath-exception-2.0 | 应用自带的 JRE，见 §6 | 否 |

许可证原文的获取位置：

| 组件 | 许可证原文位置 |
|---|---|
| Jackson | 每个 jar 内自带 `META-INF/LICENSE` 与 `META-INF/NOTICE`（实测两个文件均存在）；上游 <https://github.com/FasterXML/jackson> |
| JavaFX | <https://openjdk.org/legal/gplv2+ce.html>；`org.openjfx:javafx` 父 POM 中许可证名为 `GPLv2+CE`，注释为 "GNU General Public License version 2 with the Classpath Exception" |
| Zulu JDK | <https://openjdk.org/legal/gplv2+ce.html>；Azul 发行说明见 <https://www.azul.com/products/core/> |

<!-- 许可证名称统一用 SPDX 写法；"WITH Classpath-exception-2.0" 是 GPLv2 的附加例外，
     不改变 GPLv2 本身，也不构成额外限制。 -->

> **实测提醒（打包相关）**：Maven Central 上 `org.openjfx:javafx-base|graphics|controls`
> 会同时解析出两个 jar —— 无 classifier 的「空壳 jar」（实测仅含
> `META-INF/MANIFEST.MF`，2 个条目）与带 `-win` classifier 的「真实 jar」
> （实测 694 / 3343 / 1538 个条目）。两者都会被 `installDist` 复制到
> `build/install/mcxz/lib/`。是否在打包前剔除非本平台空壳 jar → **待确认（负责人：lead）**，
> 涉及 `build.gradle.kts`。

## 2. 构建期与测试期依赖（不进入分发产物）

| 组件 | 版本 | 许可证 | 用途 | 是否修改 |
|---|---|---|---|---|
| Gradle（Wrapper 发行版） | 8.14.3 | Apache-2.0 | 构建工具，见 `gradle/wrapper/gradle-wrapper.properties` | 否 |
| `gradle/wrapper/gradle-wrapper.jar` | 随 8.14.3 | Apache-2.0 | 仓库内自带的 Wrapper 引导 jar（**随源码**分发，不进产物） | 否 |
| `org.junit:junit-bom` | 5.11.4 | EPL-2.0 | 统一 JUnit 5 组件版本（BOM，本身无代码） | 否 |
| `org.junit.jupiter:junit-jupiter` | 5.11.4（精确坐标见 §8） | EPL-2.0 | 单元测试框架 | 否 |
| `org.junit.platform:junit-platform-launcher` | 1.11.4（精确坐标见 §8） | EPL-2.0 | 供 Gradle 启动 JUnit Platform | 否 |

## 3. 构建期依赖与运行期依赖的区别

这条区分决定了「哪些许可证义务会跟随产物走」，所以必须写清楚。

判据（三条全部满足才算运行期依赖，才会产生分发义务）：

| 判据 | 检查方法 |
|---|---|
| 出现在 `runtimeClasspath` 中 | `.\gradlew.bat dependencies --configuration runtimeClasspath` |
| 被复制进 `installDist` 产物目录 | 列出 `build/install/mcxz/lib/*.jar` |
| 被 jpackage 打进 app-image | 列出 `build/jpackage/MCXZ/app/` 下的 jar 与 `runtime/` |

结论：

- **运行期依赖**（§1）：随产物分发，因此必须满足 GPL-3.0-only 兼容性，并随附许可证与声明。
- **构建期/测试期依赖**（§2）：不随产物分发，**不产生分发义务**；但仍需记录，因为
  （a）它们决定构建可复现性；（b）许可证若与 GPL 不兼容，也必须在仓库内使用合法。
- `EPL-2.0`（JUnit）与 GPL-3.0 的组合被 FSF 视为**不兼容**。当前 JUnit 只出现在
  `testImplementation` / `testRuntimeOnly`，不随产物分发，因此可以接受；
  **一旦有人把 JUnit 或任何 EPL-2.0 组件改成 `implementation`，必须立刻停下并上报 Lead。**
- `GPL-2.0 WITH Classpath-exception-2.0`（JavaFX、JDK）与 GPL-3.0-only 兼容：Classpath
  例外允许把该库与更大程序一起分发，不要求更大程序也改用 GPLv2。

## 4. 二进制分发时必须随附的内容

分发任何 jpackage 产物（app-image、未来的 exe/msi/deb/rpm/dmg）之前，逐项确认：

- [ ] `LICENSE`（GPL-3.0 全文，674 行）随产物或发布页提供
- [ ] 本文件 `THIRD_PARTY_NOTICES.md` 随产物或发布页提供
- [ ] Jackson 的 `META-INF/LICENSE` 与 `META-INF/NOTICE` **原样保留**在 jar 内（Apache-2.0 §4(d)）
- [ ] JavaFX / JDK 的 `GPLv2+CE` 全文可获取（位置 → §8 待确认）
- [ ] 可获取**对应源码**（GPL-3.0 §6），做法见 [`docs/RELEASING.md`](docs/RELEASING.md)
- [ ] 产物名称与 HMCL / PCL 明确区分（见 [`docs/LICENSING.md`](docs/LICENSING.md) §7）

## 5. 明确不包含的内容

- **不含任何 Minecraft 游戏文件、资源或代码。** MCXZ 只下载 Mojang 公开发布的元数据与文件，
  且这些内容在用户自己的游戏目录中落地，不进入 MCXZ 的产物。
- **不含 HMCL、PCL、Prism Launcher 的源代码。** 首版为原创实现，见
  [`docs/THIRD_PARTY_CODE.md`](docs/THIRD_PARTY_CODE.md)。
- **不含任何第三方图标、字体或图片资源。** 当前 `src/main/resources` 尚未创建
  （`processResources` 实测为 `NO-SOURCE`）。
- 不含任何账号、令牌、遥测组件。

## 6. jpackage 产物内含的 JDK

`jpackage --type app-image` 会把 Java 运行时镜像**完整复制**进产物
（`build/jpackage/MCXZ/runtime/`），因此产物自带 JRE，用户无需安装 Java。

| 项 | 值 |
|---|---|
| 内置运行时 | Azul Zulu OpenJDK 21.0.11（`Zulu21.50+19-CA`），来自构建机 `java.home` |
| 运行时来源 | `build.gradle.kts` 的 `jpackageImage` 任务使用 `${System.getProperty("java.home")}/bin/jpackage`，因此**构建用哪个 JDK，产物就内置哪个 JRE** |
| 许可证 | GPL-2.0 WITH Classpath-exception-2.0 |
| 是否修改 | 否（原样复制，未裁剪、未修改模块） |
| 后果 | 产物体积显著增大；每个平台必须用该平台的 JDK 构建，不能交叉打包 |
| 待确认 | `GPLv2+CE` 全文在产物内的放置位置 → §8 |

## 7. 何时必须更新本文件

任一条成立就必须更新，且必须与引发变动的改动**同一提交**：

| 触发条件 | 需要做什么 |
|---|---|
| 新增任何 `implementation` / `runtimeOnly` 依赖 | 新增行到 §1，含版本、许可证、用途、是否修改 |
| 新增任何 `testImplementation` / 构建插件依赖 | 新增行到 §2 |
| 升级/降级依赖版本 | 更新对应行的版本号，并复核许可证是否变化 |
| 给依赖打补丁、改包名、改源码 | 「是否修改」改为「是」，并写明修改内容与文件 |
| 更换 JDK 发行版（如 Zulu → Temurin） | 更新 §6 与 §1 的 JDK 行 |
| 引入第三方图标/字体/资源 | 新增 §5 之外的行并给出许可证 |
| 引入第三方源代码 | 先登记 [`docs/THIRD_PARTY_CODE.md`](docs/THIRD_PARTY_CODE.md)，再更新本文件 |

## 8. 待确认事项

| 项 | 状态 |
|---|---|
| JUnit 精确坐标：离线缓存中只有 `junit-bom:5.10.2`，而构建声明为 5.11.4，实测 `testRuntimeClasspath` 中 `junit-bom:5.11.4`、`junit-jupiter`、`junit-platform-launcher` 均解析为 `FAILED` | 待确认（负责人：lead）——联网后以 `.\gradlew.bat dependencies --configuration testRuntimeClasspath` 为准 |
| JavaFX 无 classifier 空壳 jar 是否从产物中剔除 | 待确认（负责人：lead） |
| `GPLv2+CE` 全文在 app-image 中的放置位置（`runtime/legal/` 已有副本？还是需要每个 release 单独提供？） | 待确认（负责人：lead） |
| 项目版权持有人与年份（`LICENSE` 中无版权行） | 待确认（负责人：lead）——影响 §4 与 GPL-3.0 §5(a) 的声明要求 |

## 9. 商标与免责

Minecraft 是 Mojang Studios 的商标。MCXZ 是独立第三方工具，与 Mojang、Microsoft、
Azul、Fabric、Quilt、Forge、NeoForge 项目组均无隶属关系，不使用其名称或标识作为
产品标识。本文件不构成法律意见；分发前如有疑问，请咨询合格的法律专业人士。
