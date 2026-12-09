# PROJECT_STATE.md — 项目交接快照

> **更新**：2026-12-09 | **阶段**：M2（`:engine-safety`）已验收，待进 **M3（`:engine-llm`）**

## 1. 客观基线快照
- `D:\projects\phone-use` | `com.phoneuse.agent` | `master` | `0.1.0-m0` (`versionCode=1`)
- 基线 `b7a3a74`/`9155101`；无 Tag；新增 `kotlinx-coroutines-core/test:1.9.0`、`junit:4.13.2`。

## 2. 已定案内容与代码指针
- **`:core-contract`**（M1）：7 个纯 Kotlin 契约。
- **`:engine-safety`**（M2，`engine-safety/.../safety/`，删占位）：`SafetyClock`、`ActionCategoryClassifier`、`PermitTokenManager`（15s/单次）、`ApprovalCoordinator`（60s 超时/急停中断/防重放）、`PiiRedactor`（`"***"` 脱敏）、`ScreenControlLock`、`EmergencyStopController`（主动+500ms 音量减双击）、`SafetyGatekeeperImpl`（三档/`FLAG_SECURE`/双端黑名单/`verifyPostApproval`）。

## 3. 验证证据账本
- **M0**：`[已编包未装机]` `app-debug.apk`。
- **M1+M2**：`.\gradlew.bat :engine-safety:testDebugUnitTest :core-contract:test testDebugUnitTest lintDebug --no-daemon --console=plain`：**`[单测通过 42/42]`**（`:engine-safety` 19/19 + `:core-contract` 23/23）；7 个 `:engine-*` **`[lint 0 issue]`**，`:app` 无新增报错。
- **M3–M6、M8–M16**：`[未开始]`；**M7**：`[已冻结]`；未真机实测。

## 4. 已排除的死路与避坑
- 禁中文/空格路径、`EncryptedSharedPreferences`、`objectbox`、本地重 AI、TTS、`GPL`/`AGPL`/`BUSL`；审批用同步锁防急停死锁。

## 5. 未关闭问题与不确定性
- 表 2 LICENSE 待核验；令牌核销待 M5 接入；未真机实测。

## 6. 下一窗口唯一任务与验收
- **M3（`:engine-llm`）**：Tink Keystore 加密存储 + OpenAI-Compatible 路由与 SSE 流式解析；`MockWebServer` 跑通 `:engine-llm:testDebugUnitTest :core-contract:test lintDebug`。

## 7. 权限与安全提醒
- 禁改 `AGENTS.md`、`:core-contract`、`com.phoneuse.agent`、`D:\MobileChatAgent\env\`；禁写 `:app` UI。
