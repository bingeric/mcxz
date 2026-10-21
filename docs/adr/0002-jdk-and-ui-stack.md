# ADR 0002 — JDK 与 UI 技术栈

- 状态：已接受
- 日期：2026-10-21

## 背景

需要一个能产出 Windows/Linux/macOS 桌面安装器的技术栈，团队规模小，维护成本必须低。
候选 UI：JavaFX、Swing、Compose Multiplatform、Electron/Tauri。

## 决策

- **语言与运行时：Java 21 LTS**
- **UI：JavaFX 21.0.6**
- **HTTP：`java.net.http.HttpClient`（JDK 内置），不引入 OkHttp/Reactor**

## 理由

1. **单一运行时**：jpackage 可以把 JRE 打进安装包，用户无需自备 Java。
2. **JDK 21 是 LTS**：虚拟线程、record、sealed、pattern matching 都可直接用；
   下界稳定，不必追新。
3. **JavaFX 与 JDK 21 匹配良好**：21.0.6 是同一 LTS 代际的稳定版本。
4. **不引入 Compose Multiplatform**：Kotlin + Compose Desktop 会引入第二套构建
   与运行时语义；对本项目"表单 + 进度条 + 日志"的界面属于过度工程。
5. **不引入 Electron/Tauri**：会让下载与校验逻辑落在 JS/Rust，与本项目
   "Java 工具链"的定位冲突，且产物体积大一个数量级。
6. **`java.net.http` 足够**：需要的是并发、超时、重试、重定向控制，JDK 客户端
   全部提供。OkHttp 带来的是额外依赖与体积，收益不足以抵消。

## 后果

- JavaFX 以 **classpath（非 module-path）** 方式引入，主类通过一个不继承
  `Application` 的 launcher 间接启动。原因：当 JavaFX 在 classpath 上时，
  直接以 `Application` 子类作为主类会触发
  "JavaFX runtime components are missing"。launcher 间接层是标准解法。
- 平台相关的 JavaFX 构件通过 classifier 选择（`win` / `linux` / `mac` /
  `mac-aarch64` / `linux-aarch64`），构建脚本按 `os.name` + `os.arch` 探测。
- 不使用 `javafxplugin`：手工声明 classifier 的依赖更透明，少一层插件版本耦合。

## 被否决的方案

- **Swing**：可用但样式与高 DPI 支持明显落后，界面工作量更大。
- **Compose Multiplatform**：见上，过度工程。
- **Web 前端 + 本地服务**：多一层进程与端口，违背"轻量"目标。
