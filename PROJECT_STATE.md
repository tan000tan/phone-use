# PROJECT_STATE.md — 项目交接快照

> **更新**：2026-12-09 | **阶段**：M3（`:engine-llm`）已验收，待进 **M4（`:engine-perception`）**

## 1. 基线快照
- `D:\projects\phone-use` | `com.phoneuse.agent` | `master` | `0.1.0-m0` (`versionCode=1`)
- 基线 `163ae0a`/`b7a3a74`/`9155101`；依赖新增 `tink:1.7.0`、`okhttp:4.12.0`、`kotlinx-serialization-json:1.7.3`。

## 2. 已定案代码指针
- **`:core-contract`**（M1）：7 个契约；**`:engine-safety`**（M2，`.../safety/`）：门禁/审批/脱敏/急停锁。
- **`:engine-llm`**（M3，`.../llm/`）：`CredentialVault`、`ProviderPresets`、`OpenAiCompatibleClient`、`SseStreamParser`、`ModelRouter`、`ConfigTransferCodec`。

## 3. 验证证据账本
- **M0**：`[已编包未装机]` `app-debug.apk`。
- **M1–M3**：`:engine-llm:testDebugUnitTest :engine-safety:testDebugUnitTest :core-contract:test testDebugUnitTest lintDebug`：**`[单测通过 60/60]`**（18+19+23）；`:engine-*` **`[lint 0 issue]`**，`:app` 0 error。
- **M4–M6、M8–M16**：`[未开始]`；**M7**：`[已冻结]`；未真机实测。

## 4. 已排除死路
- 禁中文/空格路径、`EncryptedSharedPreferences`、`objectbox`、本地重 AI、TTS、`GPL`/`AGPL`/`BUSL`；`AndroidKeyStore` 串行且由系统生成 IV。

## 5. 未关闭问题
- 表 2 LICENSE 待核验；令牌核销待 M5；未真机实测。

## 6. 下一窗口任务
- **M4（`:engine-perception`）**：UI 树剪枝与 Token 压缩、`screenHash`、敏感框脱敏、`FLAG_SECURE` 与 Canvas SoM 绘制；验收 `:engine-perception:testDebugUnitTest :core-contract:test lintDebug`。

## 7. 权限红线
- 禁改 `AGENTS.md`、`:core-contract`、`com.phoneuse.agent`、`D:\MobileChatAgent\env\`；禁写 `:app` UI。
