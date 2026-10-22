# 错误处理与日志（ERROR_HANDLING_AND_LOGGING）

> 这份文档回答什么问题：**MCXZ 的错误分多少类、每类可不可重试、哪些错误该切源哪些该让用户改输入、日志长什么样、哪些内容绝对不能进日志？**

- 本文档事实截止时间：**2026-10-21**
- 验证等级：**源码逐行阅读**（`ErrorType` / `AppError` / `TaskState` / `AppLogger` / `RedactingLogger` / `HttpFetcher` / `FileDownloader` / `DownloadEngine` / `ProcessRunner`）。
- 事实来源：[`ErrorType.java`](../src/main/java/io/github/mcxz/app/domain/ErrorType.java)、[`AppError.java`](../src/main/java/io/github/mcxz/app/domain/AppError.java)、[`TaskState.java`](../src/main/java/io/github/mcxz/app/domain/TaskState.java)、[`AppLogger.java`](../src/main/java/io/github/mcxz/app/logging/AppLogger.java)、[`RedactingLogger.java`](../src/main/java/io/github/mcxz/app/logging/RedactingLogger.java)、[`HttpFetcher.java`](../src/main/java/io/github/mcxz/app/download/HttpFetcher.java)、[`FileDownloader.java`](../src/main/java/io/github/mcxz/app/download/FileDownloader.java)、[`ProcessRunner.java`](../src/main/java/io/github/mcxz/app/runtime/ProcessRunner.java)

## 1. 错误模型：三个字段 + 两个布尔

`AppError` 是 record `(ErrorType type, String message, String detail, Throwable cause)`：

| 字段 | 用途 | 约束 |
|---|---|---|
| `type` | 稳定分类，UI 据此决定「重试 / 换源 / 让用户改输入」 | 新增类型必须同步更新本文档（`ErrorType` 类注释明确要求） |
| `message` | **展示给用户**的一句话 | **绝不能**含 token、绝对用户目录路径、原始服务器响应体 |
| `detail` | 给日志与技术排查用的补充 | 默认 `""`（`null` 会被归一化） |
| `cause` | 原始异常 | `AppError.of(type, message, cause)` 用 `cause.getClass().getSimpleName()` 生成 detail |

两个布尔由 `ErrorType` 携带，不是调用点随便定的：

- `isRetryable()` —— 「相同的重试有没有合理成功概率」
- `isUserActionable()` —— 「用户改一个输入（路径 / 版本 / 源）能不能解决」

## 2. 15 个错误类型全表

| # | `ErrorType` | 可重试 | 用户可解决 | 含义 | 典型出处 |
|---|---|---|---|---|---|
| 1 | `INVALID_TARGET_DIRECTORY` | ❌ | ✅ | 目标目录缺失、不可写、不是目录 | `Installer.execute`（`GameDirectory.open` 失败） |
| 2 | `TARGET_CONFLICT` | ❌ | ✅ | 目标目录已有冲突安装 | 目录预检 |
| 3 | `NETWORK_UNREACHABLE` | ✅ | ❌ | 没有任何可用网络路由 | `HttpFetcher`（`ConnectException` / `IOException`）、`FileDownloader` |
| 4 | `HTTP_ERROR` | ✅ | ❌ | 源返回了非预期状态码 | `HttpFetcher.errorForStatus`、`FileDownloader.statusError` |
| 5 | `TIMEOUT` | ✅ | ❌ | 请求超时 | 连接超时 / 读超时 |
| 6 | `CHECKSUM_MISMATCH` | ✅ | ❌ | 下载文件大小或哈希不符 | `FileDownloader.verify`、`content-length` 预检 |
| 7 | `METADATA_INVALID` | ❌ | ❌ | 元数据（清单 / 版本 JSON / 加载器元数据）无法解析 | `MetadataMapper.MetadataException` |
| 8 | `NOT_FOUND` | ❌ | ✅ | 请求的版本或加载器不存在 | HTTP 404、`MetadataService.fetchFirst` |
| 9 | `INCOMPATIBLE_VERSION` | ❌ | ✅ | 加载器不支持该 MC 版本 | `AppService.plan`（`UnsupportedVersionException`） |
| 10 | `LOADER_INSTALL_FAILED` | ❌ | ❌ | 加载器 installer 非 0 退出或没有产物 | `ProcessRunner.failure`、`Installer.runProcessor` |
| 11 | `JAVA_RUNTIME_UNSUPPORTED` | ❌ | ✅ | 缺少所需 Java 运行时 | `JavaRuntimes.checkInstallerRuntime` |
| 12 | `CANCELLED` | ❌ | ❌ | 用户取消 | 各处的 `AtomicBoolean` 检查 |
| 13 | `LOCAL_IO_ERROR` | ✅ | ✅ | 本地文件读写/移动/删除失败 | `StagingArea.ioError` |
| 14 | `VERIFICATION_FAILED` | ❌ | ❌ | 安装后校验发现结果不完整 | `InstallVerifier`、`DownloadEngine`（产物缺失） |
| 15 | `INTERNAL_ERROR` | ❌ | ❌ | 未预料到的错误，**一律是 bug** | 非法路径、未知 step 类型、无候选 URL |

> `ErrorType` 类注释原话：「New types require a doc update: see `docs/ERROR_HANDLING_AND_LOGGING.md`」。**加一个枚举值就必须改这张表**。

## 3. 重试语义

### 3.1 只有「可重试」类型会原地重试

`DownloadEngine` 的判定（`DownloadEngine.java:352-356`）：

```
if (lastError != null && !lastError.isRetryable()) {
    definitiveFailure = true;   // 换下一个候选源，不再原地重试
    break;
}
```

| 类型 | 同一 URL 重试 | 说明 |
|---|---|---|
| `NETWORK_UNREACHABLE` / `HTTP_ERROR` / `TIMEOUT` / `CHECKSUM_MISMATCH` / `LOCAL_IO_ERROR` | ✅ 最多 3 次 | 源可能只是暂时不稳 |
| `NOT_FOUND` | ❌ | 镜像可能就是不托管这个构件，换源才有意义 |
| `METADATA_INVALID` / `INTERNAL_ERROR` / `VERIFICATION_FAILED` / `LOADER_INSTALL_FAILED` / `CANCELLED` | ❌ | 重试同样的输入没有意义 |

### 3.2 重试预算

| 参数 | 值 |
|---|---|
| 每个 URL 的最大尝试次数 | **3**（`DownloadEngine.MAX_ATTEMPTS`） |
| 退避间隔 | `500ms` → `2s` → `5s`（`RETRY_DELAYS`） |
| 退避期间的取消响应 | 每 **50 ms** 轮询一次 |
| 候选 URL 数 | 关闭镜像：1；开启镜像：镜像数 + 1（官方最后） |

**总尝试上限 = 候选 URL 数 × 3。**

### 3.3 重试与状态机的配合

重试前任务会被切到 `RETRYING`，日志打

```
下载失败，将重试（第 N 次）：<相对路径> — TYPE message | detail
```

切换候选源时打

```
改用备用下载源：<相对路径> — <最后一次错误>
```

## 4. 任务状态机（`TaskState`）

7 个状态，4 个是终态判定的一部分：

| 状态 | 终态 | 允许转到 |
|---|---|---|
| `PENDING` | | `QUEUED` / `RUNNING` / `CANCELLED` |
| `QUEUED` | | `RUNNING` / `CANCELLED` |
| `RUNNING` | | `SUCCEEDED` / `FAILED` / `RETRYING` / `CANCELLED` |
| `RETRYING` | | `QUEUED` / `RUNNING` / `FAILED` / `CANCELLED` |
| `SUCCEEDED` | ✅ | — |
| `FAILED` | ✅ | — |
| `CANCELLED` | ✅ | — |

`canTransitionTo(null)` 与 `canTransitionTo(self)` 恒为 `true`（幂等重放不报错）；**终态到任何状态都是 false**——已取消的任务不会被后续事件「复活」。

`ARCHITECTURE.md` §4.2 的简化图是 `PENDING → QUEUED → RUNNING → {SUCCEEDED|FAILED|CANCELLED}` + `RUNNING ↔ RETRYING`；实际枚举比图多一个 `RETRYING` 的入边（来自 `QUEUED`）。

## 5. 失败安全：什么情况下绝不显示成功

| 场景 | 行为 | 错误 |
|---|---|---|
| HTTP 200 但 SHA-1 不符 | 删临时文件，不落盘 | `CHECKSUM_MISMATCH`「文件校验失败（SHA-1 不匹配）」 |
| 大小不符（写入前就发现） | 直接放弃，不浪费带宽 | `CHECKSUM_MISMATCH`「下载源返回的文件大小与元数据不符」 |
| 大小不符（写完之后） | 删临时文件 | `CHECKSUM_MISMATCH`「下载的文件不完整」 |
| 部分文件下载失败 | **整批仍完成，但 `Installer` 拒绝宣告成功** | 各文件自己的错误；`Installer` 的 message 追加「（共 N 个文件失败）」 |
| processor 非 0 退出 / 超时 | 保留输出到诊断，不提交产物 | `LOADER_INSTALL_FAILED` |
| processor 退出 0 但产物 hash 不符 | 判失败 | `VERIFICATION_FAILED` |
| 安装后校验缺文件 | 判失败 | `VERIFICATION_FAILED` |
| 用户取消 | 清理临时文件，**不产生成功 UI** | `CANCELLED` |
| 目标已存在但**无法校验**的旧文件 | **不当作已满足**，重新下载 | —（`DownloadEngine.verified()` 的刻意设计） |

最后一条值得单独说：`DownloadEngine.verified` 的注释是「silently trusting an unverifiable existing file is exactly the bug this method exists to avoid」。`integrity.isVerifiable() == false` 时**永远返回 false**。

## 6. 日志系统

### 6.1 为什么不用 `java.util.logging` / SLF4J

`AppLogger` 类注释的理由：UI 要把**和文件里一模一样的行**显示出来；测试要能断言日志内容且不需要引入日志后端。所以这是一个 33 行的自定义接口：

| 成员 | 签名 |
|---|---|
| 级别 | `enum Level { DEBUG, INFO, WARN, ERROR }` |
| 主方法 | `void log(Level level, String message, Throwable error)` |
| 便捷方法 | `debug` / `info` / `warn` / `warn(String, Throwable)` / `error` / `error(String, Throwable)` |
| 空实现 | `static AppLogger noop()` |

实现必须**线程安全**：下载 worker 与子进程读线程会和 UI 同时写。

### 6.2 行格式

`RedactingLogger` 渲染的每一行：

```
<HH:mm:ss> <首字母> [<线程名>] <已脱敏的 message>
```

带异常时追加：

```
 :: <异常类 SimpleName>: <已脱敏的异常 message>
```

例：

```
14:02:11 W [mcxz-download] 文件失败：CHECKSUM_MISMATCH 文件校验失败（SHA-1 不匹配） | expected <n> bytes, wrote <m>
```

级别首字母：`D` / `I` / `W` / `E`。

### 6.3 级别使用约定

| 级别 | 用途 | 典型内容 |
|---|---|---|
| `DEBUG` | 逐文件的细节，默认**不输出**（阈值为 `INFO`） | 「校验通过：<path>」、processor 的每一行输出 `[<label>] <line>`、候选 URL |
| `INFO` | 用户级进度节点 | 「MCXZ 启动，下载源：…」、「开始下载 N 个文件（并发 M）」、「安装完成：<id> → <dir>」、「步骤 i/n：…」 |
| `WARN` | 可恢复的问题 | 「下载失败，将重试（第 N 次）」、「改用备用下载源」、「获取<what>失败（host）」、「下载线程池未在 5 秒内退出」 |
| `ERROR` | 导致安装中止的问题 | 「有 N 个文件下载失败，安装中止」、「下载线程异常：<类名>」 |

`RedactingLogger.trimTo(int max)` 只保留最后 N 行，防止长安装把内存撑爆。`lines()` 返回缓冲区副本供 UI 在窗口晚开时回填。

## 7. 脱敏（唯一的隐私防线）

`RedactingLogger.redact(String)` 的实现是**纯字面替换**：

```
for (String secret : redactions) out = out.replace(secret, "<redacted>");
```

| 属性 | 现实 |
|---|---|
| 匹配方式 | 字面字符串，**不是正则** |
| 替换目标 | 只替换**调用方显式传入**的 `redactions` |
| 为 null | 返回 `""` |
| 覆盖范围 | message 与异常 message 都会被脱敏 |

⚠️ **已知缺口**：`AppContext.create` 目前是

```java
RedactingLogger.create(AppLogger.Level.INFO, List.of(), sinks)
```

——`redactions` 传的是**空列表**，即当前**没有任何路径被自动脱敏**。要让它生效，必须在组合根把用户目录与游戏目录传进去。待确认（负责人：lead）：何时接入、接入哪些路径。

### 7.1 绝对不许进日志的内容

| 禁止项 | 依据 |
|---|---|
| 访问令牌 / 会话 ID | `AppError` 类注释 |
| 用户主目录的绝对路径 | `AppError` 类注释；`RedactingLogger` 的设计目标 |
| 原始服务器响应体 | `AppError` 类注释 |
| 完整的下载 URL 带签名参数 | 间接（签名参数本身就是令牌） |
| 中文用户名路径 | 同上——注意 `redact` 不做转义，含空格与中文的路径同样按字面替换 |

### 7.2 可以进日志的内容

| 可以 | 例子 |
|---|---|
| 主机名 | 「获取版本清单失败（meta.fabricmc.net）」 |
| 相对路径 | 「校验通过：libraries/…」 |
| HTTP 状态码 | 「HTTP 404 for <path>」 |
| 期望值 / 实际值的数字 | 「expected 12592249 got 0」 |
| processor 的最后 12 行输出 | `ProcessRunner.failure` 的 detail |

## 8. 子进程输出的处理

`ProcessRunner`（`MAX_CAPTURED_LINES = 400`）：

| 行为 | 说明 |
|---|---|
| `redirectErrorStream(true)` | stderr 合并进 stdout——两个流都写诊断，**相对顺序才有意义** |
| 每行 `logger.debug("[" + label + "] " + line)` | 默认阈值 INFO 下看不到，需要时再调级别 |
| 超时 | `destroy()` → 5 秒 → `destroyForcibly()` |
| 失败 detail | 「等待超时。」或「退出码 N。」+ **最后 12 行**输出 |
| 线程名 | `mcxz-proc-<label>`，daemon |

**为什么不信退出码**（类注释原话）：「Forge installertools 捕获 option 错误、打印帮助、仍然 `exit 0`。A "successful" exit therefore proves only that the process ended.」实测：`--bogusOption` 下 Forge 仍 `EXITCODE=0`。

## 9. 错误到用户动作的映射

| 错误 | UI 应建议 |
|---|---|
| `INVALID_TARGET_DIRECTORY` / `TARGET_CONFLICT` | 换目录 / 清理冲突 |
| `NOT_FOUND` / `INCOMPATIBLE_VERSION` | 换版本或换加载器版本 |
| `JAVA_RUNTIME_UNSUPPORTED` | 安装对应 Java |
| `NETWORK_UNREACHABLE` / `HTTP_ERROR` / `TIMEOUT` | 重试；仍失败则允许开启镜像 |
| `CHECKSUM_MISMATCH` | 重试（会自动换源） |
| `LOCAL_IO_ERROR` | 检查磁盘空间 / 权限 / 文件占用 |
| `METADATA_INVALID` / `VERIFICATION_FAILED` / `LOADER_INSTALL_FAILED` / `INTERNAL_ERROR` | 报告问题并附日志 |

`isUserActionable()` 为 `true` 的类型都是「让用户改输入」，其余是「我们这边的事」。

## 10. 加一个新错误类型时的检查清单

1. 是否真的无法用现有 15 类表达？先确认不是 `INTERNAL_ERROR` 能覆盖的实现 bug。
2. `retryable` 与 `userActionable` 各取什么值、为什么。
3. 更新本文档 §2 的表（`ErrorType` 类注释强制要求）。
4. 更新 §9 的用户动作映射。
5. 在调用点给出**具体**的 `message`（面向用户）与 `detail`（面向排查）。
6. 确认 message 里没有绝对路径、令牌、响应体。

## 11. 待确认 / 未实测

| 项 | 状态 |
|---|---|
| `RedactingLogger` 的实际 `redactions` 为空列表 | 待确认（负责人：lead）——脱敏机制存在但未接线，见 §7 |
| 日志写入文件的具体路径与轮转策略 | 待确认（负责人：lead）——`RedactingLogger` 只负责格式化与分发，文件 sink 由调用方提供 |
| 日志级别是否提供给用户切换 | 待确认（负责人：lead）——当前 `AppContext` 硬编码 `Level.INFO` |
| `ProcessRunner` 的 processor 输出是否该进 UI | 待确认（负责人：lead）——当前只在 `DEBUG` 级别 |
| `TARGET_CONFLICT` 的实际触发点 | 待确认（负责人：lead）——枚举已定义，目录预检实现尚在完善中 |
| Linux / macOS 上的路径脱敏效果 | ⚪ 未实测 |
