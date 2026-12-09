# SCHEMA.md — 核心契约与持久化模型（单一真相源）

> **所属模块**：`:core-contract`（领域模型与窄腰接口，纯 Kotlin，严禁引入 Android UI 或框架类）与 `:engine-memory`（Room 表结构设计）  
> **基准包名**：`com.phoneuse.agent.contract`  
> **铁律**：所有跨模块数据交换必须严格使用本文件定义的契约类型；任何字段增删改必须先更新本文件并同步修订单测。

---

## 一、模型与语音配置契约

> **凭据安全铁律**：`ProviderConfig` 与持久化 JSON/Room 中**严禁**出现任何明文 API Key。仅允许存储 `apiKeyAlias`，真实密文由 `:engine-llm` 通过 `tink-crypto/tink-java`（`AndroidKeyStore` + AES256-GCM 串行访问）按别名索引读写。

```kotlin
package com.phoneuse.agent.contract

enum class ModelRole {
    PLANNER,
    VISION,
    FAST,
    STT,
    EMBEDDING // P2 向量检索预留，P0/P1 保持可选
}

data class ProviderConfig(
    val id: String,
    val name: String,
    val baseUrl: String,
    val apiKeyAlias: String,
    val customHeaders: Map<String, String> = emptyMap(),
    val timeoutMs: Long = 30_000L,
    val enabled: Boolean = true
)

data class ModelProfile(
    val id: String,
    val providerId: String,
    val modelId: String,
    val role: ModelRole,
    val supportsVision: Boolean = false,
    val priority: Int = 0,
    val fallbackModelId: String? = null
)
```

---

## 二、屏幕感知契约

```kotlin
package com.phoneuse.agent.contract

data class RectBounds(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int
)

data class UiNodeCompact(
    val index: Int,
    val text: String? = null,
    val contentDesc: String? = null,
    val resourceId: String? = null,
    val className: String? = null,
    val bounds: RectBounds,
    val clickable: Boolean = false,
    val editable: Boolean = false,
    val scrollable: Boolean = false,
    val isSensitiveField: Boolean = false
)

data class ScreenSnapshot(
    val timestampMs: Long,
    val packageName: String,
    val activityName: String? = null,
    val screenHash: String,
    val isSecureFlag: Boolean = false,
    val compressedUiTree: String,
    val interactiveNodes: List<UiNodeCompact> = emptyList(),
    val annotatedScreenshotPath: String? = null
)
```

---

## 三、动作意图与执行结果契约

```kotlin
package com.phoneuse.agent.contract

enum class ControlChannel {
    ACCESSIBILITY,
    SHIZUKU,
    IME,
    CDP,
    TOOL
}

enum class SwipeDirection {
    UP, DOWN, LEFT, RIGHT
}

enum class ClipboardAction {
    READ, WRITE
}

enum class SystemActionType {
    EXPAND_NOTIFICATIONS,
    RECENT_APPS,
    ACQUIRE_WAKELOCK,
    RELEASE_WAKELOCK
}

sealed interface ActionIntent {
    data class Tap(
        val nodeIndex: Int? = null,
        val normalizedX: Float? = null,
        val normalizedY: Float? = null,
        val reason: String
    ) : ActionIntent

    data class LongPress(
        val nodeIndex: Int? = null,
        val normalizedX: Float? = null,
        val normalizedY: Float? = null,
        val durationMs: Long = 600L,
        val reason: String
    ) : ActionIntent

    data class Swipe(
        val direction: SwipeDirection? = null,
        val startX: Float? = null,
        val startY: Float? = null,
        val endX: Float? = null,
        val endY: Float? = null,
        val durationMs: Long = 350L,
        val reason: String
    ) : ActionIntent

    data class InputText(
        val nodeIndex: Int? = null,
        val text: String,
        val clearBeforeInput: Boolean = false,
        val submitAfterInput: Boolean = false,
        val reason: String
    ) : ActionIntent

    data class KeyEvent(
        val keyCode: Int,
        val reason: String
    ) : ActionIntent

    data class LaunchApp(
        val packageName: String,
        val reason: String
    ) : ActionIntent

    data class Wait(
        val durationMs: Long,
        val reason: String
    ) : ActionIntent

    data class InvokeTool(
        val toolName: String,
        val argumentsJson: String,
        val reason: String
    ) : ActionIntent

    data class ClipboardOp(
        val action: ClipboardAction,
        val text: String? = null,
        val reason: String
    ) : ActionIntent

    data class SystemAction(
        val action: SystemActionType,
        val reason: String
    ) : ActionIntent

    data class RequestVision(
        val reason: String
    ) : ActionIntent

    data class AskUserTakeover(
        val prompt: String,
        val reason: String
    ) : ActionIntent

    data class Finish(
        val summary: String
    ) : ActionIntent

    data class Abort(
        val reason: String
    ) : ActionIntent
}

data class ActionResult(
    val success: Boolean,
    val channelUsed: ControlChannel,
    val errorCode: String? = null,
    val message: String? = null,
    val durationMs: Long
)
```

---

## 四、三档安全策略与审批契约

```kotlin
package com.phoneuse.agent.contract

enum class SafetyMode {
    READ_ONLY,
    AUTO,
    TURBO
}

enum class RiskLevel {
    LOW,
    MEDIUM,
    HIGH,
    CRITICAL_FORBIDDEN
}

enum class ActionCategory {
    READ_SCREEN,
    NAVIGATE_OR_SCROLL,
    TEXT_INPUT,
    SEND_SOCIAL_MESSAGE,
    FILE_MODIFY_OR_DELETE,
    SYSTEM_SETTING_CHANGE,
    FORM_SUBMIT_OR_CONFIRM,
    PERMISSION_OR_AUTH_DIALOG,
    APP_INSTALL_OR_UNINSTALL,
    PAYMENT_OR_TRANSFER,
    PASSWORD_OR_AUTH,
    VERIFICATION_CODE_READ
}

typealias RiskCategory = ActionCategory

data class SafetyPolicy(
    val mode: SafetyMode = SafetyMode.AUTO,
    val approvalRequiredCategories: Set<ActionCategory> = setOf(
        ActionCategory.SEND_SOCIAL_MESSAGE,
        ActionCategory.FILE_MODIFY_OR_DELETE,
        ActionCategory.SYSTEM_SETTING_CHANGE,
        ActionCategory.FORM_SUBMIT_OR_CONFIRM,
        ActionCategory.PERMISSION_OR_AUTH_DIALOG,
        ActionCategory.APP_INSTALL_OR_UNINSTALL
    ),
    val forbiddenPackages: Set<String> = emptySet(),
    val maxStepsPerTask: Int = 40,
    val requireReReadAfterApproval: Boolean = true
)

data class SafetyPermitToken(
    val tokenId: String,
    val issuedAtMs: Long,
    val expectedScreenHash: String
)

data class ApprovalRequest(
    val requestId: String,
    val intent: ActionIntent,
    val riskReason: String,
    val capturedScreenHash: String,
    val previewText: String
)

sealed interface SafetyDecision {
    data class Allow(val token: SafetyPermitToken) : SafetyDecision
    data class RequireApproval(val request: ApprovalRequest) : SafetyDecision
    data class Deny(val reason: String) : SafetyDecision
}
```

---

## 五、技能与工具注册契约

```kotlin
package com.phoneuse.agent.contract

data class ToolSchema(
    val name: String,
    val description: String,
    val inputJsonSchema: String,
    val isReadOnly: Boolean,
    val riskLevel: RiskLevel
)

data class SkillManifest(
    val id: String,
    val targetPackages: List<String>,
    val triggerKeywords: List<String>,
    val markdownBody: String,
    val version: String,
    val maxStepsOverride: Int? = null, // 允许网课类技能配置 150–300 步覆盖全局默认上限
    val enabled: Boolean = true
)
```

---

## 六、任务状态、记忆与轨迹契约

```kotlin
package com.phoneuse.agent.contract

enum class TaskStatus {
    IDLE,
    RUNNING,
    WAITING_APPROVAL,
    WAITING_USER_TAKEOVER,
    COMPLETED,
    STOPPED_BY_EMERGENCY,
    FAILED
}

data class TaskRunState(
    val taskId: String,
    val goal: String,
    val status: TaskStatus,
    val stepCount: Int,
    val lastScreenHash: String? = null,
    val checkpointJson: String? = null,
    // 仅允许记录非绝对禁区（排除支付/密码/验证码/FLAG_SECURE）的本任务临时免问授权
    val sessionExemptedCategories: Set<RiskCategory> = emptySet()
)

enum class MemoryTier {
    CORE,
    RECALL,
    ARCHIVAL
}

data class MemoryRecord(
    val id: String,
    val tier: MemoryTier,
    val content: String,
    val tags: List<String> = emptyList(),
    val updatedAt: Long,
    val markdownPath: String? = null
)

enum class TracePhase {
    PERCEIVE,
    ROUTE_L1_SKILL,
    ROUTE_L2_TREE,
    ROUTE_L3_VLM,
    SAFETY_CHECK,
    EXECUTE,
    ERROR
}

data class ExecutionTraceEvent(
    val traceId: String,
    val taskId: String,
    val stepIndex: Int,
    val phase: TracePhase,
    val summary: String,
    val decision: String,
    val durationMs: Long,
    val timestampMs: Long
)
```

---

## 七、四条窄腰接口契约

```kotlin
package com.phoneuse.agent.contract

interface ScreenPerceptionEngine {
    suspend fun captureSnapshot(includeSoMAnnotation: Boolean = false): ScreenSnapshot
}

interface SafetyGatekeeper {
    suspend fun evaluate(intent: ActionIntent, snapshot: ScreenSnapshot, stepCount: Int): SafetyDecision
    suspend fun verifyPostApproval(request: ApprovalRequest, currentSnapshot: ScreenSnapshot): SafetyDecision
    fun triggerEmergencyStop(source: String)
    fun isEmergencyStopped(): Boolean
    fun resetEmergencyStop()
}

interface DeviceControlEngine {
    suspend fun execute(intent: ActionIntent, token: SafetyPermitToken): ActionResult
}

interface ToolRegistry {
    fun listTools(readOnlyOnly: Boolean = false): List<ToolSchema>
    suspend fun invoke(toolName: String, argumentsJson: String, token: SafetyPermitToken): ActionResult
}
```

---

## 八、Room 表结构与 FTS5 索引设计（P2 `:engine-memory`）

底层通过 `requery/sqlite-android` 提供统一的 SQLite 3.50+ 与 FTS5 支持，由 Room 托管以下核心表：

1. **`task_runs`（任务运行与断点表）**
   - 主键：`task_id TEXT PRIMARY KEY`
   - 字段：`goal TEXT NOT NULL`, `status TEXT NOT NULL`, `step_count INTEGER NOT NULL`, `last_screen_hash TEXT`, `checkpoint_json TEXT`, `updated_at INTEGER NOT NULL`
   - 索引：`idx_task_runs_status_updated (status, updated_at DESC)`，用于快速恢复未完成或中断任务。

2. **`memory_records`（长期记忆主表）**
   - 主键：`id TEXT PRIMARY KEY`
   - 字段：`tier TEXT NOT NULL`, `content TEXT NOT NULL`, `tags_json TEXT NOT NULL`, `updated_at INTEGER NOT NULL`, `markdown_path TEXT`
   - 索引：`idx_memory_tier_updated (tier, updated_at DESC)`，支持 Core 记忆全量加载与 Recall 时间窗检索。

3. **`memory_records_fts`（FTS5 全文检索虚表）**
   - 定义：`CREATE VIRTUAL TABLE memory_records_fts USING fts5(content, tags_text, content='memory_records', content_rowid='rowid', tokenize='unicode61')`
   - 触发器：建立 `AFTER INSERT / UPDATE / DELETE` 同步触发器，确保 `MemoryRecord` 变更实时同步至 FTS5 索引，实现零本地 Embedding 模型下的毫秒级关键词召回。

4. **`execution_traces`（执行轨迹索引表，配合本地 JSONL 归档）**
   - 主键：`trace_id TEXT PRIMARY KEY`
   - 字段：`task_id TEXT NOT NULL`, `step_index INTEGER NOT NULL`, `phase TEXT NOT NULL`, `summary TEXT NOT NULL`, `decision TEXT NOT NULL`, `duration_ms INTEGER NOT NULL`, `timestamp_ms INTEGER NOT NULL`
   - 索引：`idx_traces_task_step (task_id, step_index ASC)`，支持按任务顺序回放与导出 `.jsonl` 文件。
