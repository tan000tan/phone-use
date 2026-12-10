# PROJECT_STATE.md — 交接快照

> **更新**：2026-12-10 | **阶段**：M8b-fix2（MChat 紫色 UI + 单 API + 无障碍修复）已编包待复测

## 1. 基线快照
- `D:\projects\phone-use` | `com.phoneuse.agent` | `master` | `0.1.2-p0-mchat-ui` (`versionCode=2`) | 上一基线 `def8c08`

## 2. 本轮改动与根因修复
1. **MChat 紫色 UI**：复刻 `mchat\lib\theme\app_theme.dart`（主紫 `#7C5CFF`/`#8F73FF`、气泡 `#EDE9F8`/`#2C283B`、背景 `#FFFFFF`/`#212121`、抽屉设置 `#F9F9F9`/`#171717`、卡片 `#FFFFFF`/`#2F2F2F`），清除黑色按钮。
2. **抽屉与设置**：底部仅留 `设置`；`SettingsHomeScreen` 承接 `API 与模型`/`权限与保活`/`技能管理`/`安全与交互`，`BackHandler` 逐级回退。
3. **单 API 全绑定**：DeepSeek 改 `deepseek-flash`；保存自动绑定 `PLANNER`/`VISION`/`FAST`，支持 `/models` 替换；高级配置默认折叠。
4. **模式面板**：标题 `模式`，仅留 `Read-Only`/`Auto`/`Turbo` 与色点。
5. **无障碍与切 App**：Activity Context 直拉 `ACTION_ACCESSIBILITY_SETTINGS`，异常降级 `ACTION_SETTINGS`+Toast；无障碍服务加 `try/catch`+`connectedFlow`；`LaunchApp` 后等 800ms。

## 3. 验证证据账本
- **单测与 Lint**：**`[单测通过 140/140]`**（30+23+21+13+19+15+19）；全仓 `lintDebug` 0 error。
- **Debug APK**：**`[已编包未装机]`** `app/build/outputs/apk/debug/app-debug.apk`（`11.38 MB` / `11,931,054 bytes`，SHA-256：`ab980a053b238c9b0cac854f1ea48982fc177b9ab9f410b6c50b05ae529ff049`）。
- **M9–M16**：`[未开始]`；待双主力机复测验收。

## 4. 下一步与红线
- 复测 `0.1.2-p0-mchat-ui` 后进 P1 M9；禁改 `AGENTS.md`、`:core-contract`、`com.phoneuse.agent`、`D:\MobileChatAgent`；禁 `git push`/`git tag`。
