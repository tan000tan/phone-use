package com.phoneuse.agent.ui

import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.Text
import androidx.compose.material3.rememberDrawerState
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.phoneuse.agent.device.RomSettingsNavigator
import com.phoneuse.agent.overlay.FloatingOverlayService
import com.phoneuse.agent.state.ChatSessionViewModel
import com.phoneuse.agent.state.PermissionsViewModel
import com.phoneuse.agent.state.SettingsViewModel
import com.phoneuse.agent.ui.chat.ChatScreen
import com.phoneuse.agent.ui.components.MChatPrimaryButton
import com.phoneuse.agent.ui.permissions.PermissionsScreen
import com.phoneuse.agent.ui.safety.ApprovalDialog
import com.phoneuse.agent.ui.settings.ProviderSettingsScreen
import com.phoneuse.agent.ui.settings.SafetyAndTriggerSettingsScreen
import com.phoneuse.agent.ui.settings.SettingsHomeScreen
import com.phoneuse.agent.ui.skills.SkillsScreen
import com.phoneuse.agent.ui.theme.AppIcons
import com.phoneuse.agent.ui.theme.LocalPhoneUsePalette
import com.phoneuse.agent.ui.theme.PhoneUseTheme
import kotlinx.coroutines.launch

enum class AppDestination {
    CHAT,
    SETTINGS_HOME,
    SKILLS,
    PERMISSIONS,
    PROVIDER_SETTINGS,
    SAFETY_AND_TRIGGERS
}

/**
 * 极简抽屉入口规格：底部只保留唯一「设置」入口，确保抽屉不堆积冗余并列跳转按钮。
 */
object DrawerMenuSpec {
    val bottomEntries: List<Pair<String, AppDestination>> = listOf(
        "设置" to AppDestination.SETTINGS_HOME
    )
}

/**
 * 方案 A（对话优先 + 单一左侧抽屉）根导航壳：
 * - 1:1 复刻 MChat 紫色主色调与极简抽屉结构（顶部标题 + 紫色 `+ 新建对话` + 历史列表 + 底部唯一 `设置`）；
 * - 统一 `SETTINGS_HOME` 承接 4 大二级设置子页（API 与模型 / 权限与保活 / 技能管理 / 安全与交互）；
 * - 全链路 `BackHandler` 逐级回退（弹窗 → 抽屉 → 子页 → 设置主页 → 聊天主页 → 系统）。
 */
@Composable
fun PhoneUseAppRoot(
    chatViewModel: ChatSessionViewModel,
    settingsViewModel: SettingsViewModel,
    permissionsViewModel: PermissionsViewModel
) {
    val chatState by chatViewModel.uiState.collectAsStateWithLifecycle()
    val settingsState by settingsViewModel.uiState.collectAsStateWithLifecycle()
    val permissionsState by permissionsViewModel.uiState.collectAsStateWithLifecycle()

    PhoneUseTheme(themeMode = settingsState.uiPreferences.themeMode) {
        val palette = LocalPhoneUsePalette.current
        val context = LocalContext.current
        val scope = rememberCoroutineScope()
        val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
        val navigator = remember { AppBackNavigator(AppDestination.CHAT) }
        var currentDestination by remember { mutableStateOf(AppDestination.CHAT) }

        fun navigateTo(dest: AppDestination) {
            navigator.navigateTo(dest)
            currentDestination = navigator.currentDestination
        }

        fun navigateBack() {
            currentDestination = navigator.popToPrevious()
        }

        val hasRootOverlay = chatState.pendingTurboConfirmation || chatState.pendingApproval != null
        val isDrawerOpen = drawerState.isOpen || drawerState.targetValue == DrawerValue.Open

        BackHandler(
            enabled = navigator.shouldInterceptSystemBack(
                hasOpenOverlay = hasRootOverlay,
                isDrawerOpen = isDrawerOpen
            )
        ) {
            when (
                val action = navigator.resolveSystemBack(
                    hasOpenOverlay = hasRootOverlay,
                    isDrawerOpen = isDrawerOpen
                )
            ) {
                BackAction.DismissOverlay -> {
                    when {
                        chatState.pendingTurboConfirmation -> chatViewModel.dismissTurboConfirmation()
                        chatState.pendingApproval != null -> chatViewModel.denyPending("用户按返回键取消审批")
                    }
                }
                BackAction.CloseDrawer -> scope.launch { drawerState.close() }
                is BackAction.NavigateTo -> currentDestination = action.destination
                BackAction.PassToSystem -> Unit
            }
        }

        val allowDrawerGesture = currentDestination == AppDestination.CHAT &&
            chatState.pendingApproval == null &&
            !chatState.pendingTurboConfirmation

        ModalNavigationDrawer(
            drawerState = drawerState,
            gesturesEnabled = allowDrawerGesture,
            drawerContent = {
                ModalDrawerSheet(
                    drawerContainerColor = palette.drawerBackground,
                    drawerContentColor = palette.textPrimary,
                    drawerShape = RoundedCornerShape(topEnd = 24.dp, bottomEnd = 24.dp),
                    modifier = Modifier
                        .width(280.dp)
                        .fillMaxHeight()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .statusBarsPadding()
                            .navigationBarsPadding()
                            .padding(horizontal = 14.dp, vertical = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 4.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Phone Use",
                                color = palette.textPrimary,
                                fontSize = 21.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = chatState.activePlannerModel?.modelId ?: "未绑定模型",
                                color = palette.textSecondary,
                                fontSize = 11.5.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        MChatPrimaryButton(
                            text = "+ 新建对话",
                            pillShape = true,
                            onClick = {
                                chatViewModel.createNewSession()
                                navigateTo(AppDestination.CHAT)
                                scope.launch { drawerState.close() }
                            },
                            modifier = Modifier.fillMaxWidth()
                        )

                        Text(
                            text = "历史会话",
                            color = palette.textSecondary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(start = 6.dp, top = 4.dp)
                        )

                        LazyColumn(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            items(chatState.sessions, key = { it.sessionId }) { session ->
                                val selected = session.sessionId == chatState.activeSessionId
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(if (selected) palette.sidebarSelected else palette.drawerBackground)
                                        .clickable {
                                            chatViewModel.selectSession(session.sessionId)
                                            navigateTo(AppDestination.CHAT)
                                            scope.launch { drawerState.close() }
                                        }
                                        .padding(horizontal = 14.dp, vertical = 11.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = session.title,
                                            color = palette.textPrimary,
                                            fontSize = 15.sp,
                                            fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        if (session.lastStatus.name != "IDLE") {
                                            Text(
                                                text = session.lastStatus.name,
                                                color = palette.textSecondary,
                                                fontSize = 10.5.sp
                                            )
                                        }
                                    }
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Icon(
                                        imageVector = AppIcons.Delete,
                                        contentDescription = "删除会话",
                                        tint = palette.textSecondary,
                                        modifier = Modifier
                                            .size(16.dp)
                                            .clickable { chatViewModel.deleteSession(session.sessionId) }
                                    )
                                }
                            }
                        }

                        HorizontalDivider(thickness = 0.8.dp, color = palette.hairline)

                        DrawerMenuSpec.bottomEntries.forEach { (label, target) ->
                            DrawerSettingsEntryRow(
                                label = label,
                                onClick = {
                                    permissionsViewModel.refresh()
                                    navigateTo(target)
                                    scope.launch { drawerState.close() }
                                }
                            )
                        }
                    }
                }
            }
        ) {
            Box(modifier = Modifier.fillMaxSize().background(palette.background)) {
                when (currentDestination) {
                    AppDestination.CHAT -> ChatScreen(
                        uiState = chatState,
                        onOpenDrawer = { scope.launch { drawerState.open() } },
                        onSelectPlanner = chatViewModel::switchPlannerModel,
                        onRequestSafetyMode = chatViewModel::requestSafetyModeChange,
                        onConfirmTurbo = chatViewModel::confirmEnableTurbo,
                        onDismissTurbo = chatViewModel::dismissTurboConfirmation,
                        onToggleOverlay = { enable ->
                            if (enable) {
                                if (Settings.canDrawOverlays(context)) {
                                    FloatingOverlayService.start(context)
                                    chatViewModel.setOverlayEnabled(true)
                                } else {
                                    val intent = Intent(
                                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                        "package:${context.packageName}".toUri()
                                    )
                                    if (context !is android.app.Activity) {
                                        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                    }
                                    runCatching { context.startActivity(intent) }
                                }
                            } else {
                                FloatingOverlayService.stop(context)
                                chatViewModel.setOverlayEnabled(false)
                            }
                        },
                        onSendChat = chatViewModel::sendChatMessage,
                        onStartAgentTask = chatViewModel::startAgentTask,
                        onTriggerSkill = chatViewModel::triggerSkill,
                        onStopActive = chatViewModel::stopStreamingOrTask,
                        onPauseTask = chatViewModel::pauseTask,
                        onResumeTask = { chatViewModel.resumeTask() },
                        onResetEmergencyStop = chatViewModel::resetEmergencyStop,
                        onSttReleased = chatViewModel::onSttTriggerReleased,
                        onClearSttNotice = chatViewModel::clearSttNotice,
                        onClearError = chatViewModel::clearError,
                        onOpenSkillsScreen = { navigateTo(AppDestination.SKILLS) },
                        onOpenProviderSettings = { navigateTo(AppDestination.PROVIDER_SETTINGS) },
                        onOpenAccessibilitySettings = {
                            RomSettingsNavigator.openAccessibilitySettings(context)
                        }
                    )

                    AppDestination.SETTINGS_HOME -> SettingsHomeScreen(
                        chatState = chatState,
                        settingsState = settingsState,
                        permissionsState = permissionsState,
                        onBack = { navigateBack() },
                        onOpenApiAndModels = { navigateTo(AppDestination.PROVIDER_SETTINGS) },
                        onOpenPermissions = {
                            permissionsViewModel.refresh()
                            navigateTo(AppDestination.PERMISSIONS)
                        },
                        onOpenSkills = { navigateTo(AppDestination.SKILLS) },
                        onOpenSafetyAndInteraction = { navigateTo(AppDestination.SAFETY_AND_TRIGGERS) }
                    )

                    AppDestination.SKILLS -> SkillsScreen(
                        skills = chatState.allSkills,
                        onBack = { navigateBack() },
                        onToggleSkill = chatViewModel::setSkillEnabled,
                        onUpdateSkillMarkdown = chatViewModel::updateSkillMarkdown,
                        onTriggerSkill = chatViewModel::triggerSkill
                    )

                    AppDestination.PERMISSIONS -> PermissionsScreen(
                        uiState = permissionsState,
                        onBack = { navigateBack() },
                        onRefresh = permissionsViewModel::refresh,
                        onOpenSettings = { target, callerCtx ->
                            permissionsViewModel.openSettings(target, callerCtx)
                        },
                        onRestoreAccessibilityViaShizuku = permissionsViewModel::restoreAccessibilityViaShizuku
                    )

                    AppDestination.PROVIDER_SETTINGS -> ProviderSettingsScreen(
                        uiState = settingsState,
                        onBack = { navigateBack() },
                        onSaveSingleApiAndTest = { providerId, providerName, baseUrl, rawKey, modelId ->
                            settingsViewModel.saveSingleApiAndTest(
                                providerId = providerId,
                                providerName = providerName,
                                baseUrl = baseUrl,
                                rawApiKey = rawKey,
                                modelId = modelId
                            )
                        },
                        onFetchModelsForDraft = settingsViewModel::fetchModelsForDraft,
                        onSaveProvider = settingsViewModel::saveProvider,
                        onDeleteProvider = settingsViewModel::deleteProvider,
                        onSaveModelProfile = settingsViewModel::saveModelProfile,
                        onDeleteModelProfile = settingsViewModel::deleteModelProfile,
                        onFetchModels = settingsViewModel::fetchModels,
                        onTestConnection = settingsViewModel::testConnection,
                        onQuickBindModel = settingsViewModel::quickBindModel,
                        onGenerateExportPayload = settingsViewModel::generateExportPayload,
                        onImportConfig = settingsViewModel::importConfig,
                        onClearError = settingsViewModel::clearError
                    )

                    AppDestination.SAFETY_AND_TRIGGERS -> SafetyAndTriggerSettingsScreen(
                        uiState = settingsState,
                        onBack = { navigateBack() },
                        onUpdateApprovalCategories = settingsViewModel::updateApprovalCategories,
                        onAddForbiddenPackage = settingsViewModel::addForbiddenPackage,
                        onRemoveForbiddenPackage = settingsViewModel::removeForbiddenPackage,
                        onUpdateUiPreferences = settingsViewModel::updateUiPreferences
                    )
                }

                chatState.pendingApproval?.let { pending ->
                    ApprovalDialog(
                        pending = pending,
                        position = settingsState.uiPreferences.approvalPopupPosition,
                        onApprove = { exempt -> chatViewModel.approvePending(exempt) },
                        onDeny = { chatViewModel.denyPending() },
                        onTakeover = { chatViewModel.takeoverPending() }
                    )
                }
            }
        }
    }
}

@Composable
private fun DrawerSettingsEntryRow(
    label: String,
    onClick: () -> Unit
) {
    val palette = LocalPhoneUsePalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = AppIcons.Settings,
            contentDescription = null,
            tint = palette.textPrimary,
            modifier = Modifier.size(20.dp)
        )
        Spacer(modifier = Modifier.width(12.dp))
        Text(
            text = label,
            color = palette.textPrimary,
            fontSize = 15.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
