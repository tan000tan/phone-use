# PROJECT_STATE.md — 项目交接快照

> **更新**：2026-12-09 | **阶段**：M0 已验收，待进 **M1（`:core-contract` 契约冻结）**

## 1. 客观基线快照
- **路径 / 包名**：`D:\projects\phone-use` / `com.phoneuse.agent`
- **Git**：分支 `master`，初始空仓（0 commits、0 tags，`git init` 后尚未提交）；`git status --short` 25 项未跟踪，`local.properties`、`.gradle/`、`**/build/` 已忽略。
- **版本**：`versionName = "0.1.0-m0"`、`versionCode = 1`（`app/build.gradle.kts`）。
- **工具链**：`gradle.properties` 绑定 `org.gradle.java.home=D:\\MobileChatAgent\\env\\jdk17`（17.0.21.1）；`local.properties` 绑定 `sdk.dir=D:\\MobileChatAgent\\env\\android-sdk`（`platforms\android-36`）；Gradle `8.14` / AGP `8.12.1` / Kotlin `2.0.21` / Compose BOM `2024.12.01` / SDK `36/36/26` / `jvmTarget = 17`。

## 2. 已定案与代码指针
- `:core-contract`（`kotlin.jvm` 纯 Kotlin）：`ContractSmokeMarker`、`ContractSmokeTest.smokeMarkerMatchesProjectCoordinates`
- 7 个 `:engine-*`（`android.library`，仅依 `:core-contract`）：`engine-safety`（`SafetyModuleMarker`）、`engine-agent`（`AgentModuleMarker`）、`engine-control`（`ControlModuleMarker`）、`engine-perception`（`PerceptionModuleMarker`）、`engine-llm`（`LlmModuleMarker`）、`engine-tools`（`ToolsModuleMarker`）、`engine-memory`（`MemoryModuleMarker`）
- `:app`（`android.application`，依全量 8 模块）：`MainActivity`（仅显示 `"Phone Use M0"`）
- 构建：`gradle/libs.versions.toml`、`settings.gradle.kts`、`build.gradle.kts`、`gradlew` / `gradlew.bat`、`gradle/wrapper/gradle-wrapper.properties`；全局铁律见 `AGENTS.md`。

## 3. 验证证据账本
- **M0**：`.\gradlew.bat :core-contract:test testDebugUnitTest --no-daemon --console=plain` **`[单测通过 1/1]`**（`ContractSmokeTest` 1/1，其余 8 模块 `NO-SOURCE`）；`.\gradlew.bat lintDebug assembleDebug --no-daemon --console=plain` 7 个 `:engine-*` **`[lint 0 issue]`**，`:app` 0 error / 11 条提示 Warning（版本提示、`DataExtractionRules`、`MissingApplicationIcon`）；产物 **`[已编包未装机]`** `app/build/outputs/apk/debug/app-debug.apk`（`8,698,306` bytes）。
- **M1–M6、M8–M16**：`[未开始]`；**M7**：`[已完成文档冻结 -> UI_SPEC.md]`。

## 4. 已排除死路与避坑
- 严禁中文/空格路径；**绝不改 Windows 全局 `JAVA_HOME`/`ANDROID_HOME`**，仅用项目级 `gradle.properties` 与 `local.properties` 绑定。
- 禁用 `EncryptedSharedPreferences`、`objectbox`、本地重型 AI/ONNX、TTS 与 `GPL`/`AGPL`/`BUSL` 源码复制；微信/QQ 禁 Root/Hook；高危页禁“不再询问”。

## 5. 未关闭问题与不确定性
- 尚无初始 Commit（进 M1 前建议先落一次初始 commit，便于脏检查与 `git checkout` 回退）。
- `:app` 11 条空壳 Lint Warning 待补图标与规则；表 2 共 12 仓库 LICENSE 原文待核验；尚未在荣耀 500 Pro / 红米 K90 真机实测。

## 6. 下一窗口唯一任务与验收标准
- **唯一任务**：**M1（`:core-contract` 契约冻结与边界单测）**，对齐 `SCHEMA.md` 与 `ARCHITECTURE.md` 四条窄腰契约，保持纯 Kotlin 零 Android 耦合。
- **验收**：`.\gradlew.bat :core-contract:test` 与 `.\gradlew.bat testDebugUnitTest lintDebug` 0 error。

## 7. 权限与安全提醒
- 严禁改 `AGENTS.md`、`com.phoneuse.agent` 及 `D:\MobileChatAgent\env\`；M1 若需在 `:core-contract` 引入最小纯 Kotlin 依赖（如 `kotlinx-coroutines-core`），须阶段 1 报批；正式 UI 留待 M8，严禁提前改 `:app` 界面。
