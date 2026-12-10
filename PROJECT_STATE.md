# PROJECT_STATE.md — 交接快照

> **更新**：2026-12-10 | **阶段**：M8b-fix2 + 本地私有图标隔离机制已收口，待推送 `tan000tan/phone-use`

## 1. 基线快照
- `D:\projects\phone-use` | `com.phoneuse.agent` | `master` | `0.1.2-p0-mchat-ui` (`versionCode=2`) | Public：`https://github.com/tan000tan/phone-use`

## 2. 核心改动
1. **MChat 紫色 UI**：复刻 `mchat\lib\theme\app_theme.dart`（主紫 `#7C5CFF`/`#8F73FF`、气泡 `#EDE9F8`/`#2C283B`、背景 `#FFFFFF`/`#212121`、抽屉设置 `#F9F9F9`/`#171717`、卡片 `#FFFFFF`/`#2F2F2F`），清除黑色按钮。
2. **抽屉与单 API**：底部仅留 `设置`；`SettingsHomeScreen` 承接 4 子页；DeepSeek 改 `deepseek-flash`，保存自动绑定 `PLANNER`/`VISION`/`FAST`；模式面板精简为 `Read-Only`/`Auto`/`Turbo`。
3. **无障碍与切 App**：Activity 直拉 `ACTION_ACCESSIBILITY_SETTINGS`，异常降级 `ACTION_SETTINGS`+Toast；`connectedFlow` 联动 `onResume`；`LaunchApp` 后等 800ms。
4. **私有图标隔离**：`.gitignore` 忽略 `app/src/local/` 与 `local-assets/`；`build.gradle.kts` 条件挂载 `src/local/res` 覆盖 `debug`/`release`，公开仓保留默认图标。

## 3. 验证证据账本
- **单测与 Lint**：**`[单测通过 140/140]`**（`:app` 30）；全仓 `lintDebug` 0 error。
- **Debug APK**：**`[已编包未装机]`** `app/build/outputs/apk/debug/app-debug.apk`（`11.38 MB` / `11,931,054 bytes`，SHA-256：`ab980a053b238c9b0cac854f1ea48982fc177b9ab9f410b6c50b05ae529ff049`，含公开默认图标）。

## 4. 红线
- 禁改 `AGENTS.md`、`:core-contract`、`com.phoneuse.agent`、`D:\MobileChatAgent`；严禁提交 `app/src/local/`、`local-assets/`。
