# ROADMAP.md — 原子微里程碑与机器验收标准

> **原则**：每个里程碑必须在 1–2 个单任务窗口内闭合；严格遵循“先基线核验 → 单测先行 → 最小改动 → 机器验证”闭环。  
> **进度状态**：当前处于 30% 前期规划阶段（Docs Before Code），M7 文档规格已冻结（`UI_SPEC.md`），M0–M6 及 M8–M16 代码与编译里程碑全部为 `[未开始]`。

---

## 阶段一：P0 底座与纯逻辑引擎（M0–M6）

### M0：底座空仓冒烟
- **目标**：初始化 9 模块最小 Gradle Kotlin DSL（`.kts`）空工程与 `gradle/libs.versions.toml` 版本目录，验证 Windows 11 下 `D:\projects\phone-use` 编译零报错。
- **允许修改模块**：根 `settings.gradle.kts`、`build.gradle.kts`、`gradle/libs.versions.toml` 及 9 个模块的最小 `build.gradle.kts` / `AndroidManifest.xml` 占位。
- **前置依赖**：本机安装 AGP 兼容 JDK 17/21 与 Android SDK，审核通过规划文档。
- **机器验收命令**：
  - `.\gradlew.bat tasks --no-daemon`
  - `.\gradlew.bat lintDebug assembleDebug`

### M1：契约冻结（`:core-contract`）
- **目标**：实现 `SCHEMA.md` 定义的全部纯 Kotlin 数据模型、枚举、密封接口与 4 条窄腰接口，并编写边界与序列化单测。
- **允许修改模块**：`:core-contract`。
- **前置依赖**：M0。
- **机器验收命令**：
  - `.\gradlew.bat :core-contract:test`
  - `.\gradlew.bat lintDebug`

### M2：安全门禁引擎（`:engine-safety`）
- **目标**：实现三档策略裁决（`READ_ONLY` / `AUTO` / `TURBO`）、高危动作挂起审批、批准后 `screenHash` 漂移拦截（`verifyPostApproval`）、PII 脱敏、全局屏幕控制锁与双急停状态机。
- **允许修改模块**：`:engine-safety`（仅在发现契约缺失时经批准微调 `:core-contract`）。
- **前置依赖**：M1。
- **机器验收命令**：
  - `.\gradlew.bat :engine-safety:testDebugUnitTest`
  - `.\gradlew.bat :engine-safety:lintDebug`

### M3：模型与凭据引擎（`:engine-llm`）
- **目标**：实现 Tink（`AndroidKeyStore` + AES256-GCM 串行访问）加密存储、OpenAI-Compatible 多端点配置、`/models` 拉取与 SSE 流式解析及取消逻辑。
- **允许修改模块**：`:engine-llm`。
- **前置依赖**：M1。
- **机器验收命令**：
  - `.\gradlew.bat :engine-llm:testDebugUnitTest`（基于 `MockWebServer`，严禁发真实收费请求）
  - `.\gradlew.bat :engine-llm:lintDebug`

### M4：感知与标注引擎（`:engine-perception`）
- **目标**：实现 UI 树剪枝与 Token 压缩、状态哈希（`screenHash`）计算、敏感输入框脱敏、`FLAG_SECURE` 识别与端侧 Canvas 零算力 SoM 编号绘制。
- **允许修改模块**：`:engine-perception`。
- **前置依赖**：M1。
- **机器验收命令**：
  - `.\gradlew.bat :engine-perception:testDebugUnitTest`
  - `.\gradlew.bat :engine-perception:lintDebug`

### M5：双通道操控引擎（`:engine-control`）
- **目标**：实现 `AccessibilityService` 基础动作执行器、节点设值优先 + 辅助中文 IME 兜底桥接，以及可选 Shizuku 增强通道适配器（未授权时优雅降级）。
- **允许修改模块**：`:engine-control`。
- **前置依赖**：M1、M2（校验 `SafetyPermitToken`）。
- **机器验收命令**：
  - `.\gradlew.bat :engine-control:testDebugUnitTest`
  - `.\gradlew.bat :engine-control:lintDebug`

### M6：Agent 调度引擎（`:engine-agent`）
- **目标**：实现 ReAct 状态机、L2 UI 树默认决策 → L3 云端 VLM + SoM 升级路由、连续同状态哈希死循环熔断与步骤上限控制。
- **允许修改模块**：`:engine-agent`。
- **前置依赖**：M1–M5。
- **机器验收命令**：
  - `.\gradlew.bat :engine-agent:testDebugUnitTest`
  - `.\gradlew.bat :engine-agent:lintDebug`

---

## 阶段二：独立硬闸门与 P0 真机闭环（M7–M8）

### M7：UI 视觉与交互规格评审（硬闸门 — 严禁编码）
- **文档规格状态**：`[已完成文档冻结 -> UI_SPEC.md]`（注：M8 正式 UI 代码实现仍为 `[未开始]`）。
- **目标**：**停止所有业务代码编写**，与用户逐页讨论并冻结 `UI_SPEC.md`，覆盖：流式聊天主界面、API/STT 配置页、三档安全与审批弹窗、全局悬浮窗三态与急停、技能/网课管理页、荣耀/红米权限体检页。
- **允许修改文件**：仅 `UI_SPEC.md` 与 `PROJECT_STATE.md`。
- **前置依赖**：M6 通过。
- **验收标准**：用户书面确认冻结 `UI_SPEC.md`。

### M8：P0 UI 实现与双主力机真机验收
- **目标**：严格按冻结的 `UI_SPEC.md` 实现 `:app` DI 装配、前台保活宿主、聊天主界面、配置页、审批弹窗、悬浮窗与物理音量键连按急停，并在荣耀 500 Pro 与红米 K90 完成 P0 最小闭环真机实测。
- **允许修改模块**：`:app`。
- **前置依赖**：M7 冻结。
- **机器验收命令**：
  - `.\gradlew.bat lintDebug testDebugUnitTest assembleDebug`
  - 真机安装实测清单（记录于 `PROJECT_STATE.md`）。

---

## 阶段三：P1 场景深化与工具扩展（M9–M12）

### M9：`SKILL.md` 技能引擎与网课/打卡包
- **目标**：在 `:engine-tools` 实现按包名自动加载的 `SKILL.md` 解析器与 L1 快路径，优先交付**学习通**、**U校园**网课与每日打卡技能包。
- **允许修改模块**：`:engine-tools`、`:engine-agent`（接入 L1 路由）、`:app`（技能管理页对接）。
- **机器验收命令**：`.\gradlew.bat lintDebug testDebugUnitTest assembleDebug`

### M10：`droid-mcp` 与标准 MCP `ToolRegistry`
- **目标**：集成 `stixez/droid-mcp`（Apache-2.0）与 `modelcontextprotocol/kotlin-sdk`，完善文件整理、通知收集归纳与系统辅助工具。
- **允许修改模块**：`:engine-tools`、`:app`（工具授权接入）。
- **机器验收命令**：`.\gradlew.bat lintDebug testDebugUnitTest assembleDebug`

### M11：Shizuku + Chrome CDP 浏览器脚本引擎
- **目标**：在开启 Shizuku 后解锁手机 Chrome 浏览器 CDP DOM 级脚本自动化能力。
- **允许修改模块**：`:engine-control`、`:engine-tools`。
- **机器验收命令**：`.\gradlew.bat lintDebug testDebugUnitTest assembleDebug`

### M12：WebRTC VAD + 自填云端 STT 语音转文字
- **目标**：集成 `gkonovalov/android-vad`（MIT）断句与 `:engine-llm` 自填国内云端 STT 接口，接入聊天页语音发任务入口（明确不做 TTS）。
- **允许修改模块**：`:engine-llm`、`:app`。
- **机器验收命令**：`.\gradlew.bat lintDebug testDebugUnitTest assembleDebug`

---

## 阶段四：P2 记忆、鲁棒性与国产 ROM 自愈（M13–M16）

### M13：Room + `sqlite-android` FTS5 + Markdown 长期记忆
- **目标**：实现 `:engine-memory` Core/Recall/Archival 分层记忆、FTS5 全文检索、Readable Markdown 同步与上下文自动摘要压缩。
- **允许修改模块**：`:engine-memory`、`:engine-agent`。
- **机器验收命令**：`.\gradlew.bat lintDebug testDebugUnitTest assembleDebug`

### M14：多模型 Smart Fallback 与长任务断点恢复
- **目标**：实现主模型限流/超时自动降级备选模型，以及异常中断后基于 `TaskRunState.checkpointJson` 的断点续跑。
- **允许修改模块**：`:engine-llm`、`:engine-agent`、`:engine-memory`。
- **机器验收命令**：`.\gradlew.bat lintDebug testDebugUnitTest assembleDebug`

### M15：荣耀 MagicOS / 红米 HyperOS 权限体检与 Shizuku 自恢复
- **目标**：实现自启动、电池白名单、悬浮窗、后台弹出与无障碍状态体检引导页，及开启 Shizuku 后的无障碍毫秒级自动恢复。
- **允许修改模块**：`:engine-control`、`:app`。
- **机器验收命令**：`.\gradlew.bat lintDebug testDebugUnitTest assembleDebug`

### M16：JSONL Trace 回放导出与综合压力回归测试
- **目标**：实现本地 `.jsonl` 执行轨迹记录、回放视图与导出，完成全量回归与双主力机长稳测试。
- **允许修改模块**：`:engine-memory`、`:app`。
- **机器验收命令**：`.\gradlew.bat lintDebug testDebugUnitTest assembleDebug`
