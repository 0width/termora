# AGENTS.md — Termora

## 核心原则

- 在新增或修改行为之前，先写/更新 `specs/<feature>/spec.md`（目录不存在则创建）：先写清产品规则、所有者、接口和验收用例，再写实现代码。
- 已检出的源码、构建文件和 `architecture-policy.yaml` 是唯一事实。指令只保留当前真实存在的功能、命令和文件；删除功能时，在同一次变更中清理对它的引用。
- 排查问题时先找原因再改代码（除非明确要求直接修复）。把已确认的原因和待验证的猜想分开陈述。
- 保留与任务无关的本地改动；不要擅自恢复被删除的模块或依赖。

## 命令与布局

开工前先跑 `git status` 确认工作区状态。工具链版本以 `build.gradle.kts`（`jvmToolchain` = 25，Kotlin 2.3.10）和 `gradle/wrapper/gradle-wrapper.properties`（Gradle 9.3.1）为准；应用版本号在 `VERSION`。

| 用途 | 命令 |
| --- | --- |
| 构建（编译主模块） | `./gradlew classes` |
| 运行（开发） | `./gradlew :run` |
| 测试（指定类） | `./gradlew :test --tests "app.termora.<TestName>"` |
| 架构检查 | `./gradlew :test --tests "app.termora.ArchitectureTest"` |
| 架构基线更新 | 人工评审后编辑 `archunit-violations/` 并重跑架构检查；禁止自动刷新 |
| 第三方许可审计 | `./gradlew :check-license`（CI 必跑；新依赖进入 runtimeClasspath 前须登记 `THIRDPARTY`） |

- 仓库没有 lint / 静态分析任务（无 detekt/ktlint/checkstyle），编译告警是唯一的静态反馈。
- CI（`.github/workflows/*.yml`）只做编译、许可审计和打包（`classes -x test`），**不执行测试**；测试只在本地跑。
- 部分测试依赖外部环境（如 `SSHDTest` 用 testcontainers，需要 Docker），跑不动时如实报告，不要假装通过。

模块清单（id · 源码根 · 说明）：

- `main` · `src/main/kotlin/app/termora`（另有少量 Java：`src/main/java/app/termora`、`src/main/java/zmodem`）· 应用主体，入口 `app.termora.MainKt`
- 15 个插件子模块 `plugins:<name>`（s3、oss、cos、obs、ftp、bg、sync、migration、editor、geo、webdav、smb、serial、vnc、mcp）· `plugins/<name>/src/main/kotlin/app/termora/plugins/<name>` · 独立 Gradle 子项目，编译为独立 JAR，由 `PluginManager` 运行时加载（根项目不依赖它们，依赖方向由构建保证）

仓库布局（一行一区）：

- `app.termora`（根包）——应用生命周期（`Main` → `ApplicationInitializr` → `ApplicationRunner`）、主窗口（`TermoraFrame`）、标签容器（`TerminalTabbed`）、主题（`Laf`）、i18n（`I18n`，资源在 `src/main/resources/i18n/messages_*.properties`）等公共类
- `app.termora.terminal` —— XTerm 终端引擎：控制序列处理器（`ControlSequenceIntroducerProcessor`）、行缓冲、Document/Model/ColorPalette，不含 UI
- `app.termora.terminal.panel`（含 `panel/vw`）—— 终端 UI：面板、渲染、鼠标键盘交互、浮动工具栏
- `app.termora.plugin` —— 插件系统（`Plugin`/`Extension`/`ExtensionManager`/`PluginManager`）；`plugin/internal/` 是内置插件：ssh、telnet、rdp、wsl、local、sftppty、updater、badge、extension、plugin 管理 UI
- `app.termora.database` —— SQLite(Exposed) 持久层，唯一入口 `DatabaseManager`（配置、主机等均存于此，含加密字段）
- `app.termora.transfer` —— 文件传输（SFTP/本地/S3 系）；`app.termora.tree` —— 主机树
- 其余特性包：`snippet`（片段）、`macro`（宏）、`highlight`（关键词高亮）、`keymgr`（密钥）、`keymap`（键位）、`tlog`（终端日志）、`findeverywhere`（全局搜索）、`x11`（X11 转发）、`account`（账号）、`protocol`、`tag`、`keyboardinteractive`
- `app.termora.addons` + `src/main/java/zmodem` —— ZModem 等附加功能
- `src/test/kotlin/app/termora` —— 单元测试与 `ArchitectureTest`

## 实现与验证

- 改代码前先看 `architecture-policy.yaml` 和本文的边界规则：先定边界与设计决策，再写代码，最后跑一次边界检查。
- 避免重复状态和多条写入路径：指明唯一所有者、接口、依赖方向、事件顺序和幂等边界；不要用超时掩盖同步问题。
- 行为变化要补/改测试；交互变化要有端到端场景。实际运行可用的验证命令并如实报告结果——哪些没跑、哪些受环境限制，绝不把既有失败说成通过。
- 缺陷修复附一行注释说明原因与修法（用团队工作语言）。暴露设计缺陷，而不是堆 fallback 分支。
- 跨模块引用只走公共入口（见模块清单与 policy 的 publicEntrypoints），不要深探别的包/插件的内部实现。

## 模块与分层边界

- 分层方向以 `architecture-policy.yaml` 为准，不要假设一份全局清单。当前强制的两条（`ArchitectureTest`，存量违规冻结在 `archunit-violations/`）：
  - 终端引擎（`app.termora.terminal` 除 `panel` 外）不得依赖展示层（`app.termora.terminal.panel..`、`javax.swing..`）；UI 经引擎公共接口使用引擎。
  - 持久层（`app.termora.database..`）不得反向依赖任何特性包——全部特性包都依赖 `DatabaseManager`，这是本仓库包级循环的枢纽方向（`beFreeOfCycles` 的多行违规消息与冻结基线不兼容，见 `ArchitectureTest` 注释）。
  - 内置插件的内部实现（`app.termora.plugin.internal.<name>..`：ssh/sftppty/telnet/wsl/rdp/local）不得被外界深探，接入走 `Plugin`/`Extension` 扩展点；跨内置插件的组合不受限，`internal` 根包下的共享选项面板（`Basic*Option`、`AltKeyModifier`）保持可用。注意：此规则覆盖主源码，`plugins/*` 独立子模块不在检查类路径上。
- 展示层/插件不得绕过 `DatabaseManager` 直接摸 Exposed ORM。
- 插件经 `Plugin`/`Extension` 扩展点接入；在 `plugins/` 下新增模块前，先在 `architecture-policy.yaml` 登记 roots 与依赖。

## 产品不变量

- 持久化的唯一权威所有者是 `DatabaseManager`（SQLite `termora.db`）：主机、密钥、片段、设置都落在这里；界面缓存、标签页运行态不是事实源。

## 日志与密钥

- debug 用于高频诊断（协议载荷、流式分块）；info 用于生命周期与一次性初始化；warn 用于可恢复错误；error 用于不可恢复错误（slf4j + tinylog）。
- 凭据、真实用户数据、内部服务地址不得写入日志、示例或提交；SSH 凭据走 `keymgr`/`Crypto` 加密落库，不要自建加密路径。

## 约定

- 注释与提交信息用中文；依赖升级用 `chore(deps): ...` 前缀（参照近期提交）。
- UI 文案走 i18n，新增文案要同步 `messages*.properties` 的所有语言文件。
- 开发用 JDK 25（JBR）；Git Bash 里 `./gradlew` 可用，PowerShell/CMD 用 `.\gradlew.bat`。已内置 5005 远程调试端口（`build.gradle.kts`）。
- MCP 插件单独构建：`.\gradlew.bat :plugins:mcp:build`（产物在 `build/plugins/mcp/`）。
