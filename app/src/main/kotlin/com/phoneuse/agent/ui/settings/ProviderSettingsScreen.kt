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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
import com.phoneuse.agent.state.SettingsUiState
import com.phoneuse.agent.ui.components.HairlineCard
import com.phoneuse.agent.ui.components.MonochromeOutlinedButton
import com.phoneuse.agent.ui.components.MonochromePrimaryButton
import com.phoneuse.agent.ui.components.SecondaryPageTopBar
import com.phoneuse.agent.ui.components.SectionHeaderRow
import com.phoneuse.agent.ui.theme.AppIcons
import com.phoneuse.agent.ui.theme.LocalPhoneUsePalette
import kotlinx.coroutines.launch
import java.nio.charset.StandardCharsets
import java.util.UUID

/**
 * 第 5 页：API 服务商、模型角色绑定与双机本地配置互导页（严格对齐 UI_SPEC.md 第六章）。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ProviderSettingsScreen(
    uiState: SettingsUiState,
    onBack: () -> Unit,
    onSaveProvider: (ProviderConfig, String?) -> Unit,
    onDeleteProvider: (String) -> Unit,
    onSaveModelProfile: (ModelProfile) -> Unit,
    onDeleteModelProfile: (String) -> Unit,
    onFetchModels: (String) -> Unit,
    onTestConnection: (String, String?) -> Unit,
    onQuickBindModel: (String, String, ModelRole) -> Unit,
    onGenerateExportPayload: suspend (ExportMode, String?) -> String,
    onImportConfig: (String, String?, ImportConflictPolicy) -> Unit,
    onOpenSafetySettings: () -> Unit,
    onClearError: () -> Unit
) {
    val palette = LocalPhoneUsePalette.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var editingProvider by remember { mutableStateOf<ProviderConfig?>(null) }
    var showAddProviderDialog by remember { mutableStateOf(false) }
    var bindingRoleTarget by remember { mutableStateOf<ModelRole?>(null) }
    var embeddingExpanded by remember { mutableStateOf(false) }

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
            title = { Text("设置本地加密口令", color = palette.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("将使用 PBKDF2 + Tink AES-GCM 对包含完整 API Key 的配置加密打包，仅在目标机输入相同口令时还原。", color = palette.textSecondary, fontSize = 12.sp)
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
                    Text("选择保存位置", color = palette.textPrimary, fontWeight = FontWeight.SemiBold)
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
            title = { Text("导入双机配置文件", color = palette.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold) },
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
                        Text("检测到脱敏配置文件（不含 API Key），导入后需手动补填密钥。", color = palette.textSecondary, fontSize = 12.sp)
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
                                    selectedContainerColor = palette.primaryAction,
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
                    Text("执行导入", color = palette.textPrimary, fontWeight = FontWeight.SemiBold)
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

    Scaffold(
        containerColor = palette.settingsBackground,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            SecondaryPageTopBar(
                title = "模型路由与配置互导",
                onBack = onBack,
                trailing = {
                    TextButton(onClick = onOpenSafetySettings) {
                        Text("安全与触发", color = palette.textPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                    }
                }
            )
        }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .navigationBarsPadding(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            uiState.errorMessage?.let { err ->
                item {
                    HairlineCard(onClick = onClearError) {
                        Text("操作异常：$err（点击关闭）", color = palette.danger, fontSize = 12.sp)
                    }
                }
            }

            transferStatusMessage?.let { msg ->
                item {
                    HairlineCard(onClick = { transferStatusMessage = null }) {
                        Text(msg, color = palette.safetyAuto, fontSize = 12.sp)
                    }
                }
            }

            uiState.lastImportResult?.let { res ->
                item {
                    HairlineCard {
                        Text(
                            "导入完成（${res.mode.name}）：服务商 +${res.importedProviders}（跳过 ${res.skippedProviders}），模型 +${res.importedModels}，恢复密钥 ${res.restoredKeys} 条",
                            color = palette.safetyAuto,
                            fontSize = 12.sp
                        )
                    }
                }
            }

            item {
                SectionHeaderRow(
                    title = "1. 服务商（Providers）",
                    subtitle = "API Key 经 Tink AES256-GCM 加密，界面仅显示掩码",
                    trailing = {
                        MonochromePrimaryButton(
                            text = "新增服务商",
                            onClick = { showAddProviderDialog = true }
                        )
                    }
                )
            }

            if (uiState.providers.isEmpty()) {
                item {
                    HairlineCard {
                        Text("暂无已配置服务商，点击右上角「新增服务商」套用国内直连预设。", color = palette.textSecondary, fontSize = 13.sp)
                    }
                }
            } else {
                items(uiState.providers, key = { it.id }) { provider ->
                    HairlineCard {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(provider.name, color = palette.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                                Text(provider.baseUrl, color = palette.textSecondary, fontSize = 12.sp)
                                val masked = uiState.maskedKeys[provider.apiKeyAlias] ?: "未设置密钥"
                                Text("密钥：$masked · 超时 ${provider.timeoutMs / 1000}s", color = palette.textSecondary, fontSize = 11.sp)
                            }
                            Row {
                                TextButton(onClick = { editingProvider = provider }) {
                                    Text("编辑", color = palette.textPrimary, fontSize = 12.sp)
                                }
                                TextButton(onClick = { onDeleteProvider(provider.id) }) {
                                    Text("删除", color = palette.danger, fontSize = 12.sp)
                                }
                            }
                        }
                        Spacer(modifier = Modifier.height(8.dp))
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
            }

            uiState.lastConnectionTest?.let { res ->
                item {
                    HairlineCard {
                        val color = if (res.success) palette.safetyAuto else palette.danger
                        val detail = if (res.success) {
                            "连通性正常 · HTTP ${res.httpStatus ?: 200} · 耗时 ${res.latencyMs} ms · 模型数 ${res.matchedModelCount}"
                        } else {
                            "连通性失败 · HTTP ${res.httpStatus ?: "-"} · 耗时 ${res.latencyMs} ms · ${res.error}"
                        }
                        Text(detail, color = color, fontSize = 12.sp)
                    }
                }
            }

            if (uiState.fetchedModels.isNotEmpty()) {
                val targetProviderId = uiState.lastFetchedProviderId ?: uiState.providers.firstOrNull()?.id
                item {
                    HairlineCard {
                        Text(
                            "最近拉取的模型列表（${uiState.fetchedModels.size}，点击一键绑定）：",
                            color = palette.textPrimary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            uiState.fetchedModels.take(10).forEach { remote ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(palette.surface)
                                        .padding(horizontal = 10.dp, vertical = 7.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = remote.id,
                                        color = palette.textPrimary,
                                        fontSize = 12.sp,
                                        modifier = Modifier.weight(1f)
                                    )
                                    if (targetProviderId != null) {
                                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            Text(
                                                text = "设为 PLANNER",
                                                color = palette.safetyAuto,
                                                fontSize = 11.5.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                modifier = Modifier
                                                    .clickable { onQuickBindModel(targetProviderId, remote.id, ModelRole.PLANNER) }
                                                    .padding(horizontal = 4.dp, vertical = 2.dp)
                                            )
                                            Text(
                                                text = "设为 VISION",
                                                color = palette.textPrimary,
                                                fontSize = 11.5.sp,
                                                fontWeight = FontWeight.Medium,
                                                modifier = Modifier
                                                    .clickable { onQuickBindModel(targetProviderId, remote.id, ModelRole.VISION) }
                                                    .padding(horizontal = 4.dp, vertical = 2.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            item {
                SectionHeaderRow(
                    title = "2. 模型角色绑定",
                    subtitle = "支持 PLANNER / VISION 主备降级、FAST 辅助与 STT"
                )
            }

            items(listOf(ModelRole.PLANNER, ModelRole.VISION, ModelRole.FAST, ModelRole.STT)) { role ->
                RoleBindingCard(
                    role = role,
                    models = uiState.models.filter { it.role == role },
                    providers = uiState.providers,
                    onAddBinding = { bindingRoleTarget = role },
                    onDeleteBinding = onDeleteModelProfile
                )
            }

            item {
                HairlineCard(onClick = { embeddingExpanded = !embeddingExpanded }) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("EMBEDDING（P2 向量检索预留，默认折叠）", color = palette.textSecondary, fontSize = 12.sp)
                        Icon(
                            if (embeddingExpanded) AppIcons.ChevronUp else AppIcons.ChevronDown,
                            contentDescription = null,
                            tint = palette.textSecondary,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                    if (embeddingExpanded) {
                        Spacer(modifier = Modifier.height(8.dp))
                        RoleBindingCard(
                            role = ModelRole.EMBEDDING,
                            models = uiState.models.filter { it.role == ModelRole.EMBEDDING },
                            providers = uiState.providers,
                            onAddBinding = { bindingRoleTarget = ModelRole.EMBEDDING },
                            onDeleteBinding = onDeleteModelProfile
                        )
                    }
                }
            }

            item {
                SectionHeaderRow(
                    title = "3. 双机本地配置互导",
                    subtitle = "荣耀 500 Pro ↔ 红米 K90 纯本地文件迁移，无云端同步"
                )
            }

            item {
                HairlineCard {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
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
                            MonochromePrimaryButton(
                                text = "口令加密导出",
                                onClick = { showExportPassphraseDialog = true },
                                modifier = Modifier.weight(1f)
                            )
                        }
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
private fun RoleBindingCard(
    role: ModelRole,
    models: List<ModelProfile>,
    providers: List<ProviderConfig>,
    onAddBinding: () -> Unit,
    onDeleteBinding: (String) -> Unit
) {
    val palette = LocalPhoneUsePalette.current
    val providerNames = providers.associate { it.id to it.name }
    HairlineCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(role.name, color = palette.textPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            TextButton(onClick = onAddBinding, enabled = providers.isNotEmpty()) {
                Text("绑定模型", color = if (providers.isNotEmpty()) palette.textPrimary else palette.textSecondary, fontSize = 12.sp)
            }
        }
        if (models.isEmpty()) {
            Text("未绑定", color = palette.textSecondary, fontSize = 12.sp)
        } else {
            models.forEach { profile ->
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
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
    val presets = com.phoneuse.agent.engine.llm.ProviderPresets.all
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
        title = {
            Text(
                if (initialProvider == null) "新增 OpenAI-Compatible 服务商" else "编辑服务商",
                color = palette.textPrimary,
                fontSize = 15.sp,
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
                                    selectedContainerColor = palette.primaryAction,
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
                Text("保存", color = palette.textPrimary, fontWeight = FontWeight.SemiBold)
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
        title = { Text("绑定 ${role.name} 模型", color = palette.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    providers.forEach { p ->
                        FilterChip(
                            selected = selectedProviderId == p.id,
                            onClick = { selectedProviderId = p.id },
                            label = { Text(p.name, fontSize = 11.sp) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = palette.primaryAction,
                                selectedLabelColor = palette.onPrimaryAction
                            )
                        )
                    }
                }
                OutlinedTextField(
                    value = modelId,
                    onValueChange = { modelId = it },
                    label = { Text("模型 ID（如 deepseek-chat）") },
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
                                    label = { Text(c.modelId, fontSize = 11.sp) }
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
                Text("保存绑定", color = palette.textPrimary, fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消", color = palette.textSecondary)
            }
        }
    )
}
