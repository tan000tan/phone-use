# PROJECT_STATE.md — 交接快照

> **更新**：2026-12-10 | **阶段**：M8b（P0 UI 与悬浮窗）已验收编包，待进 **双主力机 P0 真机实测**

## 1. 基线快照
- `D:\projects\phone-use` | `com.phoneuse.agent` | `master` | `0.1.0-p0` (`1`) | 基线 `b0150e8`/`e643df5`

## 2. 已定案内容与代码指针
- **M1–M8a**：六大引擎、DI 容器、无障碍/悬浮窗宿主、原子 JSON 仓储、权限体检与三大 `ViewModel` 已定案。
- **M8b（P0 UI 与悬浮窗）**：`PhoneUseTheme`、`PhoneUseAppRoot`、6 大页面（`ChatScreen`/`ProviderSettingsScreen`/`SkillsScreen`/`PermissionsScreen`/`SafetyAndTriggerSettingsScreen`）、三态原生悬浮窗（`OverlayViews`/`FloatingOverlayService`）与高危审批弹窗（`ApprovalDialog`/`OverlayApprovalCardView`）。

## 3. 验证证据账本
- **M1–M8b**：**`[单测通过 130/130]`**（23+19+18+15+11+21+23）；全引擎 **`[lint 0 issue]`**，`:app` 0 error。
- **P0 Debug APK**：**`[已编包未装机]`** `app/build/outputs/apk/debug/app-debug.apk`（`11.7 MB` / `12,266,544 bytes`，SHA-256：`efafd8e31c401882d7ed13e4aef92013d9e47c039f5839e20fd6f46a078ce0cb`）。
- **M9–M16**：`[未开始]`；尚未在荣耀 500 Pro / 红米 K90 真机实测验收。

## 4. 已排除死路
- 禁中文/空格路径、`EncryptedSharedPreferences`、`objectbox`、本地重 AI、TTS、`GPL`/`AGPL`/`BUSL`、`datastore-preferences`、`mockwebserver`、`material-icons-extended`。

## 5. 未关闭问题
- 表 2 LICENSE 待核验；Shizuku AAR 待接入；待荣耀 500 Pro / 红米 K90 真机端到端实测。

## 6. 下一窗口推荐的唯一任务
- **荣耀 500 Pro / 红米 K90 真机 P0 闭环实测与缺陷收敛（验收通过后进入 P1 M9 `SKILL.md` 网课与打卡技能引擎）**。

## 7. 权限红线
- 禁改 `AGENTS.md`、`:core-contract`、`com.phoneuse.agent`、`D:\MobileChatAgent\env\`；禁改已验收引擎源码。