# Phone Use 系统架构设计（ARCHITECTURE）

> **包名**：`com.phoneuse.agent`  
> **构建方式**：Gradle Kotlin DSL（`.kts`）9 模块化工程  
> **核心原则**：契约唯一真相源、单向依赖、安全门禁独立、零本地重算力

---

## 一、Gradle 多模块拓扑（9 模块）

| 模块名 | 职责定位 | 关键依赖约束 |
| :--- | :--- | :--- |
| `:app` | 应用入口、DI 装配、`AndroidManifest.xml`、前台保活宿主、受 `UI_SPEC.md` 约束的 Compose UI 与全局悬浮窗 | 仅订阅只读 `StateFlow` 与调用用例接口；**严禁**直调无障碍服务、网络客户端或数据库 |
| `:core-contract` | 全局唯一契约层（领域模型、窄腰接口、状态/错误枚举、`ActionIntent`、`SafetyDecision`） | **纯 Kotlin 模块**，零 Android UI/框架依赖，不依赖任何其他业务模块 |
| `:engine-safety` | 独立安全门禁（三档策略裁决、高危动作挂起审批、批准后重读屏防漂移校验、PII 脱敏、全局屏幕控制锁与双急停状态） | 仅依赖 `:core-contract` |
| `:engine-agent` | Agent 调度引擎（L1/L2/L3 三层路由、ReAct 主循环、死循环哈希熔断、步骤上限、P2 检查点恢复） | 依赖 `:core-contract`；仅输出 `ActionIntent`，必须经 `:engine-safety` 签发许可令牌 |
| `:engine-control` | 设备操控执行层（`AccessibilityService` 主通道、Shizuku 可选增强通道、辅助中文 IME 桥接、P1 Chrome CDP 脚本） | 依赖 `:core-contract`；仅在持有 `:engine-safety` 有效许可令牌时落盘执行动作 |
| `:engine-perception` | 屏幕感知与标注层（UI 树剪枝与 Token 压缩、端侧 Canvas 零算力 SoM 编号绘制、截屏与 `screenHash` 计算、`FLAG_SECURE` 检测） | 依赖 `:core-contract` |
| `:engine-llm` | 模型与语音接口层（OpenAI-Compatible 多端点路由、SSE 流式解析、`/models` 拉取、Tink Keystore 串行加密、P1 云端 STT、P2 Smart Fallback） | 依赖 `:core-contract` |
| `:engine-tools` | 工具与技能引擎（统一 `ToolRegistry`、`droid-mcp` 适配、按包名加载的 `SKILL.md` 解析器、P1 文件/通知工具） | 依赖 `:core-contract` |
| `:engine-memory` | 记忆与轨迹引擎（P2 Room + `requery/sqlite-android` FTS5、Markdown 长期记忆、上下文压缩、JSONL Trace 落盘） | 依赖 `:core-contract` |

---

## 二、跨层依赖铁律

1. **单向向下依赖**：所有业务引擎模块（`:engine-*`）仅向下依赖 `:core-contract`，引擎之间**严禁**互相直接依赖或形成循环依赖，跨引擎协作一律由 `:app` 装配或通过 `:core-contract` 窄腰接口注入。
2. **UI 与底层隔离**：`:app` 层的 Compose 页面与悬浮窗只能订阅只读 `StateFlow` 并触发用例方法，严禁在 UI 层直接调用 `AccessibilityService`、Ktor/OkHttp、Room 或 Tink Keystore。
3. **决策与执行物理分离（安全门禁前置）**：`:engine-agent` 只负责推理并输出 `ActionIntent`，**无权**直接调用 `:engine-control`；所有 `ActionIntent` 必须先提交给 `:engine-safety` 签发一次性 `SafetyPermitToken`（许可令牌），`:engine-control` 校验令牌有效且未被急停锁中断后方可执行。
4. **全局唯一屏幕控制锁与急停**：同一时刻全局只允许一个任务持有屏幕控制锁；悬浮窗一键急停或物理音量键连按触发时，立刻置位原子急停标志、取消协程作用域并释放控制锁，端到端响应时间目标 `< 200ms`。
5. **批准后重读屏防漂移（Re-Read After Approval）**：在 `AUTO` 模式下，当敏感动作被挂起等待用户审批时，记录 `capturedScreenHash`。用户点击“批准”后，系统必须重新采集当前屏幕 `ScreenSnapshot` 并比对 `screenHash`；若界面已漂移变化，则作废本次批准并重新进入安全评估，防止误点错页面。

---

## 三、四条窄腰契约（Narrow-Waist Interfaces）

所有核心能力通过 `:core-contract` 中的四条窄腰接口解耦（具体数据类定义见 `SCHEMA.md`）：

1. **`DeviceControlEngine`**：屏蔽无障碍、Shizuku、辅助 IME 与 Chrome CDP 的底层差异，统一接收 `(ActionIntent, SafetyPermitToken)` 并返回 `ActionResult`。
2. **`ScreenPerceptionEngine`**：统一负责采集当前页面快照 `ScreenSnapshot`（含 `isSecureFlag` 检测、`screenHash`、剪枝后的 `compressedUiTree`、可交互节点 `interactiveNodes` 及按需生成的端侧 Canvas SoM 标注图）。
3. **`ToolRegistry`**：统一注册与调度原生工具、`droid-mcp` 工具及标准 MCP 工具，暴露对齐 JSON Schema 的 `ToolSchema`（含 `isReadOnly` 与 `riskLevel` 元数据）。
4. **`SafetyGatekeeper`**：独立裁决接口，接收 `ActionIntent` 与当前 `ScreenSnapshot`，输出 `SafetyDecision`（`Allow(token)` / `RequireApproval(request)` / `Deny(reason)`），并管理急停锁与审批挂起队列。

---

## 四、L1 / L2 / L3 三层路由机制

为兼顾国内云端 API 成本、响应速度与复杂界面通过率，`:engine-agent` 采用三层渐进式路由：

1. **L1：`SKILL.md` 规则快路径（零视觉 Token）**
   - 命中条件：前台包名或任务关键词匹配已启用的 `SkillManifest`（如学习通、U校园、每日固定打卡）。
   - 执行方式：按技能预设步骤、选择器与规则直接生成 `ActionIntent` 或调用 `ToolRegistry`，几乎不消耗多模态视觉 Token，大幅提升网课与打卡稳定性。
2. **L2：压缩 UI 树文本决策（默认主路径）**
   - 命中条件：未命中 L1 技能，且 `ScreenSnapshot.interactiveNodes` 信息完整。
   - 执行方式：将剪枝脱敏后的结构化 UI 树文本发送给 `PLANNER` / `FAST` 文本模型，以极低 Token 成本完成导航、点击与文本输入决策。
3. **L3：云端 VLM + 端侧 SoM 标注兜底与人工接管**
   - 命中条件：UI 树节点为空/被混淆（如自绘 Canvas、部分 WebView、播放器控件），或 L2 连续多步状态哈希未变化触发升级。
   - 执行方式：`:engine-perception` 在端侧 Canvas 零算力绘制数字序号框（SoM, Set-of-Mark）并脱敏敏感区域后，提交给 `VISION` 模型定位目标序号或归一化坐标；若仍连续失败或遇到验证码/登录墙，触发 `AskUserTakeover` 交由用户接管。

---

## 五、荣耀 MagicOS / 红米 HyperOS 适配专题

1. **无障碍保活与自恢复**：
   - 两款国产系统均存在后台无障碍服务被冻结或清理的风险。P0 阶段通过前台常驻通知 + 引导用户关闭电池优化与开启自启动；P2 阶段结合可选 Shizuku 通道，实现无障碍服务异常断开时的毫秒级自动重拉起（参考 `Accessibility-Manager` 思路，待核验 LICENSE 后决定实现方式）。
2. **HyperOS 10 秒安全警告与敏感权限**：
   - 红米 HyperOS 开启无障碍或 USB/无线调试时存在倒计时警告与“允许受限制的设置”门槛，需在 P2 权限体检页提供分步直达引导。
3. **荣耀 MagicOS 悬浮窗与后台弹出界面**：
   - 需显式检测 `SYSTEM_ALERT_WINDOW` 与荣耀专属“后台弹出界面”权限，确保任务接管主屏幕及全局急停悬浮窗不被系统拦截。
4. **`FLAG_SECURE` 隐私护栏**：
   - 在密码输入页、银行支付页等标记 `FLAG_SECURE` 的窗口中，系统截屏返回黑屏或受限；`:engine-perception` 必须第一时间识别 `isSecureFlag = true` 并由 `:engine-safety` 强制拦截自动化操作，交还人工处理。

---

## 六、`UI_SPEC.md` 评审闸门

- **硬性闸门**：在 M0–M6 完成底座与纯逻辑引擎单测后，进入 **M7（UI 视觉与交互规格评审）**。
- 在 M7 阶段必须停止一切业务代码编写，与用户逐页讨论以下界面并冻结为 `UI_SPEC.md`：
  1. 独立流式聊天主界面（含语音输入入口、步骤卡片、人工接管交互）
  2. API 与 STT 模型配置页（Provider 管理、`/models` 拉取、角色分配）
  3. 三档安全门禁配置与敏感动作审批弹窗
  4. 全局悬浮窗三态（空闲/运行/挂起）与一键急停交互
  5. 技能/网课管理页（`SKILL.md` 开关与包名绑定）
  6. 荣耀 MagicOS / 红米 HyperOS 权限体检引导页
- 未形成冻结版 `UI_SPEC.md` 前，严禁编写 `:app` 正式 Compose UI 代码。
