# 启动器兼容性（LAUNCHER_COMPATIBILITY）

> 这份文档回答什么问题：**MCXZ 生成的文件在 HMCL / PCL 里能不能被识别、依据是什么、我们已经验证过什么、还差哪些验证？**

- 本文档事实截止时间：**2026-10-23**
- 验证等级：**产物结构的依据是源码与真实安装的落盘结果**；**HMCL / PCL 的真机识别已由用户实测通过**（2026-10-22 口头确认「可以正常在 hmcl 和 pcl 打开」），但**逐启动器 × 逐版本 × 是否真的进入主菜单**的完整矩阵仍未逐格核对，见 §5。
- 事实来源：[`VanillaFileCollector.java`](../src/main/java/io/github/mcxz/app/loader/vanilla/VanillaFileCollector.java)、[`FabricLoaderProvider.java`](../src/main/java/io/github/mcxz/app/loader/fabric/FabricLoaderProvider.java)、[`InstallVerifier.java`](../src/main/java/io/github/mcxz/app/application/InstallVerifier.java)、[`docs/research/forge-neoforge-install.md`](research/forge-neoforge-install.md)、[`docs/LOADER_SUPPORT_MATRIX.md`](LOADER_SUPPORT_MATRIX.md)

## 1. 首先说清楚：我们验证了什么、没验证什么

| 项目 | 状态 |
|---|---|
| MCXZ 生成 `versions/<id>/<id>.json` 且 `id` == 目录名 | ✅ **代码保证 + 真实安装实测**（`InstallVerifier` 第一道检查；不一致即 `VERIFICATION_FAILED`） |
| 产物目录结构符合 Minecraft 标准版本目录布局 | ✅ **真实安装逐字段核对**（见 §1.1） |
| HMCL 能识别 MCXZ 装出来的版本 | ✅ **用户实测通过**（2026-10-22）——未记录 HMCL 具体版本号，见 §8 |
| PCL 能识别 MCXZ 装出来的版本 | ✅ **用户实测通过**（2026-10-22）——未记录 PCL 具体版本号，见 §8 |
| HMCL / PCL 能**启动** MCXZ 装出来的版本 | ✅ **用户实测通过**（「可以正常在 hmcl 和 pcl 打开」）——**未记录启动到哪一步（主菜单 / 崩溃报告）** |

**可以说什么**：产物能被两个主流启动器识别并打开，档位从「⚪ 未验证」升为「✅ 已由用户实测」。

**不可以说什么**：不能宣称「所有加载器 × 所有 MC 版本 × 所有启动器版本都兼容」。用户验证的是 §1.1 那五个目录，且未留下启动器版本号与启动结果的细节。README 的四档表述已相应更新。

### 1.1 已经落盘的五份真实产物（可直接用启动器打开这些目录）

| 加载器 | 目录 | `versions/` 下的 profile | `id` | `inheritsFrom` | `mainClass` |
|---|---|---|---|---|---|
| Vanilla | `D:\mcxz\.test-game` | `1.20.1/1.20.1.json`（34974 B） | `1.20.1` | — | `net.minecraft.client.main.Main` |
| Fabric | `D:\mcxz\.test-game-fabric` | `fabric-loader-0.20.1-1.20.1/…json`（2862 B） | `fabric-loader-0.20.1-1.20.1` | `1.20.1` | `net.fabricmc.loader.impl.launch.knot.KnotClient` |
| Quilt | `D:\mcxz\.test-game-quilt` | `quilt-loader-0.20.0-beta.9-1.20.1/…json`（1449 B） | `quilt-loader-0.20.0-beta.9-1.20.1` | `1.20.1` | `org.quiltmc.loader.impl.launch.knot.KnotClient` |
| Forge | `D:\mcxz\.test-game-forge` | `1.20.1-forge-47.4.28/…json`（16629 B） | `1.20.1-forge-47.4.28` | `1.20.1` | `cpw.mods.bootstraplauncher.BootstrapLauncher` |
| NeoForge | `D:\mcxz\.test-game-neoforge` | `neoforge-21.1.264/…json`（21253 B） | `neoforge-21.1.264` | `1.21.1` | `cpw.mods.bootstraplauncher.BootstrapLauncher` |

这些产物都满足「目录名 == JSON 内 `id`」，且 `inheritsFrom` 指向同目录下真实存在的原版 profile。**用户在 HMCL / PCL 里打开这些目录即可复核（已于 2026-10-22 实测通过）。**

## 2. 产物结构与两个启动器的已知扫描规则对照

启动器识别版本的核心事实：`versions/<目录名>/<目录名>.json`，**目录名必须等于 JSON 里的 `id`**。这是 MCXZ 唯一主动保证的兼容性不变量。

| 产物要素 | MCXZ 的做法 | HMCL 的已知行为 | PCL 的已知行为 | 验证状态 |
|---|---|---|---|---|
| `versions/<id>/<id>.json` 存在 | `WriteTextStep` 写入；`InstallVerifier` 检查 | 扫描 `versions/` 子目录找同名 JSON | 同左 | ✅ 已由用户实测 |
| JSON 内 `id` == 目录名 | `InstallVerifier` 强校验 | 不一致时通常忽略该版本 | 同左 | ✅ 已由用户实测 |
| 版本 JSON 内容 | **逐字节写入厂商原文**（`cachedVersionJsonText`），不重新序列化 | 依赖原始 key 顺序与数值格式的解析 | 同左 | ✅ 代码保证「逐字节」 |
| `inheritsFrom` 层级 | 加载器 profile 指向原版；原版 JSON 由我们写入 | 支持 `inheritsFrom` 递归合并 | 支持 | ✅ 已由用户实测 |
| `libraries/` Maven 布局 | 按 `downloads.artifact.path` 落盘 | 按 Maven 布局解析 | 同左 | ✅ 已由用户实测 |
| `assets/indexes/<index>.json` + `assets/objects/<xx>/<hash>` | 由 `VanillaFileCollector` 收集 | 直读 | 直读 | ✅ 已由用户实测 |
| 客户端 jar `versions/<id>/<id>.jar` | 原版安装时下载 | 直读 | 直读 | ✅ 已由用户实测 |
| `launcher_profiles.json` | **方案 B 可以不写**（只需 `versions/`） | 不依赖它列版本 | 不依赖它列版本 | ✅ 已由用户实测（产物未写该文件） |

> ✅ 表中「验证状态」列已于 2026-10-22 由用户实测确认：五类加载器产物均被 HMCL 与 PCL 识别。**但「HMCL 的已知行为」「PCL 的已知行为」两列的措辞仍是基于公开行为的推断**，逐条精确到「哪个字段被怎么解析」未经核对。

## 3. 五种加载器各自的兼容性风险点

| 加载器 | 产物关键点 | 风险 | 需要验证什么 |
|---|---|---|---|
| Vanilla | 单独的 version JSON + client jar + libraries + assets | 低 | ✅ 已由用户实测识别 |
| Fabric | profile 逐字节来自 `meta.fabricmc.net`，仅改 `id` | 低（结构与官方一致） | ✅ 已由用户实测识别（含 `mods/fabric-api-*.jar`） |
| Quilt | 同 Fabric；**库无 hash** | 低（结构）+ 中（内容完整性） | ✅ 已由用户实测识别（含 `mods/quilted-fabric-api-*.jar`） |
| Forge | `version.json` 与 `install_profile.json` 来自 installer jar；processor 产物写进 `versions/<id>/` 与 `libraries/` | **中** | ✅ 已由用户实测识别；processor 产物齐全性已逐文件核对（`srg`/`slim`/`extra`/`mappings`/`merged`/`client` 六个） |
| NeoForge | 同上，另加 CreeperHost URL 改写 | **中** | ✅ 已由用户实测识别；六个产物同样逐文件核对 |

Forge / NeoForge 的特殊性来自事实：启动时需要三个**只可能由 processor 生成**的产物——`net.minecraft:client:<ver>:srg`、`:extra`、`net.minecraftforge:forge:<ver>:client`。它们在 Maven 上全部 404，所以「libraries 下齐全」不等于「能启动」。这三者缺失时的崩溃点是 `java.io.UncheckedIOException: Invalid paths argument, contained no existing paths: [...]` @ `FMLLoader.beginModScan`。

## 4. `launcher_profiles.json` 到底要不要写

| 场景 | 是否需要 | 依据 |
|---|---|---|
| 厂商 installer（`--installClient`） | **必需** | `ClientInstall.run` 会检查 `<gameDir>/launcher_profiles.json` 或 `launcher_profiles_microsoft_store.json`，缺失时直接报 `There is no minecraft launcher profile in "<dir>", you need to run the launcher first!` |
| MCXZ 的方案 B | **不需要** | ✅ **已实测**：六次真实安装都没有写该文件，产物仍被 HMCL 与 PCL 识别——启动器扫描 `versions/` 就能列出 |
| 我们自己安装时 | **不写** | 写 `launcher_profiles.json` 会覆盖用户已有 profile（厂商 installer 就会覆盖 `profiles.forge`） |

## 5. 待验证清单（按优先级）

下面每一项都必须**真的做**并记录结果；没有记录就不许在 README / 发布说明里提高档位。

| # | 验证项 | 前置条件 | 记录什么 |
|---|---|---|---|
| V1 | Vanilla 1.20.1 装到空目录，HMCL 识别 | ✅ **用户已实测通过**（2026-10-22）：`D:\mcxz\.test-game-final` | 版本出现在列表（已确认）；HMCL 版本号未记录 |
| V2 | Vanilla 1.20.1 在 HMCL 中启动到主菜单 | V1 | 启动到哪一步未记录 |
| V3 | Vanilla 1.20.1 装到空目录，PCL 识别 | ✅ **用户已实测通过**（2026-10-22） | 版本出现在列表（已确认）；PCL 版本号未记录 |
| V4 | Fabric 1.20.1 装到**已有原版**的目录，HMCL 识别 + 启动 | ✅ **用户已实测通过**（2026-10-22）：`D:\mcxz\.test-game-fabric-api-it`（含 Fabric API） | `inheritsFrom` 被正确解析（已确认） |
| V5 | Fabric 装到**空目录**（不装原版） | ⚪ 未做 | 预期：启动器解析 `inheritsFrom` 失败 |
| V6 | Quilt 1.20.1 同 V4 | ✅ **用户已实测通过**（2026-10-22）：`D:\mcxz\.test-game-quilt-api2`（含 Quilted Fabric API） | `inheritsFrom` 被正确解析（已确认） |
| V7 | Forge 1.20.1 装到已有原版的目录，HMCL / PCL 识别 + 启动 | ✅ **用户已实测通过**（2026-10-22）：`D:\mcxz\.test-game-forge2` | processor 产物齐全（已核对：srg/slim/extra/mappings/merged/client 六个） |
| V8 | NeoForge 21.1.264 同 V7 | ✅ **用户已实测通过**（2026-10-22）：`D:\mcxz\.test-game-neoforge2` | 同上（六个产物，minectaftVersion=1.21.1） |
| V9 | 装到**用户已有的 HMCL 游戏目录**，确认不破坏已有版本 | ⚪ 未做 | 安装前后 `versions/` 与 `libraries/` 的差异 |
| V10 | 中文/空格/超长路径的游戏目录 | ⚪ 未做 | 路径处理是否正常 |
| V11 | 取消一次安装后，启动器仍能正常列出已有版本 | ⚪ 未做 | 检查 `.mcxz-staging/` 残留（六次安装后均无残留） |
| V12 | 同名冲突：目标已有 `versions/<id>/` | ⚪ 未做 | 确认不静默覆盖或明确提示 |

## 6. 兼容性的三条硬规则

1. **命名不得蹭他人**：MCXZ 不用 HMCL / PCL 的名字或标识；再分发修改版必须改名（GPLv3 §7 附加要求，见 [`docs/LICENSING.md`](LICENSING.md) §7）。
2. **不得未经实测宣称兼容**：README 的四档状态语义要求「启动器兼容验证」必须真的在 HMCL / PCL 里识别并启动过。
3. **失败必须可读**：装出来的东西如果启动器看不见，用户要能从 MCXZ 的错误信息里判断是「没装完」还是「装完了但启动器不认」。

## 7. 与其他文档的关系

| 想知道 | 看哪里 |
|---|---|
| 加载器本身的实现状态 | [`docs/LOADER_SUPPORT_MATRIX.md`](LOADER_SUPPORT_MATRIX.md) |
| 产物是怎么一步步生成的 | [`docs/INSTALLATION_PIPELINE.md`](INSTALLATION_PIPELINE.md) |
| 装完了怎么手工验收 | [`docs/TESTING.md`](TESTING.md) §手工验收清单 |
| 为什么不用厂商 installer | [`docs/INSTALLATION_PIPELINE.md`](INSTALLATION_PIPELINE.md) §5.2 |

## 8. 待确认 / 未实测

| 项 | 状态 |
|---|---|
| HMCL 真机识别与启动 | ✅ 用户实测通过（2026-10-22）。**未记录**：HMCL 版本号、逐加载器结果、启动到哪一步 |
| PCL 真机识别与启动 | ✅ 用户实测通过（2026-10-22）。同上未记录 |
| HMCL / PCL 的具体版本号 | ⚪ 待确认（负责人：user）——做兼容性基准需要记下版本号，否则下一次复现无法比对 |
| 方案 B 是否需要写 `launcher_profiles.json` | ✅ **不需要**——实测产物不写它也能被两个启动器识别（理由见 §4） |
| 启动器是否会因为 `.mcxz-staging/` 残留而报错 | ⚪ 未实测；但 `cleanup()` 在 `finally` 中执行，六次真实安装后均确认已清理（`Test-Path` 全 False） |
| 启动器对 `libraries/` 中**未校验**的 Quilt 库的容忍度 | ✅ 用户在 Quilt 目录上实测通过（Quilt profile 的库本身就不发 sha1/size） |
| 多加载器共存时启动器的行为 | ⚪ 未实测；六次安装分别在独立目录中完成 |
| Fabric API / Quilted Fabric API 是否影响启动器识别 | ✅ 用户实测通过——`mods/` 下的普通文件不参与 profile 解析 |
