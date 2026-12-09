# PROJECT_STATE.md — 交接快照

> **更新**：2026-12-10 | **阶段**：M8a（`:app` 底座总装）已验收，待进 **M8b（P0 正式 Compose UI 与悬浮窗）**

## 1. 基线快照
- `D:\projects\phone-use` | `com.phoneuse.agent` | `master` | `0.1.0-m0` (`1`) | 基线 `e643df5`/`199614a`

## 2. 已定案内容与代码指针
- **M1–M6**：`:core-contract` 至 `:engine-agent` 六大引擎已定案；**M7**：`UI_SPEC.md` 已冻结。
- **M8a（`:app` 底座总装）**：`PhoneUseAppContainer`、`PhoneUseAccessibilityService`、`FloatingOverlayService`、`OverlayStateStore`、三套原子 JSON Repository（`AppSettingsRepository`/`ProviderConfigRepository`/`ChatSessionRepository`）、`DevicePermissionInspector`、`RomSettingsNavigator` 及三大 `ViewModel`（`ChatSessionViewModel`/`SettingsViewModel`/`PermissionsViewModel`）。

## 3. 验证证据账本
- **M1–M6 + M8a**：**`[单测通过 125/125]`**（23+19+18+15+11+21+18）；全引擎 **`[lint 0 issue]`**，`:app` 0 error。
- **Debug APK**：`[已编包未装机]` `app/build/outputs/apk/debug/app-debug.apk`（`10.92 MB` / `11,453,726 bytes`）。
- **M8b、M9–M16**：`[未开始]`；尚未在荣耀 500 Pro / 红米 K90 真机实测。

## 4. 已排除死路
- 禁中文/空格路径、`EncryptedSharedPreferences`、`objectbox`、本地重 AI、TTS、`GPL`/`AGPL`/`BUSL`、`datastore-preferences`、`mockwebserver`。

## 5. 未关闭问题
- 表 2 LICENSE 待核验；Shizuku AAR 待接入；未在荣耀 500 Pro / 红米 K90 真机实测。

## 6. 下一窗口推荐的唯一任务
- **M8b（严格按冻结 `UI_SPEC.md` 实现 P0 全部 6 页纯黑白极简 Compose 界面与三态悬浮窗，并编包准备荣耀 500 Pro / 红米 K90 真机实测）**。

## 7. 权限红线
- 禁改 `AGENTS.md`、`:core-contract`、`com.phoneuse.agent`、`D:\MobileChatAgent\env\`；禁改已验收引擎源码。