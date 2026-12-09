# OPEN_SOURCE_AUDIT.md — Phase 0 全生态 A–I 开源台账

> **用途**：固化 `Phone Use` 项目可复用开源资产的许可证边界与使用方式。  
> **铁律**：本台账严格遵循 `AGENTS.md` 许可证红线；未核验 `LICENSE` 原文的仓库在核验前严禁复制任何源码；`GPL` / `AGPL` / `BUSL` 严禁复制源码。

---

## 表 1：已核验 Apache-2.0 / MIT 优先集成或摘取池

| 仓库 | 许可证 | 核心可复用价值 | 集成/摘取约束与注意事项 |
| :--- | :--- | :--- | :--- |
| `imoonkey/closepaw` | Apache-2.0 | ReAct + 子 Agent 调度、Smart Capsule 悬浮胶囊、按包名加载 `SKILL.md`、Shizuku + Chrome CDP `browser_script`、`FLAG_SECURE` 护栏、Markdown 记忆与 Trace | 重点参考/摘取模块设计，剥离不匹配本项目的 UI 与重依赖 |
| `YaKtoTo/LLDroid` | Apache-2.0 | UI 树默认 + 按需视觉/OCR 工具、多 Provider `/models` 拉取与视觉标记、长按悬浮球急停、步骤上限控制 | 可摘取悬浮球急停与步数熔断机制 |
| `stixez/droid-mcp` | Apache-2.0 | 160+ Android 原生工具 SDK、`readOnly` 只读开关、`confirmToolCalls` 审批、`guide_user` 人工引导 | P1 阶段集成进 `:engine-tools` 的 `ToolRegistry` |
| `RikkaApps/Shizuku-API` | MIT / Apache-2.0 | 免 Root 无线调试高权限增强通道 | 作为 `:engine-control` 可选增强依赖，必须优雅降级 |
| `zai-org/Open-AutoGLM` | Apache-2.0 | 中文 App 提示词工程、归一化坐标体系、人工接管协议 | README 注研究学习，仅借鉴提示词规范与坐标协议 |
| `JetBrains/koog` | Apache-2.0 | Kotlin Agent 图工作流、断点持久化、上下文压缩、MCP 支持 | 引入前需实测 Android APK 体积增量与 Kotlin 版本门槛 |
| `JASIM0021/AndroMolt` | MIT | 原生 Android 无障碍规划循环对照实现 | 用于无障碍事件循环与状态机设计对照 |
| `google-research/android_world` | Apache-2.0 | 动作原语定义与 UI 树节点过滤规范 | 用于对齐 `ActionIntent` 与 `:engine-perception` 剪枝规则 |
| `Minis233/miniichat` | MIT | Compose + Ktor + DataStore 多 Provider 配置（含 DeepSeek / 硅基流动 / 自定义）、`/models` 拉取、自定义 Header/Body、SSE 流式停止 | 可直接摘取多端点配置模型与 SSE 取消逻辑 |
| `tddworks/openai-kotlin` | Apache-2.0 | Ktor CIO + Flow、运行时动态 Lambda 注入 Key/BaseUrl、`OpenAIGateway` | `:engine-llm` 首选客户端骨架 |
| `aallam/openai-kotlin` | MIT | 成熟的 Kotlin OpenAI 客户端库 | 作为 `tddworks/openai-kotlin` 的备选方案 |
| `requery/sqlite-android` | Apache-2.0 | 统一 Android 各版本 SQLite 3.50+ 内核并原生支持 FTS5 挂接 Room | P2 `:engine-memory` 全文检索底座 |
| `asg017/sqlite-vec` | MIT OR Apache-2.0 | 轻量向量检索扩展 | P2 可选配合云端 Embedding 使用；**P0 严禁引入 NDK** |
| `mem0ai/mem0` | Apache-2.0 | 记忆抽取、去重与合并逻辑 | P2 将核心抽取/合并策略移植为 Kotlin 纯逻辑 |
| `letta-ai/letta` | Apache-2.0 | Core / Recall / Archival 分层记忆模型 | P2 移植分层记忆数据结构与调度思路 |
| `modelcontextprotocol/kotlin-sdk` | MIT | 官方 MCP Kotlin SDK | P1 `:engine-tools` 对接标准 MCP Server |
| `gkonovalov/android-vad` | MIT | 极轻 WebRTC VAD 录音断句 | P1 语音输入断句，零重型 AI 算力 |
| `rizukirr/audx-android` | MIT | 可选音频降噪库 | P1 弱噪环境下可选增强，按体积评估是否引入 |
| `tink-crypto/tink-java` | Apache-2.0 | `AndroidKeystore` + AES256-GCM 凭据加密（替代已废弃的 `EncryptedSharedPreferences`） | **强制要求**：必须对 Keystore 访问做单线程/Mutex 串行化以防并发异常 |
| `open-telemetry/opentelemetry-android` | Apache-2.0 | Trace / Span 结构化数据结构参考 | P2 参考其 Span 字段设计本地 JSONL Trace |

---

## 表 2：待 Phase 1 核验 LICENSE 原文候选池（核验前严禁复制源码）

> **强制规则**：以下仓库尚未完成 `LICENSE` 文件原文人工核验，在更新本表状态为“已核验”前，**严禁**复制或改写其中任何一行代码。

| 仓库 | 拟参考能力 | 当前核验状态 |
| :--- | :--- | :--- |
| `Kamruzzaman-Milton/Accessibility-Manager` | HyperOS 绕过 10 秒警告恢复无障碍服务的机制 | 待核验 LICENSE 原文 |
| `senzhk/ADBKeyBoard` | 辅助中文输入法（IME）接收文本广播并落字 | 待核验 LICENSE 原文 |
| `SuperMonster003/AutoJs6` | `ui_wait_for` 等待原语与控件选择器诊断思路 | 待核验 LICENSE 原文 |
| `Exorust/opencyclone` | 截屏 + SoM 标注及审批后重读屏流程 | 待核验 LICENSE 原文 |
| `JMAN730/opendroid` | 多模型 Smart Fallback 与 4 层记忆设计 | 待核验 LICENSE 原文 |
| `RobinHeZtto/Open-AutoGLM-Android` | 120+ 国内 App 包名映射表与智谱/百炼适配 | 待核验 LICENSE 原文 |
| `xinzezhu/Open-AutoGLM-Android` | 国内 App 包名表与百炼/智谱端点适配对照 | 待核验 LICENSE 原文 |
| `MadeAgents/mobile-use` | 分层反思（Hierarchical Reflection）机制 | 待核验 LICENSE 原文 |
| `ZenthXSin/Vicky` | 多档权限模式抽象 | 待核验 LICENSE 原文 |
| `shubham0204/OnDevice-RAG-Android` | PDF/DOCX 文档分块逻辑（**必须剔除本地 ONNX**） | 待核验 LICENSE 原文 |
| `judemanutd/AutoStarter` | 国产 ROM 自启动设置页跳转引导 | 待核验 LICENSE 原文 |
| `Micheal-Reber/PocketDiary` | 国产 ROM 电池白名单与后台保活引导 | 待核验 LICENSE 原文 |

---

## 表 3：仅限算法/交互思路参考池（严禁复制源码）

> **强制规则**：以下仓库因许可证传染性（GPL/AGPL）或语言栈差异（Python），**绝对禁止**复制任何源码，仅限学习其论文/文档/交互设计思路并由我方完全独立用 Kotlin 编写。

| 仓库 | 许可证 / 栈 | 仅限参考的设计思路 |
| :--- | :--- | :--- |
| `gkd-kit/gkd` | GPL-3.0 | 快照规则匹配与高效率无障碍节点过滤思路 |
| `danielealbano/android-remote-control-mcp` | GPL-3.0-or-later | 远程控制 MCP 工具分类与错误码设计 |
| `rikkahub/rikkahub` | AGPL-3.0 | 移动端多模型聊天交互细节与流式渲染体验 |
| `Open-Less/openless` | 2.0 为 AGPL-3.0-only | 仅参考国内主流云端 ASR/STT 接口统一抽象设计 |
| `j3soon/whisper-to-input` | GPL-3.0 | 语音输入按键交互状态机 |
| `X-PLUG/MobileAgent` | MIT (Python) | ToolCUA 工具调用与 GUI-Critic 自我反思思路 |
| `microsoft/OmniParser` | MIT (Python) | 结构化屏幕元素 JSON 描述格式 |
| `TencentQQGYLab/AppAgent` | MIT (Python) | 网格兜底定位与探索沉淀操作文档思路 |
| `droidrun/mobilerun-portal` | AGPL | 无障碍树与屏幕状态序列化参考 |

---

## 表 4：明确排除池（绝对禁止引入）

| 仓库 / 组件 | 排除原因 |
| :--- | :--- |
| `Core-Mate/OpenGUI` | 采用 `BUSL-1.1` 商业源码许可证，存在合规风险 |
| `Linoleic/VirtualStage` | 依赖 Root + LSPosed 且为 `GPL-3.0`，违反免 Root 与许可证红线 |
| `voiceping-ai/android-offline-transcribe` | 本地重型离线语音模型，违反“零本地重算力”原则 |
| `Ninnix/lokey` | 本地重型推理方案，违反端侧轻量化定位 |
| `objectbox/objectbox-java` | 底层原生二进制库存在独立闭源/商业许可约束 |
| `EncryptedSharedPreferences` | Google 官方已废弃（Deprecated），由 `tink-crypto/tink-java` 替代 |
