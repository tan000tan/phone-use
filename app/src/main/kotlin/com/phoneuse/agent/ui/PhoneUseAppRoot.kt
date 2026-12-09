package com.phoneuse.agent.ui

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import com.phoneuse.agent.overlay.FloatingOverlayService
import com.phoneuse.agent.state.ChatSessionViewModel
import com.phoneuse.agent.state.PermissionsViewModel
import com.phoneuse.agent.state.SettingsViewModel
import com.phoneuse.agent.ui.chat.ChatScreen
import com.phoneuse.agent.ui.components.MonochromePrimaryButton
import com.phoneuse.agent.ui.permissions.PermissionsScreen
import com.phoneuse.agent.ui.safety.ApprovalDialog
import com.phoneuse.agent.ui.settings.ProviderSettingsScreen
import com.phoneuse.agent.ui.settings.SafetyAndTriggerSettingsScreen
import com.phoneuse.agent.ui.skills.SkillsScreen
import com.phoneuse.agent.ui.theme.AppIcons
import com.phoneuse.agent.ui.theme.LocalPhoneUsePalette
import com.phoneuse.agent.ui.theme.PhoneUseTheme
import kotlinx.coroutines.launch

enum class AppDestination {
    CHAT,
    SKILLS,
    PERMISSIONS,
    PROVIDER_SETTINGS,
    SAFETY_AND_TRIGGERS
}

/**
 * 方案 A（对话优先 + 单一左侧抽屉）根导航壳：
 * - 仅在聊天主页且无弹窗时开启左侧边缘滑动呼出抽屉（`gesturesEnabled` 防冲突）；
 * - 全局严格订阅三大 ViewModel 只读 `StateFlow`，严禁在 UI 层直接调用底层服务或网络。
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
        var currentDestination by remember { mutableStateOf(AppDestination.CHAT) }

        val allowDrawerGesture = currentDestination == AppDestination.CHAT &&
            chatState.pendingApproval == null &&
            !chatState.pendingTurboConfirmation

        ModalNavigationDrawer(
            drawerState = drawerState,
            gesturesEnabled = allowDrawerGesture,
            drawerContent = {
                ModalDrawerSheet(
                    drawerContainerColor = palette.background,
                    drawerContentColor = palette.textPrimary,
                    modifier = Modifier.width(292.dp).fillMaxHeight()
                ) {
                    Column(
                        modifier = Modifier.fillMaxSize().padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        MonochromePrimaryButton(
                            text = "+ 新建对话",
                            onClick = {
                                chatViewModel.createNewSession()
                                currentDestination = AppDestination.CHAT
                                scope.launch { drawerState.close() }
                            },
                            modifier = Modifier.fillMaxWidth().height(42.dp)
                        )

                        Text(
                            text = "历史会话",
                            color = palette.textSecondary,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.padding(top = 4.dp)
                        )

                        LazyColumn(
                            modifier = Modifier.weight(1f).fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            items(chatState.sessions, key = { it.sessionId }) { session ->
                                val selected = session.sessionId == chatState.activeSessionId
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(if (selected) palette.surface else palette.background)
                                        .let {
                                            if (selected) it.border(1.dp, palette.hairline, RoundedCornerShape(10.dp)) else it
                                        }
                                        .clickable {
                                            chatViewModel.selectSession(session.sessionId)
                                            currentDestination = AppDestination.CHAT
                                            scope.launch { drawerState.close() }
                                        }
                                        .padding(horizontal = 10.dp, vertical = 9.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = session.title,
                                            color = palette.textPrimary,
                                            fontSize = 13.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = session.lastStatus.name,
                                            color = palette.textSecondary,
                                            fontSize = 10.sp
                                        )
                                    }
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

                        HorizontalDivider(color = palette.hairline)

                        DrawerShortcutRow(
                            icon = AppIcons.Bolt,
                            label = "技能管理（学习通 / U校园 / 打卡）",
                            onClick = {
                                currentDestination = AppDestination.SKILLS
                                scope.launch { drawerState.close() }
                            }
                        )
                        DrawerShortcutRow(
                            icon = AppIcons.Shield,
                            label = "荣耀 / 红米权限体检",
                            onClick = {
                                permissionsViewModel.refresh()
                                currentDestination = AppDestination.PERMISSIONS
                                scope.launch { drawerState.close() }
                            }
                        )
                        DrawerShortcutRow(
                            icon = AppIcons.Tune,
                            label = "模型路由与安全设置",
                            onClick = {
                                currentDestination = AppDestination.PROVIDER_SETTINGS
                                scope.launch { drawerState.close() }
                            }
                        )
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
                                    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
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
                        onOpenSkillsScreen = { currentDestination = AppDestination.SKILLS },
                        onOpenProviderSettings = { currentDestination = AppDestination.PROVIDER_SETTINGS }
                    )

                    AppDestination.SKILLS -> SkillsScreen(
                        skills = chatState.allSkills,
                        onBack = { currentDestination = AppDestination.CHAT },
                        onToggleSkill = chatViewModel::setSkillEnabled,
                        onUpdateSkillMarkdown = chatViewModel::updateSkillMarkdown,
                        onTriggerSkill = chatViewModel::triggerSkill
                    )

                    AppDestination.PERMISSIONS -> PermissionsScreen(
                        uiState = permissionsState,
                        onBack = { currentDestination = AppDestination.CHAT },
                        onRefresh = permissionsViewModel::refresh,
                        onOpenSettings = permissionsViewModel::openSettings,
                        onRestoreAccessibilityViaShizuku = permissionsViewModel::restoreAccessibilityViaShizuku
                    )

                    AppDestination.PROVIDER_SETTINGS -> ProviderSettingsScreen(
                        uiState = settingsState,
                        onBack = { currentDestination = AppDestination.CHAT },
                        onSaveProvider = settingsViewModel::saveProvider,
                        onDeleteProvider = settingsViewModel::deleteProvider,
                        onSaveModelProfile = settingsViewModel::saveModelProfile,
                        onDeleteModelProfile = settingsViewModel::deleteModelProfile,
                        onFetchModels = settingsViewModel::fetchModels,
                        onTestConnection = settingsViewModel::testConnection,
                        onGenerateExportPayload = settingsViewModel::generateExportPayload,
                        onImportConfig = settingsViewModel::importConfig,
                        onOpenSafetySettings = { currentDestination = AppDestination.SAFETY_AND_TRIGGERS },
                        onClearError = settingsViewModel::clearError
                    )

                    AppDestination.SAFETY_AND_TRIGGERS -> SafetyAndTriggerSettingsScreen(
                        uiState = settingsState,
                        onBack = { currentDestination = AppDestination.PROVIDER_SETTINGS },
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
private fun DrawerShortcutRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onClick: () -> Unit
) {
    val palette = LocalPhoneUsePalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, contentDescription = null, tint = palette.textPrimary, modifier = Modifier.size(18.dp))
        Spacer(modifier = Modifier.width(10.dp))
        Text(label, color = palette.textPrimary, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
