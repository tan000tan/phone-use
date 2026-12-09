# PROJECT_STATE.md — 项目交接快照

> **更新**：2026-12-09 | **阶段**：M1（`:core-contract` 契约冻结与单测）已验收，待进 **M2（`:engine-safety`）**

## 1. 客观基线快照（Ground Truth）
- **路径 / 包名**：`D:\projects\phone-use` / `com.phoneuse.agent`
- **Git**：分支 `master`；最新提交 `9155101 chore(m0): freeze planning docs and init 9-module empty gradle scaffold`；Tag：无（0 tags）。
- **版本**：`versionName = "0.1.0-m0"`、`versionCode = 1`（`app/build.gradle.kts`）。
- **当前工作区（`git status --short` 共 16 项）**：删除 M0 占位 `ContractSmokeMarker.kt` 与 `ContractSmokeTest.kt`；新增 `:core-contract` 7 个正式契约源码与 7 个边界单测文件（共 14 个 `.kt`），`gradle/libs.versions.toml` 及其余 8 模块零改动。

## 2. 已定案内容与代码指针（Settled & Pointers）
- **`:core-contract` 已冻结且全单测通过（纯 Kotlin，零额外运行时依赖，防推翻）**，全部位于 `core-contract/src/main/kotlin/com/phoneuse/agent/contract/`：
  - `ModelConfigContracts.kt`：`ModelRole`（含 `EMBEDDING`）、`ProviderConfig`、`ModelProfile`
  - `ScreenPerceptionContracts.kt`：`RectBounds`、`UiNodeCompact`、`ScreenSnapshot`
  - `ActionContracts.kt`：`ControlChannel`、`SwipeDirection`、`ClipboardAction`、`SystemActionType`、`ContractErrorCode`（含 `APPROVAL_DENIED`、`APPROVAL_TIMEOUT`）、`ActionIntent`（全 14 变体含 `ClipboardOp`/`SystemAction`/`RequestVision`）、`ActionResult`
  - `SafetyContracts.kt`：`SafetyMode`、`RiskLevel`、`ActionCategory`（含 `VERIFICATION_CODE_READ`）、`RiskCategory`、`SafetyInvariants`、`SafetyPolicy`、`SafetyPermitToken`、`ApprovalRequest`、`SafetyDecision`
  - `ToolSkillContracts.kt`：`ToolSchema`、`SkillManifest`（含 `maxStepsOverride`）
  - `TaskMemoryTraceContracts.kt`：`TaskStatus`、`TaskRunState`（含 `sessionExemptedCategories`）、`MemoryTier`、`MemoryRecord`、`TracePhase`、`ExecutionTraceEvent`
  - `NarrowWaistEngines.kt`：四条窄腰接口 `ScreenPerceptionEngine`、`SafetyGatekeeper`、`DeviceControlEngine`、`ToolRegistry`
- 全局铁律、JDK 17 / SDK 36 路径与构建基线见 `AGENTS.md` 及 `gradle.properties` / `local.properties`。

## 3. 验证证据账本
- **M0**：产物 **`[已编包未装机]`** `app/build/outputs/apk/debug/app-debug.apk`（`8,698,306` bytes）。
- **M1**：执行 `.\gradlew.bat :core-contract:test testDebugUnitTest lintDebug --no-daemon --console=plain`（`BUILD SUCCESSFUL in 26s`）：**`[单测通过 23/23]`**（`:core-contract:test` 7 个测试类：`ActionContractsTest` 5、`ModelConfigContractsTest` 5、`NarrowWaistContractsTest` 1、`SafetyContractsTest` 3、`ScreenPerceptionContractsTest` 4、`TaskMemoryTraceContractsTest` 3、`ToolSkillContractsTest` 2，用标准库驱动 `suspend`；其余 8 模块 `testDebugUnitTest` 为 `NO-SOURCE`）；7 个 `:engine-*` 与 `:app` **`[lint 0 issue]`**。
- **M2–M6、M8–M16**：`[未开始]`；**M7**：`[已完成文档冻结 -> UI_SPEC.md]`。尚无 `:engine-*` 实现与真机验收。

## 4. 已排除的死路与避坑（Dead Ends）
- 严禁中文/空格路径或修改系统全局 `JAVA_HOME`/`ANDROID_HOME`；禁用 `EncryptedSharedPreferences`、`objectbox`、本地重型 AI/ONNX、TTS 与 `GPL`/`AGPL`/`BUSL` 源码复制；微信/QQ 禁 Root/Hook；高危页禁“不再询问”。
- **M1 固化契约红线**：`ProviderConfig.apiKeyAlias` 仅允许 `^[A-Za-z0-9._-]{1,64}$` 并忽略大小写拦截 `sk-`/`rk-`/`pk-`/`aiza` 明文前缀；`RectBounds` 允许合法负坐标（仅检 `right >= left && bottom >= top`）；`ABSOLUTE_FORBIDDEN_CATEGORIES`（`PAYMENT_OR_TRANSFER`、`PASSWORD_OR_AUTH`、`VERIFICATION_CODE_READ`）严禁写入 `TaskRunState.sessionExemptedCategories`；归一化坐标拦截 `Float.NaN`/无穷大/`[0f, 1f]` 越界；步数上限限定 `1..300`。

## 5. 未关闭问题与不确定性信号
- M1 共 16 项工作区文件变动尚未 `git commit`（进 M2 前建议先由用户本地提交，保障阶段 0 脏检查与 `git checkout` 回退）。
- `OPEN_SOURCE_AUDIT.md` 表 2 共 12 仓库 `LICENSE` 原文待对应里程碑前核验；尚未在荣耀 500 Pro / 红米 K90 真机实测。

## 6. 下一窗口唯一任务与验收标准
- **唯一任务**：**M2（`:engine-safety` 三档安全门禁与审批/急停引擎实现及单测）**。实现 `SafetyGatekeeper`：覆盖 `READ_ONLY`/`AUTO`/`TURBO` 裁决、高危挂起审批与 60s 超时拒批（`APPROVAL_DENIED`/`APPROVAL_TIMEOUT`）、批准后 `screenHash` 漂移拦截（`SCREEN_DRIFT`）、一次性令牌校验（`INVALID_PERMIT_TOKEN`）、PII 脱敏、全局屏幕控制锁与双通道急停（`EMERGENCY_STOPPED`）。
- **验收**：`.\gradlew.bat :engine-safety:testDebugUnitTest :core-contract:test lintDebug --no-daemon --console=plain` 全绿 0 error。

## 7. 权限与安全提醒
- 严禁触碰 `AGENTS.md`、已冻结 `:core-contract` 契约签名（未经明确审批禁止修改）、`com.phoneuse.agent` 包名及 `D:\MobileChatAgent\env\`；M2 若需引入 `kotlinx-coroutines-core` / `kotlinx-coroutines-test`，须阶段 1 列出本机缓存坐标报批；正式 UI 留待 M8，严禁提前改 `:app` 界面。
