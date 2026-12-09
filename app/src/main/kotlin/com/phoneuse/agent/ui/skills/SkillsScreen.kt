package com.phoneuse.agent.ui.skills

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.phoneuse.agent.data.PresetSkillEntry
import com.phoneuse.agent.ui.components.HairlineCard
import com.phoneuse.agent.ui.components.MonochromeOutlinedButton
import com.phoneuse.agent.ui.components.MonochromePrimaryButton
import com.phoneuse.agent.ui.components.SafetyStatusDot
import com.phoneuse.agent.ui.theme.AppIcons
import com.phoneuse.agent.ui.theme.LocalPhoneUsePalette

/**
 * 第 6 页（7.1）：技能管理页（学习通、U校园、每日打卡 P0 预置技能卡片、规则查看编辑与双入口触发）。
 */
@Composable
fun SkillsScreen(
    skills: List<PresetSkillEntry>,
    onBack: () -> Unit,
    onToggleSkill: (String, Boolean) -> Unit,
    onUpdateSkillMarkdown: (String, String) -> Unit,
    onTriggerSkill: (PresetSkillEntry) -> Unit
) {
    val palette = LocalPhoneUsePalette.current
    var inspectingSkill by remember { mutableStateOf<PresetSkillEntry?>(null) }

    inspectingSkill?.let { entry ->
        var markdownDraft by remember(entry.manifest.id) { mutableStateOf(entry.manifest.markdownBody) }
        AlertDialog(
            onDismissRequest = { inspectingSkill = null },
            containerColor = palette.card,
            title = {
                Text("${entry.displayName} · SKILL.md", color = palette.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            },
            text = {
                OutlinedTextField(
                    value = markdownDraft,
                    onValueChange = { markdownDraft = it },
                    textStyle = androidx.compose.ui.text.TextStyle(
                        fontFamily = FontFamily.Monospace,
                        fontSize = 12.sp,
                        color = palette.textPrimary
                    ),
                    minLines = 8,
                    maxLines = 14,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(
                    enabled = markdownDraft.isNotBlank(),
                    onClick = {
                        onUpdateSkillMarkdown(entry.manifest.id, markdownDraft)
                        inspectingSkill = null
                    }
                ) {
                    Text("保存规则", color = palette.textPrimary, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { inspectingSkill = null }) {
                    Text("关闭", color = palette.textSecondary)
                }
            }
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
                        "技能管理（SKILL.md）",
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
                Text(
                    "已启用的技能将同步显示在聊天输入框左侧 + 菜单中；完整 L1 规则解析引擎将在 P1（M9）接入。",
                    color = palette.textSecondary,
                    fontSize = 12.sp
                )
            }

            items(skills, key = { it.manifest.id }) { entry ->
                val enabled = entry.manifest.enabled
                HairlineCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(entry.displayName, color = palette.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                            Text(
                                "包名：${entry.manifest.targetPackages.joinToString(", ")}",
                                color = palette.textSecondary,
                                fontSize = 11.sp
                            )
                        }
                        Switch(
                            checked = enabled,
                            onCheckedChange = { onToggleSkill(entry.manifest.id, it) },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = palette.onPrimaryAction,
                                checkedTrackColor = palette.primaryAction
                            )
                        )
                    }

                    Spacer(modifier = Modifier.height(6.dp))
                    Text(entry.summary, color = palette.textSecondary, fontSize = 12.sp)
                    Spacer(modifier = Modifier.height(8.dp))

                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .border(1.dp, palette.hairline, RoundedCornerShape(999.dp))
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            SafetyStatusDot(color = palette.colorForSafetyMode(entry.defaultSafetyMode))
                            Spacer(modifier = Modifier.width(5.dp))
                            Text(entry.defaultSafetyMode.name, color = palette.textPrimary, fontSize = 11.sp)
                        }
                        Text(
                            text = "步数上限 ${entry.manifest.maxStepsOverride ?: 40}",
                            color = palette.textSecondary,
                            fontSize = 11.sp
                        )
                    }

                    Spacer(modifier = Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        MonochromeOutlinedButton(
                            text = "查看/编辑 .md",
                            onClick = { inspectingSkill = entry },
                            modifier = Modifier.weight(1f)
                        )
                        MonochromePrimaryButton(
                            text = "立即触发",
                            enabled = enabled,
                            onClick = {
                                SkillTriggerRouter.dispatchTrigger(
                                    skill = entry,
                                    source = SkillTriggerSource.SKILLS_SCREEN,
                                    onExecuteSkill = onTriggerSkill,
                                    onNavigateToChat = onBack
                                )
                            },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }
    }
}
