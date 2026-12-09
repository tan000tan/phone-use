# PROJECT_STATE.md — 交接快照

> **更新**：2026-12-09 | **阶段**：M6 已验收、M7 已冻结，待进 **M8a（`:app` 底座总装）**

## 1. 基线快照
- `D:\projects\phone-use` | `com.phoneuse.agent` | `master` | `0.1.0-m0` (`1`) | 基线 `199614a`/`8cc4873`

## 2. 已定案内容与代码指针
- **M1–M3**：`:core-contract`；`:engine-safety`（门禁/急停）；`:engine-llm`（Vault/Client/Router）。
- **M4**：`UiTreeCompressor`/`ScreenHashCalculator`/`SomAnnotator`/`ScreenPerceptionEngineImpl`。
- **M5**：`PermitTokenVerifier`、`AccessibilityControlChannel`、`PhoneUseImeService`、`ImeBridgeChannel`、`ShizukuControlChannel`、`DeviceControlEngineImpl`。
- **M6（`:engine-agent`）**：`AgentPorts`、`ActionIntentParser`、`PromptHistoryWindow`、`TieredDecisionRouter`、`LoopBreaker`、`AgentOrchestrator`、`TaskSessionController`。
- **M7**：`UI_SPEC.md` 已完成文档冻结。

## 3. 验证证据账本
- **M0**：`[已编包未装机]` `app-debug.apk`。
- **M1–M6**：**`[单测通过 107/107]`**（23+19+18+15+11+21）；全引擎 **`[lint 0 issue]`**，`:app` 0 error。
- **M7**：`[已完成文档冻结]`；**M8a/M8b、M9–M16**：`[未开始]`；未真机实测。

## 4. 已排除死路
- 禁中文/空格路径、`EncryptedSharedPreferences`、`objectbox`、本地重 AI、TTS、`GPL`/`AGPL`/`BUSL`。

## 5. 未关闭问题
- 表 2 LICENSE 待核验；Shizuku AAR 待接入；未真机实测。

## 6. 下一窗口推荐的唯一任务
- **M8a（`:app` P0 引擎总装、无障碍/悬浮窗宿主、本地持久化与 ViewModel 状态层）**，紧接 **M8b（严格按 `UI_SPEC.md` 实现 P0 全量纯黑白极简界面与悬浮窗三态并编包）**。

## 7. 权限红线
- 禁改 `AGENTS.md`、`:core-contract`、`com.phoneuse.agent`、`D:\MobileChatAgent\env\`；未经批复禁改依赖与 `:app` UI。