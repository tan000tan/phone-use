# PROJECT_STATE.md — 交接快照

> **更新**：2026-12-09 | **阶段**：M5（`:engine-control`）已验收，待进 **M6（`:engine-agent`）**

## 1. 基线快照
- `D:\projects\phone-use` | `com.phoneuse.agent` | `master` | `0.1.0-m0` (`1`)
- 基线 `8cc4873`/`64108cd`/`163ae0a`；依赖 `tink:1.7.0`、`okhttp:4.12.0`、`serialization:1.7.3`。

## 2. 已定案内容与代码指针
- **M1–M3**：`:core-contract`（7 契约）；`:engine-safety`（门禁/急停）；`:engine-llm`（`CredentialVault`/`OpenAiCompatibleClient`/`ModelRouter`）。
- **M4（`:engine-perception`）**：`UiTreeCompressor`/`SensitiveNodeDetector`/`ScreenHashCalculator`/`SomAnnotator`/`ScreenPerceptionEngineImpl`。
- **M5（`:engine-control`）**：`PermitTokenVerifier`、`AccessibilityControlChannel`、`PhoneUseImeService`、`ImeBridgeChannel`、`ShizukuControlChannel`、`ControlChannelRouter`、`DeviceControlEngineImpl`。

## 3. 验证证据账本
- **M0**：`[已编包未装机]` `app-debug.apk`。
- **M1–M5**：**`[单测通过 86/86]`**（23+19+18+15+11）；`:engine-*` **`[lint 0 issue]`**，`:app` 0 error。
- **M6、M8–M16**：`[未开始]`；**M7**：`[已冻结]`；未真机实测。

## 4. 已排除死路
- 禁中文/空格路径、`EncryptedSharedPreferences`、`objectbox`、本地重 AI、TTS、`GPL`/`AGPL`/`BUSL`。

## 5. 未关闭问题
- 表 2 LICENSE 待核验；Shizuku AAR 待接入；未真机实测。

## 6. 下一窗口推荐的唯一任务
- **M6（`:engine-agent`）**：ReAct 调度状态机、多层路由与死循环哈希熔断引擎；验收 `:engine-agent:testDebugUnitTest lintDebug`。

## 7. 权限红线
- 禁改 `AGENTS.md`、`:core-contract`、`com.phoneuse.agent`、`D:\MobileChatAgent\env\`；禁写 `:app` UI。