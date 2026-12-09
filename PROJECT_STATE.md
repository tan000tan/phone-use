# PROJECT_STATE.md — 交接快照

> **更新**：2026-12-10 | **阶段**：M8b 真机首测 5 项修复与 MChat UI 对标已编包，待双主力机复测

## 1. 基线快照
- `D:\projects\phone-use` | `com.phoneuse.agent` | `master` | `0.1.1-p0-fix1` (`2`) | 基线 `adbc944`

## 2. 本轮 5 项真机修复
1. **黑栏与键盘白块**：日夜 `NoActionBar` 主题 + `MainActivity` 边到边 + `adjustResize` + 顶栏 `statusBarsPadding()` + 输入坞单层 `navigationBarsPadding().imePadding()`。
2. **MChat UI 对标**：精修主题、聊天页、抽屉与 4 大二级页（`SecondaryPageTopBar`、20dp 卡片、26dp 输入胶囊、淡紫用户气泡）。
3. **返回键拦截**：`AppBackNavigator` + `BackHandler`（弹窗→抽屉→二级页→主页退出）。
4. **真机执行链路**：全 I/O 切 `Dispatchers.IO`；首家服务商自动绑 `PLANNER` + `/models` 一键绑定；前置校验 `PLANNER`/无障碍并透传真实错误；`AppPackageResolver` + `QUERY_ALL_PACKAGES` 支持中文 App 启动。
5. **DeepSeek 兼容**：`OpenAiCompatibleClient` 纯文本统一输出字符串 `content`。

## 3. 验证证据账本
- **单测与 Lint**：**`[单测通过 137/137]`**（27+23+21+13+19+15+19）；全仓 **`[lint 0 issue]`**。
- **Debug APK**：**`[已编包未装机]`** `app/build/outputs/apk/debug/app-debug.apk`（`11.35 MB` / `11,898,274 bytes`，SHA-256：`a3bd7444cb171169786f834a844e22fc066a166555d9664ac5dfd27383f922a2`）。
- **M9–M16**：`[未开始]`；待荣耀 500 Pro / 红米 K90 复测验收。

## 4. 下一步与红线
- 双主力机装机复测 `0.1.1-p0-fix1`，通过后进 P1 M9。
- 禁改 `AGENTS.md`、`:core-contract`、`com.phoneuse.agent`、`D:\MobileChatAgent`；禁 `git push`/`git tag`。
