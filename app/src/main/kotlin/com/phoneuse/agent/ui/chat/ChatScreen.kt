package com.phoneuse.agent.ui.chat

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.phoneuse.agent.contract.SafetyMode
import com.phoneuse.agent.contract.TaskStatus
import com.phoneuse.agent.data.ChatMessageRecord
import com.phoneuse.agent.data.ChatSender
import com.phoneuse.agent.data.PresetSkillEntry
import com.phoneuse.agent.data.SttTriggerMode
import com.phoneuse.agent.state.ChatUiState
import com.phoneuse.agent.ui.components.HairlineCard
import com.phoneuse.agent.ui.components.MChatPrimaryButton
import com.phoneuse.agent.ui.components.MonochromeOutlinedButton
import com.phoneuse.agent.ui.components.MonochromePrimaryButton
import com.phoneuse.agent.ui.components.OrbIconButton
import com.phoneuse.agent.ui.components.SafetyModePill
import com.phoneuse.agent.ui.components.SafetyStatusDot
import com.phoneuse.agent.ui.theme.AppIcons
import com.phoneuse.agent.ui.theme.LocalPhoneUsePalette

/**
 * 第 2 页：独立聊天主界面（对标 MChat 视觉语言 + 严格遵循 UI_SPEC.md 第三章）。
 * 仅在底部输入坞外层施加单层 `navigationBarsPadding().imePadding()`，配合 `Scaffold(contentWindowInsets = WindowInsets(0))`
 * 彻底消除软键盘双倍大白块。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(
    uiState: ChatUiState,
    onOpenDrawer: () -> Unit,
    onSelectPlanner: (String) -> Unit,
    onRequestSafetyMode: (SafetyMode) -> Unit,
    onConfirmTurbo: () -> Unit,
    onDismissTurbo: () -> Unit,
    onToggleOverlay: (Boolean) -> Unit,
    onSendChat: (String) -> Unit,
    onStartAgentTask: (String) -> Unit,
    onTriggerSkill: (PresetSkillEntry) -> Unit,
    onStopActive: () -> Unit,
    onPauseTask: () -> Unit,
    onResumeTask: () -> Unit,
    onResetEmergencyStop: () -> Unit,
    onSttReleased: (Boolean) -> Unit,
    onClearSttNotice: () -> Unit,
    onClearError: () -> Unit,
    onOpenSkillsScreen: () -> Unit,
    onOpenProviderSettings: () -> Unit,
    onOpenAccessibilitySettings: () -> Unit
) {
    val palette = LocalPhoneUsePalette.current
    var inputText by remember { mutableStateOf("") }
    var agentExecutionMode by remember { mutableStateOf(true) }
    var showPlannerPicker by remember { mutableStateOf(false) }
    var showSafetyPicker by remember { mutableStateOf(false) }
    var showPlusMenu by remember { mutableStateOf(false) }
    var isHoldRecording by remember { mutableStateOf(false) }
    var dragYOffset by remember { mutableFloatStateOf(0f) }

    BackHandler(enabled = showPlannerPicker || showSafetyPicker || showPlusMenu) {
        when {
            showPlannerPicker -> showPlannerPicker = false
            showSafetyPicker -> showSafetyPicker = false
            showPlusMenu -> showPlusMenu = false
        }
    }

    val listState = rememberLazyListState()
    LaunchedEffect(uiState.messages.size) {
        if (uiState.messages.isNotEmpty()) {
            listState.animateScrollToItem(uiState.messages.lastIndex)
        }
    }

    val isTaskActive = uiState.taskRunState.status == TaskStatus.RUNNING ||
        uiState.taskRunState.status == TaskStatus.WAITING_APPROVAL
    val isBusy = isTaskActive || uiState.streamingMessageId != null

    if (uiState.pendingTurboConfirmation) {
        AlertDialog(
            onDismissRequest = onDismissTurbo,
            containerColor = palette.card,
            shape = RoundedCornerShape(20.dp),
            titleContentColor = palette.textPrimary,
            textContentColor = palette.textSecondary,
            title = { Text("确认切入 TURBO 极速模式？", fontSize = 16.sp, fontWeight = FontWeight.SemiBold) },
            text = {
                Text(
                    "TURBO 模式将跳过普通高危动作审批（如发消息、表单确认），仅保留支付/密码/验证码/FLAG_SECURE 与禁区应用硬拦截。",
                    fontSize = 13.5.sp,
                    lineHeight = 20.sp
                )
            },
            confirmButton = {
                TextButton(onClick = onConfirmTurbo) {
                    Text("确认开启 TURBO", color = palette.safetyTurbo, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = onDismissTurbo) {
                    Text("取消", color = palette.textPrimary)
                }
            }
        )
    }

    if (showPlannerPicker) {
        ModalBottomSheet(
            onDismissRequest = { showPlannerPicker = false },
            containerColor = palette.card,
            shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 280.dp)
                    .padding(horizontal = 18.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("切换规划模型", color = palette.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    Text(
                        text = "模型配置",
                        color = palette.accent,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.clickable {
                            showPlannerPicker = false
                            onOpenProviderSettings()
                        }
                    )
                }
                if (uiState.plannerCandidates.isEmpty()) {
                    Text(
                        "尚未配置 PLANNER 模型，点击前往配置。",
                        color = palette.textSecondary,
                        fontSize = 13.5.sp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(palette.surface)
                            .clickable {
                                showPlannerPicker = false
                                onOpenProviderSettings()
                            }
                            .padding(horizontal = 14.dp, vertical = 12.dp)
                    )
                } else {
                    uiState.plannerCandidates.forEach { model ->
                        val selected = model.id == uiState.activePlannerModel?.id
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(if (selected) palette.accentSoft else palette.card)
                                .border(
                                    width = if (selected) 1.2.dp else 0.8.dp,
                                    color = if (selected) palette.accent else palette.hairline,
                                    shape = RoundedCornerShape(14.dp)
                                )
                                .clickable {
                                    onSelectPlanner(model.id)
                                    showPlannerPicker = false
                                }
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(model.modelId, color = palette.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                            if (selected) {
                                Icon(AppIcons.Check, contentDescription = null, tint = palette.accent, modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
                Spacer(modifier = Modifier.height(14.dp))
            }
        }
    }

    if (showSafetyPicker) {
        ModalBottomSheet(
            onDismissRequest = { showSafetyPicker = false },
            containerColor = palette.card,
            shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = SafetyModeSheetSpec.SHEET_TITLE,
                    color = palette.textPrimary,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold
                )
                SafetyModeSheetSpec.options.forEach { option ->
                    val selected = uiState.safetyMode == option.mode
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(if (selected) palette.accentSoft else palette.card)
                            .border(
                                width = if (selected) 1.2.dp else 0.8.dp,
                                color = if (selected) palette.accent else palette.hairline,
                                shape = RoundedCornerShape(14.dp)
                            )
                            .clickable {
                                showSafetyPicker = false
                                onRequestSafetyMode(option.mode)
                            }
                            .padding(horizontal = 14.dp, vertical = 13.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            SafetyStatusDot(color = palette.colorForSafetyMode(option.mode))
                            Spacer(modifier = Modifier.width(10.dp))
                            Text(
                                text = option.label,
                                color = palette.textPrimary,
                                fontSize = 14.5.sp,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
                            )
                        }
                        if (selected) {
                            Icon(
                                imageVector = AppIcons.Check,
                                contentDescription = null,
                                tint = palette.accent,
                                modifier = Modifier.size(17.dp)
                            )
                        }
                    }
                }
                Spacer(modifier = Modifier.height(12.dp))
            }
        }
    }

    Scaffold(
        containerColor = palette.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(palette.background)
                    .statusBarsPadding()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OrbIconButton(
                        icon = AppIcons.Menu,
                        contentDescription = "打开抽屉",
                        onClick = onOpenDrawer,
                        size = 42.dp
                    )

                    Spacer(modifier = Modifier.width(10.dp))

                    val hasModel = uiState.activePlannerModel != null
                    Surface(
                        onClick = {
                            if (hasModel) showPlannerPicker = true else onOpenProviderSettings()
                        },
                        modifier = Modifier
                            .weight(1f, fill = false)
                            .height(40.dp),
                        shape = RoundedCornerShape(999.dp),
                        color = if (hasModel) palette.card else palette.accentSoft,
                        border = BorderStroke(
                            width = 0.8.dp,
                            color = if (hasModel) palette.hairline else palette.accent.copy(alpha = 0.5f)
                        )
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 13.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = uiState.activePlannerModel?.modelId ?: "未绑定模型，点击配置",
                                color = if (hasModel) palette.textPrimary else palette.accent,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Icon(
                                imageVector = AppIcons.ChevronDown,
                                contentDescription = null,
                                tint = if (hasModel) palette.textSecondary else palette.accent,
                                modifier = Modifier.size(14.dp)
                            )
                        }
                    }

                    Spacer(modifier = Modifier.weight(1f))
                    Spacer(modifier = Modifier.width(8.dp))

                    SafetyModePill(
                        mode = uiState.safetyMode,
                        onClick = { showSafetyPicker = true }
                    )

                    Spacer(modifier = Modifier.width(8.dp))

                    OrbIconButton(
                        icon = AppIcons.OverlayWindow,
                        contentDescription = "切换悬浮窗",
                        onClick = { onToggleOverlay(!uiState.isOverlayEnabled) },
                        size = 42.dp,
                        tint = if (uiState.isOverlayEnabled) palette.accent else palette.textSecondary
                    )
                }
                HorizontalDivider(thickness = 0.8.dp, color = palette.hairline)
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            if (uiState.taskRunState.status == TaskStatus.STOPPED_BY_EMERGENCY) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(palette.danger.copy(alpha = 0.08f))
                        .padding(horizontal = 16.dp, vertical = 9.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("已触发全局急停，屏幕控制锁已释放", color = palette.danger, fontSize = 12.5.sp, fontWeight = FontWeight.Medium)
                    Text(
                        text = "复位门禁",
                        color = palette.textPrimary,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.clickable(onClick = onResetEmergencyStop)
                    )
                }
            } else if (uiState.taskRunState.status == TaskStatus.WAITING_USER_TAKEOVER) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(palette.surface)
                        .padding(horizontal = 16.dp, vertical = 9.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("任务等待人工接管或已暂停", color = palette.textPrimary, fontSize = 12.5.sp)
                    Text(
                        text = "继续执行",
                        color = palette.safetyAuto,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.clickable(onClick = onResumeTask)
                    )
                }
            } else if (isTaskActive) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(palette.surface)
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "任务运行中 · 步数 ${uiState.taskRunState.stepCount}",
                        color = palette.safetyAuto,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Medium
                    )
                    Text(
                        text = "暂停",
                        color = palette.textPrimary,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.clickable(onClick = onPauseTask)
                    )
                }
            }

            uiState.sttNoticeMessage?.let { notice ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(palette.surface)
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(notice, color = palette.textSecondary, fontSize = 12.sp, modifier = Modifier.weight(1f))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("关闭", color = palette.textPrimary, fontSize = 12.sp, modifier = Modifier.clickable(onClick = onClearSttNotice))
                }
            }

            uiState.errorMessage?.let { err ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(palette.danger.copy(alpha = 0.08f))
                        .padding(horizontal = 16.dp, vertical = 9.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(err, color = palette.danger, fontSize = 12.5.sp, modifier = Modifier.weight(1f))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("关闭", color = palette.textPrimary, fontSize = 12.sp, modifier = Modifier.clickable(onClick = onClearError))
                }
            }

            if (uiState.messages.isEmpty()) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(horizontal = 28.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text(
                            text = "Phone Use",
                            color = palette.textPrimary,
                            fontSize = 24.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = if (uiState.activePlannerModel == null) {
                                "配置一个 API 与模型即可开始对话或自动执行任务。"
                            } else {
                                "输入任务指令开始自动执行，或点击左下角 + 选择快捷技能。"
                            },
                            color = palette.textSecondary,
                            fontSize = 14.sp,
                            lineHeight = 21.sp,
                            textAlign = TextAlign.Center
                        )
                        if (uiState.activePlannerModel == null) {
                            Spacer(modifier = Modifier.height(4.dp))
                            MChatPrimaryButton(
                                text = "去配置模型",
                                pillShape = true,
                                onClick = onOpenProviderSettings
                            )
                        }
                    }
                }
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    items(uiState.messages, key = { it.id }) { msg ->
                        ChatMessageRow(
                            message = msg,
                            hasActiveModel = uiState.activePlannerModel != null,
                            isAccessibilityConnected = uiState.isAccessibilityConnected,
                            onOpenProviderSettings = onOpenProviderSettings,
                            onOpenAccessibilitySettings = onOpenAccessibilitySettings
                        )
                    }
                }
            }

            if (isHoldRecording) {
                val willCancel = dragYOffset < -90f
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(if (willCancel) palette.danger.copy(alpha = 0.12f) else palette.surface)
                        .padding(vertical = 8.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = if (willCancel) "松开手指取消语音输入" else "正在聆听 · 上滑取消 · 松开转写",
                        color = if (willCancel) palette.danger else palette.textPrimary,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            }

            // 底部输入坞：唯一一处应用 navigationBarsPadding().imePadding()，紧贴软键盘零多余空白
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(palette.background)
                    .navigationBarsPadding()
                    .imePadding()
                    .padding(horizontal = 12.dp, vertical = 10.dp)
            ) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(26.dp),
                    color = palette.field,
                    border = BorderStroke(0.8.dp, palette.hairline)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 52.dp)
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.Bottom
                    ) {
                        Box {
                            Box(
                                modifier = Modifier
                                    .size(38.dp)
                                    .clip(CircleShape)
                                    .clickable { showPlusMenu = true },
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = AppIcons.Add,
                                    contentDescription = "快捷技能与模式",
                                    tint = palette.textPrimary,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                            DropdownMenu(
                                expanded = showPlusMenu,
                                onDismissRequest = { showPlusMenu = false },
                                containerColor = palette.card
                            ) {
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = if (agentExecutionMode) "当前：手机执行任务（点此切为纯对话）" else "当前：纯文本对话（点此切为执行任务）",
                                            color = palette.textPrimary,
                                            fontSize = 13.5.sp
                                        )
                                    },
                                    onClick = {
                                        agentExecutionMode = !agentExecutionMode
                                        showPlusMenu = false
                                    }
                                )
                                HorizontalDivider(color = palette.hairline)
                                uiState.enabledSkills.forEach { skill ->
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                text = "快捷技能 · ${skill.displayName}",
                                                color = palette.textPrimary,
                                                fontSize = 13.5.sp
                                            )
                                        },
                                        onClick = {
                                            showPlusMenu = false
                                            onTriggerSkill(skill)
                                        }
                                    )
                                }
                                DropdownMenuItem(
                                    text = { Text("管理全部技能…", color = palette.textSecondary, fontSize = 12.5.sp) },
                                    onClick = {
                                        showPlusMenu = false
                                        onOpenSkillsScreen()
                                    }
                                )
                            }
                        }

                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .padding(horizontal = 6.dp, vertical = 9.dp)
                        ) {
                            if (inputText.isEmpty()) {
                                Text(
                                    text = if (agentExecutionMode) "输入手机操作任务指令…" else "询问 Phone Use…",
                                    color = palette.placeholder,
                                    fontSize = 15.sp
                                )
                            }
                            BasicTextField(
                                value = inputText,
                                onValueChange = { inputText = it },
                                textStyle = TextStyle(
                                    color = palette.textPrimary,
                                    fontSize = 15.sp,
                                    lineHeight = 21.sp
                                ),
                                cursorBrush = SolidColor(palette.accent),
                                maxLines = 4,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }

                        val micModifier = if (uiState.uiPreferences.sttTriggerMode == SttTriggerMode.HOLD_TO_TALK) {
                            Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .pointerInput(Unit) {
                                    detectDragGesturesAfterLongPress(
                                        onDragStart = {
                                            isHoldRecording = true
                                            dragYOffset = 0f
                                        },
                                        onDrag = { _, dragAmount ->
                                            dragYOffset += dragAmount.y
                                        },
                                        onDragEnd = {
                                            val cancelled = dragYOffset < -90f
                                            isHoldRecording = false
                                            dragYOffset = 0f
                                            onSttReleased(cancelled)
                                        },
                                        onDragCancel = {
                                            isHoldRecording = false
                                            dragYOffset = 0f
                                            onSttReleased(true)
                                        }
                                    )
                                }
                                .clickable { onSttReleased(false) }
                        } else {
                            Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .clickable { onSttReleased(false) }
                        }
                        Box(modifier = micModifier, contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = AppIcons.Mic,
                                contentDescription = "语音输入",
                                tint = if (isHoldRecording) palette.safetyAuto else palette.textSecondary,
                                modifier = Modifier.size(19.dp)
                            )
                        }

                        Spacer(modifier = Modifier.width(4.dp))

                        if (isBusy) {
                            Box(
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(CircleShape)
                                    .background(palette.danger)
                                    .clickable(onClick = onStopActive),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    AppIcons.Stop,
                                    contentDescription = "停止",
                                    tint = palette.onPrimaryAction,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        } else {
                            val canSend = inputText.isNotBlank()
                            Box(
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(CircleShape)
                                    .background(if (canSend) palette.primaryAction else palette.sendDisabledBg)
                                    .clickable(enabled = canSend) {
                                        val content = inputText.trim()
                                        inputText = ""
                                        if (agentExecutionMode) onStartAgentTask(content) else onSendChat(content)
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    AppIcons.Send,
                                    contentDescription = "发送",
                                    tint = if (canSend) palette.onPrimaryAction else palette.sendDisabledFg,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ChatMessageRow(
    message: ChatMessageRecord,
    hasActiveModel: Boolean,
    isAccessibilityConnected: Boolean,
    onOpenProviderSettings: () -> Unit,
    onOpenAccessibilitySettings: () -> Unit
) {
    val palette = LocalPhoneUsePalette.current
    if (message.sender == ChatSender.USER) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 48.dp),
            horizontalArrangement = Arrangement.End
        ) {
            Box(
                modifier = Modifier
                    .widthIn(max = 280.dp)
                    .clip(RoundedCornerShape(22.dp))
                    .background(palette.userBubble)
                    .padding(horizontal = 16.dp, vertical = 10.dp)
            ) {
                Text(
                    text = message.content,
                    color = palette.textPrimary,
                    fontSize = 15.sp,
                    lineHeight = 21.sp
                )
            }
        }
        return
    }

    val needsModelConfig = !hasActiveModel && (
        message.content.contains("尚未绑定主规划模型 PLANNER") ||
            message.content.contains("未绑定 PLANNER")
        )
    val needsAccessibilityPrompt = message.content.contains("无障碍服务未开启") ||
        message.content.contains("无障碍未连接")

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        MarkdownMessageBody(content = message.content)

        if (needsModelConfig || needsAccessibilityPrompt) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (needsModelConfig) {
                    MChatPrimaryButton(
                        text = "去配置模型",
                        pillShape = true,
                        onClick = onOpenProviderSettings
                    )
                }
                if (needsAccessibilityPrompt) {
                    if (isAccessibilityConnected) {
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(palette.safetyAuto.copy(alpha = 0.14f))
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            SafetyStatusDot(color = palette.safetyAuto)
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "无障碍已开启",
                                color = palette.safetyAuto,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    } else {
                        MChatPrimaryButton(
                            text = "去开启无障碍",
                            pillShape = true,
                            onClick = onOpenAccessibilitySettings
                        )
                    }
                }
            }
        }

        val traceCard = TraceCardFormatter.format(message.traces, maxSteps = 40)
        if (traceCard != null) {
            var expanded by remember(message.id) { mutableStateOf(false) }
            HairlineCard(onClick = { expanded = !expanded }) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = traceCard.collapsedSummary,
                        color = palette.textPrimary,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Icon(
                        imageVector = if (expanded) AppIcons.ChevronUp else AppIcons.ChevronDown,
                        contentDescription = null,
                        tint = palette.textSecondary,
                        modifier = Modifier.size(16.dp)
                    )
                }
                if (expanded) {
                    Spacer(modifier = Modifier.height(8.dp))
                    HorizontalDivider(thickness = 0.8.dp, color = palette.hairline)
                    Spacer(modifier = Modifier.height(8.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        traceCard.expandedRows.forEach { row ->
                            Column {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = "${row.stepLabel} · ${row.channelLabel}",
                                        color = palette.textSecondary,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Medium
                                    )
                                    Text(text = row.durationLabel, color = palette.textSecondary, fontSize = 11.sp)
                                }
                                Text(text = row.summary, color = palette.textPrimary, fontSize = 12.5.sp)
                                row.redactionNote?.let { note ->
                                    Text(text = note, color = palette.safetyAuto, fontSize = 11.sp)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MarkdownMessageBody(content: String) {
    val palette = LocalPhoneUsePalette.current
    val segments = remember(content) { splitMarkdownCodeBlocks(content) }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        segments.forEach { seg ->
            if (seg.isCodeBlock) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(palette.codeBackground)
                        .border(0.8.dp, palette.hairline, RoundedCornerShape(12.dp))
                        .horizontalScroll(rememberScrollState())
                        .padding(12.dp)
                ) {
                    Text(
                        text = seg.text,
                        color = palette.textPrimary,
                        fontSize = 12.5.sp,
                        fontFamily = FontFamily.Monospace
                    )
                }
            } else if (seg.text.isNotBlank()) {
                Text(
                    text = renderInlineMarkdown(seg.text, palette.textPrimary),
                    color = palette.textPrimary,
                    fontSize = 15.sp,
                    lineHeight = 22.sp
                )
            }
        }
    }
}

private data class MarkdownSegment(val text: String, val isCodeBlock: Boolean)

private fun splitMarkdownCodeBlocks(raw: String): List<MarkdownSegment> {
    if (!raw.contains("```")) return listOf(MarkdownSegment(raw, false))
    val parts = raw.split("```")
    return parts.mapIndexed { idx, chunk ->
        val cleaned = if (idx % 2 == 1) chunk.substringAfter('\n', chunk) else chunk.trim()
        MarkdownSegment(cleaned, isCodeBlock = idx % 2 == 1)
    }
}

private fun renderInlineMarkdown(text: String, textColor: androidx.compose.ui.graphics.Color) =
    buildAnnotatedString {
        var i = 0
        while (i < text.length) {
            if (text.startsWith("**", i)) {
                val end = text.indexOf("**", i + 2)
                if (end > i + 2) {
                    withStyle(SpanStyle(fontWeight = FontWeight.SemiBold, color = textColor)) {
                        append(text.substring(i + 2, end))
                    }
                    i = end + 2
                    continue
                }
            }
            if (text[i] == '`') {
                val end = text.indexOf('`', i + 1)
                if (end > i + 1) {
                    withStyle(SpanStyle(fontFamily = FontFamily.Monospace, color = textColor)) {
                        append(text.substring(i + 1, end))
                    }
                    i = end + 1
                    continue
                }
            }
            append(text[i])
            i++
        }
    }
