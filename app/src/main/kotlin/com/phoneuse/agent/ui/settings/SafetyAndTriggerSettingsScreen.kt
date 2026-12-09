package com.phoneuse.agent.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.phoneuse.agent.contract.ActionCategory
import com.phoneuse.agent.contract.SafetyInvariants
import com.phoneuse.agent.data.AppThemeMode
import com.phoneuse.agent.data.ApprovalPopupPosition
import com.phoneuse.agent.data.PhysicalStopGesture
import com.phoneuse.agent.data.SttTriggerMode
import com.phoneuse.agent.data.UiPreferences
import com.phoneuse.agent.state.SettingsUiState
import com.phoneuse.agent.ui.components.HairlineCard
import com.phoneuse.agent.ui.components.MonochromePrimaryButton
import com.phoneuse.agent.ui.components.SectionHeaderRow
import com.phoneuse.agent.ui.safety.ApprovalUiModelMapper
import com.phoneuse.agent.ui.theme.AppIcons
import com.phoneuse.agent.ui.theme.LocalPhoneUsePalette

/**
 * 第 6 页（7.3）：安全门禁细粒度策略、禁区黑名单与自定义触发设置页。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SafetyAndTriggerSettingsScreen(
    uiState: SettingsUiState,
    onBack: () -> Unit,
    onUpdateApprovalCategories: (Set<ActionCategory>) -> Unit,
    onAddForbiddenPackage: (String) -> Unit,
    onRemoveForbiddenPackage: (String) -> Unit,
    onUpdateUiPreferences: ((UiPreferences) -> UiPreferences) -> Unit
) {
    val palette = LocalPhoneUsePalette.current
    val policy = uiState.safetyPolicy
    val prefs = uiState.uiPreferences
    var newPkgInput by remember { mutableStateOf("") }

    val configurableCategories = remember {
        listOf(
            ActionCategory.SEND_SOCIAL_MESSAGE,
            ActionCategory.FILE_MODIFY_OR_DELETE,
            ActionCategory.SYSTEM_SETTING_CHANGE,
            ActionCategory.FORM_SUBMIT_OR_CONFIRM,
            ActionCategory.PERMISSION_OR_AUTH_DIALOG,
            ActionCategory.APP_INSTALL_OR_UNINSTALL
        )
    }

    Scaffold(
        containerColor = palette.background,
        topBar = {
            Column(modifier = Modifier.fillMaxWidth().background(palette.background)) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = onBack) {
                        Icon(AppIcons.ArrowBack, contentDescription = "返回", tint = palette.textPrimary)
                    }
                    Text(
                        "安全门禁与交互偏好",
                        color = palette.textPrimary,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                HorizontalDivider(color = palette.hairline)
            }
        }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(innerPadding),
            contentPadding = PaddingValues(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                SectionHeaderRow(
                    title = "1. AUTO 模式高危审批类目",
                    subtitle = "支付/密码/验证码与 FLAG_SECURE 绝对禁区永久锁定拦截"
                )
            }

            item {
                HairlineCard {
                    configurableCategories.forEach { category ->
                        val checked = category in policy.approvalRequiredCategories
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                ApprovalUiModelMapper.categoryDisplayName(category),
                                color = palette.textPrimary,
                                fontSize = 13.sp
                            )
                            Switch(
                                checked = checked,
                                onCheckedChange = { enabled ->
                                    val next = if (enabled) {
                                        policy.approvalRequiredCategories + category
                                    } else {
                                        policy.approvalRequiredCategories - category
                                    }
                                    onUpdateApprovalCategories(next)
                                },
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = palette.onPrimaryAction,
                                    checkedTrackColor = palette.primaryAction
                                )
                            )
                        }
                    }

                    HorizontalDivider(color = palette.hairline, modifier = Modifier.padding(vertical = 6.dp))
                    SafetyInvariants.ABSOLUTE_FORBIDDEN_CATEGORIES.forEach { forbidden ->
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                ApprovalUiModelMapper.categoryDisplayName(forbidden),
                                color = palette.danger,
                                fontSize = 12.sp
                            )
                            Text("已锁定", color = palette.danger, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }

            item {
                SectionHeaderRow(
                    title = "2. 禁区 App 黑名单",
                    subtitle = "命中黑名单包名时禁止任何读屏与点击操作"
                )
            }

            item {
                HairlineCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = newPkgInput,
                            onValueChange = { newPkgInput = it },
                            label = { Text("应用包名（如 com.eg.android.AlipayGphone）") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        MonochromePrimaryButton(
                            text = "添加",
                            enabled = newPkgInput.isNotBlank(),
                            onClick = {
                                onAddForbiddenPackage(newPkgInput)
                                newPkgInput = ""
                            }
                        )
                    }
                    if (policy.forbiddenPackages.isNotEmpty()) {
                        Spacer(modifier = Modifier.height(8.dp))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            policy.forbiddenPackages.sorted().forEach { pkg ->
                                FilterChip(
                                    selected = true,
                                    onClick = { onRemoveForbiddenPackage(pkg) },
                                    label = { Text("$pkg ×", fontSize = 11.sp) }
                                )
                            }
                        }
                    }
                }
            }

            item {
                SectionHeaderRow(title = "3. 弹窗、物理急停与主题偏好")
            }

            item {
                HairlineCard {
                    Text("审批弹窗出现位置", color = palette.textPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(
                            ApprovalPopupPosition.BOTTOM_SHEET to "底部紧凑 Sheet（默认）",
                            ApprovalPopupPosition.CENTER_DIALOG to "屏幕居中卡片"
                        ).forEach { (pos, label) ->
                            FilterChip(
                                selected = prefs.approvalPopupPosition == pos,
                                onClick = { onUpdateUiPreferences { it.copy(approvalPopupPosition = pos) } },
                                label = { Text(label, fontSize = 12.sp) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = palette.primaryAction,
                                    selectedLabelColor = palette.onPrimaryAction
                                )
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))
                    Text("物理急停按键手势（仅任务运行期监听）", color = palette.textPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(
                            PhysicalStopGesture.VOLUME_DOWN_DOUBLE_PRESS to "连按音量减×2",
                            PhysicalStopGesture.VOLUME_UP_DOUBLE_PRESS to "连按音量加×2",
                            PhysicalStopGesture.DISABLED to "关闭物理急停"
                        ).forEach { (gesture, label) ->
                            FilterChip(
                                selected = prefs.physicalStopGesture == gesture,
                                onClick = { onUpdateUiPreferences { it.copy(physicalStopGesture = gesture) } },
                                label = { Text(label, fontSize = 12.sp) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = palette.primaryAction,
                                    selectedLabelColor = palette.onPrimaryAction
                                )
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))
                    Text("语音转文字（STT）触发方式", color = palette.textPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(
                            SttTriggerMode.HOLD_TO_TALK to "按住说话（上滑取消）",
                            SttTriggerMode.TAP_WITH_VAD to "点击 + VAD 自动断句"
                        ).forEach { (mode, label) ->
                            FilterChip(
                                selected = prefs.sttTriggerMode == mode,
                                onClick = { onUpdateUiPreferences { it.copy(sttTriggerMode = mode) } },
                                label = { Text(label, fontSize = 12.sp) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = palette.primaryAction,
                                    selectedLabelColor = palette.onPrimaryAction
                                )
                            )
                        }
                    }

                    PreferenceSwitchRow(
                        label = "语音转写完成后自动发送任务",
                        checked = prefs.autoSendSttResult,
                        onCheckedChange = { checked -> onUpdateUiPreferences { it.copy(autoSendSttResult = checked) } }
                    )
                    PreferenceSwitchRow(
                        label = "显示透明点击圆圈与滑动轨迹叠加层",
                        checked = prefs.visualOverlayEnabled,
                        onCheckedChange = { checked -> onUpdateUiPreferences { it.copy(visualOverlayEnabled = checked) } }
                    )

                    Spacer(modifier = Modifier.height(8.dp))
                    Text("外观主题（适配 OLED 纯黑护眼）", color = palette.textPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(
                            AppThemeMode.SYSTEM to "跟随系统",
                            AppThemeMode.LIGHT to "纯白浅色",
                            AppThemeMode.DARK to "OLED 纯黑"
                        ).forEach { (mode, label) ->
                            FilterChip(
                                selected = prefs.themeMode == mode,
                                onClick = { onUpdateUiPreferences { it.copy(themeMode = mode) } },
                                label = { Text(label, fontSize = 12.sp) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = palette.primaryAction,
                                    selectedLabelColor = palette.onPrimaryAction
                                )
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PreferenceSwitchRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    val palette = LocalPhoneUsePalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, color = palette.textPrimary, fontSize = 13.sp, modifier = Modifier.weight(1f))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = palette.onPrimaryAction,
                checkedTrackColor = palette.primaryAction
            )
        )
    }
}
