package com.phoneuse.agent.ui.settings

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.phoneuse.agent.contract.ModelProfile
import com.phoneuse.agent.contract.ModelRole
import com.phoneuse.agent.contract.ProviderConfig
import com.phoneuse.agent.engine.llm.ExportMode
import com.phoneuse.agent.engine.llm.ImportConflictPolicy
import com.phoneuse.agent.engine.llm.ProviderPresetId
import com.phoneuse.agent.engine.llm.ProviderPresets
import com.phoneuse.agent.state.SettingsUiState
import com.phoneuse.agent.ui.components.HairlineCard
import com.phoneuse.agent.ui.components.MChatPrimaryButton
import com.phoneuse.agent.ui.components.MonochromeOutlinedButton
import com.phoneuse.agent.ui.components.SecondaryPageTopBar
import com.phoneuse.agent.ui.theme.AppIcons
import com.phoneuse.agent.ui.theme.LocalPhoneUsePalette
import kotlinx.coroutines.launch
import java.nio.charset.StandardCharsets
import java.util.UUID

/**
 * 纯 Kotlin 辅助判定：检测当前模型名是否不在拉取到的列表里并给出首选替换模型。
 */
object SingleApiModelHelper {
    fun findSuggestedReplacement(
        currentModelId: String,
        fetchedModelIds: List<String>
    ): String? {
        if (fetchedModelIds.isEmpty()) return null
        val trimmed = currentModelId.trim()
        if (trimmed.isNotEmpty() && fetchedModelIds.any { it == trimmed }) return null
        return fetchedModelIds.first()
    }
}

/**
 * API 与模型配置页（单 API 极简优先 + 默认折叠高级多角色分流/双机互导）：
 * - 默认仅展示单一主配置卡：预设快速填充 / Base URL / API Key / 模型名称（支持一键拉取与不匹配提醒）/ 保存并测试；
 * - 保存后自动同步绑定至 `PLANNER`、`VISION`、`FAST`，无需任何额外绑定按钮即可立即可用；
 * - 多 Provider、分角色独立绑定与双机本地互导统一折叠在底部「高级配置」内。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ProviderSettingsScreen(
    uiState: SettingsUiState,
    onBack: () -> Unit,
    onSaveSingleApiAndTest: (
        providerId: String,
        providerName: String,
        baseUrl: String,
        rawApiKey: String?,
        modelId: String
    ) -> Unit,
    onFetchModelsForDraft: (
        providerId: String,
        providerName: String,
        baseUrl: String,
        rawApiKey: String?
    ) -> Unit,
    onSaveProvider: (ProviderConfig, String?) -> Unit,
    onDeleteProvider: (String) -> Unit,
    onSaveModelProfile: (ModelProfile) -> Unit,
    onDeleteModelProfile: (String) -> Unit,
    onFetchModels: (String) -> Unit,
    onTestConnection: (String, String?) -> Unit,
    onQuickBindModel: (String, String, ModelRole) -> Unit,
    onGenerateExportPayload: suspend (ExportMode, String?) -> String,
    onImportConfig: (String, String?, ImportConflictPolicy) -> Unit,
    onClearError: () -> Unit
) {
    val palette = LocalPhoneUsePalette.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val primaryProvider = uiState.providers.firstOrNull()
    val primaryPlanner = uiState.models
        .filter { it.role == ModelRole.PLANNER }
        .maxByOrNull { it.priority }
    val defaultPreset = remember { ProviderPresets.find(ProviderPresetId.DEEPSEEK) }

    val primaryProviderId = primaryProvider?.id ?: "prov_primary"
    var selectedPresetId by remember { mutableStateOf(ProviderPresetId.DEEPSEEK) }
    var providerName by remember { mutableStateOf(primaryProvider?.name ?: defaultPreset.displayName) }
    var baseUrl by remember { mutableStateOf(primaryProvider?.baseUrl ?: defaultPreset.defaultBaseUrl) }
    var apiKeyInput by remember { mutableStateOf("") }
    var modelName by remember { mutableStateOf(primaryPlanner?.modelId ?: defaultPreset.defaultModelId) }
    var initializedFromRepo by remember { mutableStateOf(primaryProvider != null || primaryPlanner != null) }

    LaunchedEffect(primaryProvider?.id, primaryProvider?.baseUrl, primaryPlanner?.modelId) {
        if (!initializedFromRepo && (primaryProvider != null || primaryPlanner != null)) {
            primaryProvider?.let {
                providerName = it.name
                baseUrl = it.baseUrl
            }
            primaryPlanner?.let {
                modelName = it.modelId
            }
            initializedFromRepo = true
        }
    }

    var advancedExpanded by remember { mutableStateOf(false) }
    var embeddingExpanded by remember { mutableStateOf(false) }
    var editingProvider by remember { mutableStateOf<ProviderConfig?>(null) }
    var showAddProviderDialog by remember { mutableStateOf(false) }
    var bindingRoleTarget by remember { mutableStateOf<ModelRole?>(null) }

    var pendingExportMode by remember { mutableStateOf<ExportMode?>(null) }
    var pendingExportPassphrase by remember { mutableStateOf<String?>(null) }
    var showExportPassphraseDialog by remember { mutableStateOf(false) }
    var pendingImportPayload by remember { mutableStateOf<String?>(null) }
    var showImportDialog by remember { mutableStateOf(false) }
    var transferStatusMessage by remember { mutableStateOf<String?>(null) }

    val hasLocalDialog = showAddProviderDialog ||
        editingProvider != null ||
        bindingRoleTarget != null ||
        showExportPassphraseDialog ||
        (showImportDialog && pendingImportPayload != null)

    BackHandler(enabled = hasLocalDialog) {
        when {
            showAddProviderDialog || editingProvider != null -> {
                showAddProviderDialog = false
                editingProvider = null
            }
            bindingRoleTarget != null -> bindingRoleTarget = null
            showExportPassphraseDialog -> showExportPassphraseDialog = false
            showImportDialog -> {
                showImportDialog = false
                pendingImportPayload = null
            }
        }
    }

    val safCreateDocLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri: Uri? ->
        val mode = pendingExportMode ?: return@rememberLauncherForActivityResult
        val pass = pendingExportPassphrase
        pendingExportMode = null
        pendingExportPassphrase = null
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            runCatching {
                val jsonPayload = onGenerateExportPayload(mode, pass)
                context.contentResolver.openOutputStream(uri)?.use { out ->
                    out.write(jsonPayload.toByteArray(StandardCharsets.UTF_8))
                } ?: error("无法打开导出文件输出流")
            }.onSuccess {
                transferStatusMessage = if (mode == ExportMode.ENCRYPTED) {
                    "已加密导出完整配置（含密钥）至本地文件"
                } else {
                    "已脱敏导出结构配置（不含 API Key）至本地文件"
                }
            }.onFailure { ex ->
                transferStatusMessage = "导出失败：${ex.message}"
            }
        }
    }

    val safOpenDocLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        runCatching {
            context.contentResolver.openInputStream(uri)?.use { input ->
                input.readBytes().toString(StandardCharsets.UTF_8)
            } ?: error("无法读取导入文件")
        }.onSuccess { rawJson ->
            pendingImportPayload = rawJson
            showImportDialog = true
        }.onFailure { ex ->
            transferStatusMessage = "读取文件失败：${ex.message}"
        }
    }

    if (showAddProviderDialog || editingProvider != null) {
        ProviderEditorDialog(
            initialProvider = editingProvider,
            maskedExistingKey = editingProvider?.let { uiState.maskedKeys[it.apiKeyAlias] },
            onDismiss = {
                showAddProviderDialog = false
                editingProvider = null
            },
            onConfirmSave = { config, rawKey ->
                onSaveProvider(config, rawKey)
                showAddProviderDialog = false
                editingProvider = null
            }
        )
    }

    bindingRoleTarget?.let { role ->
        ModelBindingDialog(
            role = role,
            providers = uiState.providers,
            existingModels = uiState.models,
            fetchedModels = uiState.fetchedModels.map { it.id },
            onDismiss = { bindingRoleTarget = null },
            onSaveProfile = { profile ->
                onSaveModelProfile(profile)
                bindingRoleTarget = null
            }
        )
    }

    if (showExportPassphraseDialog) {
        var passphrase by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showExportPassphraseDialog = false },
            containerColor = palette.card,
            shape = RoundedCornerShape(20.dp),
            title = { Text("设置本地加密口令", color = palette.textPrimary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("将使用 PBKDF2 + Tink AES-GCM 对包含完整 API Key 的配置加密打包。", color = palette.textSecondary, fontSize = 12.5.sp)
                    OutlinedTextField(
                        value = passphrase,
                        onValueChange = { passphrase = it },
                        label = { Text("临时迁移口令") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                TextButton(
                    enabled = passphrase.isNotBlank(),
                    onClick = {
                        showExportPassphraseDialog = false
                        pendingExportMode = ExportMode.ENCRYPTED
                        pendingExportPassphrase = passphrase
                        safCreateDocLauncher.launch("phone-use-encrypted-config.json")
                    }
                ) {
                    Text("选择保存位置", color = palette.accent, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showExportPassphraseDialog = false }) {
                    Text("取消", color = palette.textSecondary)
                }
            }
        )
    }

    if (showImportDialog && pendingImportPayload != null) {
        var passphrase by remember { mutableStateOf("") }
        var conflictPolicy by remember { mutableStateOf(ImportConflictPolicy.OVERWRITE) }
        val looksEncrypted = pendingImportPayload!!.contains("\"ENCRYPTED\"")
        AlertDialog(
            onDismissRequest = {
                showImportDialog = false
                pendingImportPayload = null
            },
            containerColor = palette.card,
            shape = RoundedCornerShape(20.dp),
            title = { Text("导入双机配置文件", color = palette.textPrimary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (looksEncrypted) {
                        OutlinedTextField(
                            value = passphrase,
                            onValueChange = { passphrase = it },
                            label = { Text("解密口令") },
                            singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                            modifier = Modifier.fillMaxWidth()
                        )
                    } else {
                        Text("检测到脱敏配置文件（不含 API Key），导入后需补填密钥。", color = palette.textSecondary, fontSize = 12.5.sp)
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(
                            ImportConflictPolicy.OVERWRITE to "覆盖同名配置",
                            ImportConflictPolicy.SKIP_EXISTING to "跳过已有配置"
                        ).forEach { (policy, label) ->
                            FilterChip(
                                selected = conflictPolicy == policy,
                                onClick = { conflictPolicy = policy },
                                label = { Text(label, fontSize = 12.sp) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = palette.accent,
                                    selectedLabelColor = palette.onPrimaryAction
                                )
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val json = pendingImportPayload!!
                    showImportDialog = false
                    pendingImportPayload = null
                    onImportConfig(json, passphrase.takeIf { looksEncrypted }, conflictPolicy)
                }) {
                    Text("执行导入", color = palette.accent, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    showImportDialog = false
                    pendingImportPayload = null
                }) {
                    Text("取消", color = palette.textSecondary)
                }
            }
        )
    }

    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedContainerColor = palette.field,
        unfocusedContainerColor = palette.field,
        focusedBorderColor = palette.accent,
        unfocusedBorderColor = Color.Transparent,
        cursorColor = palette.accent,
        focusedTextColor = palette.textPrimary,
        unfocusedTextColor = palette.textPrimary,
        focusedLabelColor = palette.accent,
        unfocusedLabelColor = palette.textSecondary
    )

    val maskedCurrentKey = primaryProvider?.let { uiState.maskedKeys[it.apiKeyAlias] }
    val fetchedIds = uiState.fetchedModels.map { it.id }
    val suggestedReplacement = SingleApiModelHelper.findSuggestedReplacement(modelName, fetchedIds)

    Scaffold(
        containerColor = palette.settingsBackground,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            SecondaryPageTopBar(
                title = "API 与模型",
                onBack = onBack
            )
        }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .navigationBarsPadding(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            uiState.errorMessage?.let { err ->
                item {
                    HairlineCard(onClick = onClearError) {
                        Text(err, color = palette.danger, fontSize = 12.5.sp)
                    }
                }
            }

            transferStatusMessage?.let { msg ->
                item {
                    HairlineCard(onClick = { transferStatusMessage = null }) {
                        Text(msg, color = palette.safetyAuto, fontSize = 12.5.sp)
                    }
                }
            }

            uiState.lastImportResult?.let { res ->
                item {
                    HairlineCard {
                        Text(
                            "导入完成（${res.mode.name}）：服务商 +${res.importedProviders}，模型 +${res.importedModels}，恢复密钥 ${res.restoredKeys} 条",
                            color = palette.safetyAuto,
                            fontSize = 12.5.sp
                        )
                    }
                }
            }

            // 单 API 极简主配置卡（默认全部功能开箱即用）
            item {
                HairlineCard {
                    Text(
                        text = "预设快速填充",
                        color = palette.textSecondary,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Medium
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        uiState.presets.forEach { preset ->
                            FilterChip(
                                selected = selectedPresetId == preset.presetId,
                                onClick = {
                                    selectedPresetId = preset.presetId
                                    providerName = preset.displayName
                                    baseUrl = preset.defaultBaseUrl
                                    if (preset.defaultModelId.isNotBlank()) {
                                        modelName = preset.defaultModelId
                                    }
                                },
                                label = {
                                    Text(
                                        text = preset.displayName.substringBefore("（"),
                                        fontSize = 12.sp
                                    )
                                },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = palette.accent,
                                    selectedLabelColor = palette.onPrimaryAction
                                )
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))
                    OutlinedTextField(
                        value = baseUrl,
                        onValueChange = { baseUrl = it },
                        label = { Text("Base URL") },
                        placeholder = { Text("https://api.deepseek.com/v1") },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        colors = fieldColors,
                        modifier = Modifier.fillMaxWidth()
                    )

                    Spacer(modifier = Modifier.height(10.dp))
                    OutlinedTextField(
                        value = apiKeyInput,
                        onValueChange = { apiKeyInput = it },
                        label = {
                            Text(
                                if (maskedCurrentKey != null) {
                                    "API Key（已存 $maskedCurrentKey，留空不改）"
                                } else {
                                    "API Key"
                                }
                            )
                        },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        shape = RoundedCornerShape(14.dp),
                        colors = fieldColors,
                        modifier = Modifier.fillMaxWidth()
                    )

                    Spacer(modifier = Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = modelName,
                            onValueChange = { modelName = it },
                            label = { Text("模型名称") },
                            placeholder = { Text("deepseek-flash") },
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            colors = fieldColors,
                            modifier = Modifier.weight(1f)
                        )
                        MonochromeOutlinedButton(
                            text = if (uiState.isBusy) "拉取中" else "拉取模型",
                            enabled = !uiState.isBusy && baseUrl.isNotBlank(),
                            onClick = {
                                onFetchModelsForDraft(
                                    primaryProviderId,
                                    providerName,
                                    baseUrl,
                                    apiKeyInput.takeIf { it.isNotBlank() }
                                )
                            },
                            accentColor = palette.accent
                        )
                    }

                    if (suggestedReplacement != null) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(palette.safetyTurbo.copy(alpha = 0.12f))
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "「$modelName」不在返回列表中",
                                color = palette.safetyTurbo,
                                fontSize = 12.sp,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = "替换为 $suggestedReplacement",
                                color = palette.accent,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable { modelName = suggestedReplacement }
                                    .padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }

                    if (fetchedIds.isNotEmpty()) {
                        Spacer(modifier = Modifier.height(10.dp))
                        Text(
                            text = "可用模型（点选填入，共 ${fetchedIds.size} 个）",
                            color = palette.textSecondary,
                            fontSize = 11.5.sp
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            fetchedIds.take(16).forEach { id ->
                                val picked = modelName.trim() == id
                                FilterChip(
                                    selected = picked,
                                    onClick = { modelName = id },
                                    label = { Text(id, fontSize = 11.5.sp) },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = palette.accent,
                                        selectedLabelColor = palette.onPrimaryAction
                                    )
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(14.dp))
                    MChatPrimaryButton(
                        text = if (uiState.isBusy) "保存并测试中…" else "保存并测试",
                        enabled = !uiState.isBusy && baseUrl.isNotBlank() && modelName.isNotBlank(),
                        pillShape = true,
                        onClick = {
                            onSaveSingleApiAndTest(
                                primaryProviderId,
                                providerName,
                                baseUrl,
                                apiKeyInput.takeIf { it.isNotBlank() },
                                modelName
                            )
                        },
                        modifier = Modifier.fillMaxWidth()
                    )

                    uiState.lastConnectionTest?.let { res ->
                        Spacer(modifier = Modifier.height(10.dp))
                        val color = if (res.success) palette.safetyAuto else palette.danger
                        val detail = if (res.success) {
                            "已连接 · HTTP ${res.httpStatus ?: 200} · ${res.latencyMs} ms（已同步至 PLANNER / VISION / FAST）"
                        } else {
                            "连接失败 · HTTP ${res.httpStatus ?: "-"} · ${res.latencyMs} ms · ${res.error}"
                        }
                        Text(detail, color = color, fontSize = 12.sp)
                    }
                }
            }

            // 默认折叠的高级配置（多模型分流 / 双机互导）
            item {
                HairlineCard {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { advancedExpanded = !advancedExpanded },
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "高级配置（多模型分流 / 双机互导）",
                                color = palette.textPrimary,
                                fontSize = 14.5.sp,
                                fontWeight = FontWeight.Medium
                            )
                            Text(
                                text = "多服务商、PLANNER / VISION / FAST / STT 独立绑定与 JSON 互导",
                                color = palette.textSecondary,
                                fontSize = 11.5.sp
                            )
                        }
                        Icon(
                            imageVector = if (advancedExpanded) AppIcons.ChevronUp else AppIcons.ChevronDown,
                            contentDescription = null,
                            tint = palette.textSecondary,
                            modifier = Modifier.size(18.dp)
                        )
                    }

                    if (advancedExpanded) {
                        Spacer(modifier = Modifier.height(14.dp))
                        HorizontalDivider(thickness = 0.8.dp, color = palette.hairline)
                        Spacer(modifier = Modifier.height(12.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("1. 服务商列表", color = palette.textPrimary, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
                            TextButton(onClick = { showAddProviderDialog = true }) {
                                Text("+ 新增服务商", color = palette.accent, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }

                        uiState.providers.forEach { provider ->
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 6.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(palette.field)
                                    .padding(12.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(provider.name, color = palette.textPrimary, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
                                        Text(provider.baseUrl, color = palette.textSecondary, fontSize = 11.5.sp)
                                        val masked = uiState.maskedKeys[provider.apiKeyAlias] ?: "未设置密钥"
                                        Text("密钥：$masked · 超时 ${provider.timeoutMs / 1000}s", color = palette.textSecondary, fontSize = 11.sp)
                                    }
                                    Row {
                                        TextButton(onClick = { editingProvider = provider }) {
                                            Text("编辑", color = palette.accent, fontSize = 12.sp)
                                        }
                                        TextButton(onClick = { onDeleteProvider(provider.id) }) {
                                            Text("删除", color = palette.danger, fontSize = 12.sp)
                                        }
                                    }
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    MonochromeOutlinedButton(
                                        text = "拉取 /models",
                                        onClick = { onFetchModels(provider.id) },
                                        enabled = !uiState.isBusy,
                                        modifier = Modifier.weight(1f)
                                    )
                                    MonochromeOutlinedButton(
                                        text = "测试连通性",
                                        onClick = { onTestConnection(provider.id, null) },
                                        enabled = !uiState.isBusy,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(12.dp))
                        Text("2. 多角色模型绑定", color = palette.textPrimary, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
                        Spacer(modifier = Modifier.height(6.dp))

                        val providerNames = uiState.providers.associate { it.id to it.name }
                        listOf(ModelRole.PLANNER, ModelRole.VISION, ModelRole.FAST, ModelRole.STT).forEach { role ->
                            RoleBindingSection(
                                role = role,
                                models = uiState.models.filter { it.role == role },
                                providerNames = providerNames,
                                canAdd = uiState.providers.isNotEmpty(),
                                onAddBinding = { bindingRoleTarget = role },
                                onDeleteBinding = onDeleteModelProfile
                            )
                        }

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { embeddingExpanded = !embeddingExpanded }
                                .padding(vertical = 8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("EMBEDDING（P2 向量检索预留）", color = palette.textSecondary, fontSize = 12.sp)
                            Icon(
                                imageVector = if (embeddingExpanded) AppIcons.ChevronUp else AppIcons.ChevronDown,
                                contentDescription = null,
                                tint = palette.textSecondary,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                        if (embeddingExpanded) {
                            RoleBindingSection(
                                role = ModelRole.EMBEDDING,
                                models = uiState.models.filter { it.role == ModelRole.EMBEDDING },
                                providerNames = providerNames,
                                canAdd = uiState.providers.isNotEmpty(),
                                onAddBinding = { bindingRoleTarget = ModelRole.EMBEDDING },
                                onDeleteBinding = onDeleteModelProfile
                            )
                        }

                        Spacer(modifier = Modifier.height(12.dp))
                        Text("3. 双机本地配置互导", color = palette.textPrimary, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
                        Text(
                            "荣耀 500 Pro ↔ 红米 K90 纯本地文件迁移",
                            color = palette.textSecondary,
                            fontSize = 11.5.sp
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            MonochromeOutlinedButton(
                                text = "脱敏导出 JSON",
                                onClick = {
                                    pendingExportMode = ExportMode.REDACTED
                                    pendingExportPassphrase = null
                                    safCreateDocLauncher.launch("phone-use-redacted-config.json")
                                },
                                modifier = Modifier.weight(1f)
                            )
                            MChatPrimaryButton(
                                text = "口令加密导出",
                                onClick = { showExportPassphraseDialog = true },
                                modifier = Modifier.weight(1f)
                            )
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        MonochromeOutlinedButton(
                            text = "从本地文件导入配置",
                            onClick = { safOpenDocLauncher.launch(arrayOf("application/json", "*/*")) },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun RoleBindingSection(
    role: ModelRole,
    models: List<ModelProfile>,
    providerNames: Map<String, String>,
    canAdd: Boolean,
    onAddBinding: () -> Unit,
    onDeleteBinding: (String) -> Unit
) {
    val palette = LocalPhoneUsePalette.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(palette.field)
            .padding(horizontal = 12.dp, vertical = 8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(role.name, color = palette.textPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            TextButton(onClick = onAddBinding, enabled = canAdd) {
                Text("绑定模型", color = if (canAdd) palette.accent else palette.textSecondary, fontSize = 12.sp)
            }
        }
        if (models.isEmpty()) {
            Text("未绑定", color = palette.textSecondary, fontSize = 11.5.sp)
        } else {
            models.forEach { profile ->
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            "${profile.modelId} (${providerNames[profile.providerId] ?: profile.providerId})",
                            color = palette.textPrimary,
                            fontSize = 12.sp
                        )
                        val fbText = profile.fallbackModelId?.let { " · 备选 $it" }.orEmpty()
                        Text("优先级 ${profile.priority}$fbText", color = palette.textSecondary, fontSize = 11.sp)
                    }
                    Text(
                        "移除",
                        color = palette.danger,
                        fontSize = 11.sp,
                        modifier = Modifier.clickable { onDeleteBinding(profile.id) }.padding(4.dp)
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ProviderEditorDialog(
    initialProvider: ProviderConfig?,
    maskedExistingKey: String?,
    onDismiss: () -> Unit,
    onConfirmSave: (ProviderConfig, String?) -> Unit
) {
    val palette = LocalPhoneUsePalette.current
    val presets = ProviderPresets.all
    var selectedPresetId by remember { mutableStateOf(ProviderPresetId.DEEPSEEK) }
    var name by remember { mutableStateOf(initialProvider?.name ?: presets.first().displayName) }
    var baseUrl by remember { mutableStateOf(initialProvider?.baseUrl ?: presets.first().defaultBaseUrl) }
    var apiKey by remember { mutableStateOf("") }
    var showAdvanced by remember { mutableStateOf(false) }
    var timeoutSeconds by remember { mutableStateOf(((initialProvider?.timeoutMs ?: 30_000L) / 1000L).toString()) }
    var headersText by remember {
        mutableStateOf(
            initialProvider?.customHeaders?.entries?.joinToString("\n") { "${it.key}: ${it.value}" }.orEmpty()
        )
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = palette.card,
        shape = RoundedCornerShape(20.dp),
        title = {
            Text(
                if (initialProvider == null) "新增 OpenAI-Compatible 服务商" else "编辑服务商",
                color = palette.textPrimary,
                fontSize = 15.5.sp,
                fontWeight = FontWeight.SemiBold
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (initialProvider == null) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        presets.forEach { preset ->
                            FilterChip(
                                selected = selectedPresetId == preset.presetId,
                                onClick = {
                                    selectedPresetId = preset.presetId
                                    name = preset.displayName
                                    baseUrl = preset.defaultBaseUrl
                                },
                                label = { Text(preset.displayName, fontSize = 11.sp) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = palette.accent,
                                    selectedLabelColor = palette.onPrimaryAction
                                )
                            )
                        }
                    }
                }
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("名称") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = baseUrl,
                    onValueChange = { baseUrl = it },
                    label = { Text("Base URL") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = apiKey,
                    onValueChange = { apiKey = it },
                    label = { Text(if (maskedExistingKey != null) "API Key（当前 $maskedExistingKey，留空不改）" else "API Key") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth()
                )
                Text(
                    text = if (showAdvanced) "收起高级选项 ▲" else "自定义 Header 与超时设置 ▼",
                    color = palette.textSecondary,
                    fontSize = 12.sp,
                    modifier = Modifier.clickable { showAdvanced = !showAdvanced }
                )
                if (showAdvanced) {
                    OutlinedTextField(
                        value = timeoutSeconds,
                        onValueChange = { timeoutSeconds = it },
                        label = { Text("超时时间（秒）") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = headersText,
                        onValueChange = { headersText = it },
                        label = { Text("自定义 Header（每行 Key: Value）") },
                        maxLines = 3,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = name.isNotBlank() && baseUrl.isNotBlank(),
                onClick = {
                    val id = initialProvider?.id ?: "prov_${UUID.randomUUID().toString().take(8)}"
                    val alias = initialProvider?.apiKeyAlias ?: "alias_$id"
                    val parsedHeaders = headersText.lineSequence()
                        .mapNotNull { line ->
                            val idx = line.indexOf(':')
                            if (idx <= 0) null else line.substring(0, idx).trim() to line.substring(idx + 1).trim()
                        }
                        .filter { it.first.isNotBlank() }
                        .toMap()
                    val timeoutMs = (timeoutSeconds.toLongOrNull() ?: 30L).coerceIn(5L, 300L) * 1000L
                    onConfirmSave(
                        ProviderConfig(
                            id = id,
                            name = name.trim(),
                            baseUrl = baseUrl.trim(),
                            apiKeyAlias = alias,
                            customHeaders = parsedHeaders,
                            timeoutMs = timeoutMs,
                            enabled = true
                        ),
                        apiKey.takeIf { it.isNotBlank() }
                    )
                }
            ) {
                Text("保存", color = palette.accent, fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消", color = palette.textSecondary)
            }
        }
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ModelBindingDialog(
    role: ModelRole,
    providers: List<ProviderConfig>,
    existingModels: List<ModelProfile>,
    fetchedModels: List<String>,
    onDismiss: () -> Unit,
    onSaveProfile: (ModelProfile) -> Unit
) {
    val palette = LocalPhoneUsePalette.current
    var selectedProviderId by remember { mutableStateOf(providers.first().id) }
    var modelId by remember { mutableStateOf(fetchedModels.firstOrNull().orEmpty()) }
    var priority by remember { mutableStateOf("10") }
    var fallbackProfileId by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = palette.card,
        shape = RoundedCornerShape(20.dp),
        title = { Text("绑定 ${role.name} 模型", color = palette.textPrimary, fontSize = 15.5.sp, fontWeight = FontWeight.SemiBold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    providers.forEach { p ->
                        FilterChip(
                            selected = selectedProviderId == p.id,
                            onClick = { selectedProviderId = p.id },
                            label = { Text(p.name, fontSize = 11.sp) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = palette.accent,
                                selectedLabelColor = palette.onPrimaryAction
                            )
                        )
                    }
                }
                OutlinedTextField(
                    value = modelId,
                    onValueChange = { modelId = it },
                    label = { Text("模型 ID（如 deepseek-flash）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                if (fetchedModels.isNotEmpty()) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        fetchedModels.take(6).forEach { id ->
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .border(1.dp, palette.hairline, RoundedCornerShape(8.dp))
                                    .clickable { modelId = id }
                                    .padding(horizontal = 8.dp, vertical = 4.dp)
                            ) {
                                Text(id, color = palette.textSecondary, fontSize = 11.sp)
                            }
                        }
                    }
                }
                OutlinedTextField(
                    value = priority,
                    onValueChange = { priority = it },
                    label = { Text("优先级（越大越优先）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                if (role == ModelRole.PLANNER || role == ModelRole.VISION) {
                    val candidates = existingModels.filter { it.role == role }
                    if (candidates.isNotEmpty()) {
                        Text("可选降级备选模型（Fallback）：", color = palette.textSecondary, fontSize = 11.sp)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            candidates.forEach { c ->
                                FilterChip(
                                    selected = fallbackProfileId == c.id,
                                    onClick = { fallbackProfileId = if (fallbackProfileId == c.id) "" else c.id },
                                    label = { Text(c.modelId, fontSize = 11.sp) },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = palette.accent,
                                        selectedLabelColor = palette.onPrimaryAction
                                    )
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = modelId.isNotBlank(),
                onClick = {
                    onSaveProfile(
                        ModelProfile(
                            id = "${role.name.lowercase()}_${UUID.randomUUID().toString().take(8)}",
                            providerId = selectedProviderId,
                            modelId = modelId.trim(),
                            role = role,
                            supportsVision = role == ModelRole.VISION,
                            priority = priority.toIntOrNull() ?: 10,
                            fallbackModelId = fallbackProfileId.takeIf { it.isNotBlank() }
                        )
                    )
                }
            ) {
                Text("保存绑定", color = palette.accent, fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消", color = palette.textSecondary)
            }
        }
    )
}
