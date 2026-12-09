# PROJECT_STATE.md — 项目交接快照

> **更新**：2026-12-09 | **阶段**：M4（`:engine-perception`）已验收，待进 **M5（`:engine-control`）**

## 1. 基线快照
- `D:\projects\phone-use` | `com.phoneuse.agent` | `master` | `0.1.0-m0` (`versionCode=1`)
- 基线 `64108cd`/`163ae0a`/`b7a3a74`；依赖 `tink:1.7.0`、`okhttp:4.12.0`、`serialization:1.7.3`。

## 2. 已定案内容与代码指针
- **`:core-contract`**（M1）：7 契约；**`:engine-safety`**（M2，`.../safety/`）：门禁/审批/脱敏/急停。
- **`:engine-llm`**（M3，`.../llm/`）：`CredentialVault`、`OpenAiCompatibleClient`、`SseStreamParser`、`ModelRouter`。
- **`:engine-perception`**（M4，`.../perception/`）：`UiTreeCompressor`、`SensitiveNodeDetector`、`ScreenHashCalculator`、`SomAnnotator`、`ScreenPerceptionEngineImpl`。

## 3. 验证证据账本
- **M0**：`[已编包未装机]` `app-debug.apk`。
- **M1–M4**：`:core-contract:test`、`:engine-{safety,llm,perception}:testDebugUnitTest`、`lintDebug`：**`[单测通过 75/75]`**；`:engine-*` **`[lint 0 issue]`**，`:app` 0 error。
- **M5–M6、M8–M16**：`[未开始]`；**M7**：`[已冻结]`；未真机实测。

## 4. 已排除死路
- 禁中文/空格路径、`EncryptedSharedPreferences`、`objectbox`、本地重 AI、TTS、`GPL`/`AGPL`/`BUSL`；Keystore 串行。

## 5. 未关闭问题
- 表 2 LICENSE 待核验；令牌核销待 M5；未真机实测。

## 6. 下一窗口推荐的唯一任务
- **M5（`:engine-control` 双通道操控引擎）**：无障碍执行器、辅助 IME、Shizuku 与令牌核销；验收 `:engine-control:testDebugUnitTest lintDebug`。

## 7. 权限红线
- 禁改 `AGENTS.md`、`:core-contract`、`com.phoneuse.agent`、`D:\MobileChatAgent\env\`；禁写 `:app` UI。