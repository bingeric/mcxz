# 贡献指南（CONTRIBUTING）

## 1. 开始之前

1. 阅读 [`AGENTS.md`](AGENTS.md) —— 这是强制入口规则，与本文件冲突时以 `AGENTS.md` 为准
2. 阅读 [`docs/ARCHITECTURE.md`](docs/ARCHITECTURE.md) 与
   [`docs/DEVELOPMENT_SETUP.md`](docs/DEVELOPMENT_SETUP.md)
3. 在 [`docs/agents/WORK_BOARD.md`](docs/agents/WORK_BOARD.md) 登记任务（多 Agent 协作时）
4. 执行 `git status`，确认没有会被你覆盖的未提交改动

## 2. 分支与提交

### 分支

- `main` 始终保持可构建、测试通过
- 功能分支：`feat/<简短描述>`
- 修复分支：`fix/<简短描述>`
- 文档分支：`docs/<简短描述>`

### 提交信息

采用 Conventional Commits 风格的简短前缀：

```
feat(loader): 添加 Fabric profile 解析
fix(download): 修复取消后仍写入临时文件的问题
docs(architecture): 补充下载任务生命周期
test(metadata): 覆盖版本 JSON 缺字段场景
chore(deps): 升级 Jackson 到 2.18.x
```

提交信息用中文或英文均可，但要**说明为什么**，而不只是"改了什么"。

## 3. 代码风格

- Java 21 语法可用（records、sealed、pattern matching、switch 表达式）
- 缩进 4 空格；行宽建议 ≤ 120
- 公共 API 必须有 Javadoc 说明**契约**（前置条件、失败语义），而非重复方法名
- 文件编码 UTF-8，换行 LF（`.gitattributes` 统一）
- 命名：
  - 包：全小写，`app.download`
  - 类：`PascalCase`
  - 方法/字段：`camelCase`
  - 常量：`UPPER_SNAKE_CASE`
- **不使用通配符 import**（`import java.util.*;`）
- 异常：
  - 不用异常做流程控制
  - 不吞异常；确实要降级时必须记录日志并说明降级行为
  - 领域错误使用 `app.domain.AppError` 家族，不用裸 `RuntimeException`

## 4. 分层规则（评审必查）

| 规则 | 说明 |
|---|---|
| UI 只调应用服务 | `app.ui` 不得出现 `HttpClient`、JSON 解析、安装器调用 |
| 下载逻辑唯一 | 所有加载器共用 `app.download`，不得各自实现重试 |
| 来源解析集中 | 镜像映射只能在 `app.source` |
| 无无条件域名替换 | 只映射已验证 host/path，未知安全失败 |
| 失败安全 | 校验未通过不得返回成功态 |
| 无阻塞 UI | 耗时任务在后台执行，UI 更新回到 JavaFX 线程 |

## 5. 测试要求

- 新功能 → 必须有测试
- 修 bug → 必须有能复现该 bug 的回归测试
- **默认测试禁止访问外部网络**：用 fixture + mock HTTP server
- 关键失败路径必须覆盖：
  - 超时、404/5xx、重定向、镜像不可用
  - 哈希/大小不匹配
  - 版本 JSON 缺字段、额外字段、空列表
  - 取消、重试
  - 目标目录不存在 / 不可写 / 已有文件冲突

运行：

```powershell
.\gradlew.bat test
```

## 6. 依赖与许可证

新增依赖前必须确认：

1. **许可证**与 GPL-3.0-only 兼容
2. **维护状态**（最近提交、发布节奏、issue 响应）
3. **必要性**（是否与现有库功能重复）

引入后更新 [`THIRD_PARTY_NOTICES.md`](THIRD_PARTY_NOTICES.md)，并在
[`docs/LICENSING.md`](docs/LICENSING.md) 说明兼容性判断。

**禁止**未经 Lead 审核就复用/改编外部源码。复用规则见 `AGENTS.md` §6。

## 7. 文档义务

代码、测试、文档必须**同一提交内**一起更新。以下变更必须同步文档：

| 变更 | 需更新 |
|---|---|
| 模块边界 / 依赖方向 | `docs/ARCHITECTURE.md` + ADR |
| 下载源 / 镜像规则 | `docs/SOURCES_AND_MIRRORS.md` |
| 加载器支持范围 | `docs/LOADER_SUPPORT_MATRIX.md` |
| 错误类型 / 日志格式 | `docs/ERROR_HANDLING_AND_LOGGING.md` |
| 构建 / 运行命令 | `README.md` + `docs/DEVELOPMENT_SETUP.md` |

## 8. 合并前检查清单

- [ ] `.\gradlew.bat test` 通过（报告真实输出）
- [ ] `.\gradlew.bat build` 通过
- [ ] 新增/修改代码有对应测试
- [ ] 文档已同步更新
- [ ] 无新增未声明依赖
- [ ] 未提交 `.gradle/`、`build/`、IDE 配置、日志
- [ ] 未提交任何密钥、令牌、个人路径
- [ ] 交接说明按 `docs/agents/HANDOFF_TEMPLATE.md` 完成

## 9. 报告问题

Issue 请包含：环境（OS/JDK 版本）、复现步骤、期望与实际结果、相关日志片段
（**先脱敏**：去掉用户名目录、令牌、绝对路径中的个人信息）。
