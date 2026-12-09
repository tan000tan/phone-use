package com.phoneuse.agent.ui.safety

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.phoneuse.agent.data.ApprovalPopupPosition
import com.phoneuse.agent.di.PendingApprovalUiModel
import com.phoneuse.agent.ui.components.MonochromeOutlinedButton
import com.phoneuse.agent.ui.components.MonochromePrimaryButton
import com.phoneuse.agent.ui.components.SafetyStatusDot
import com.phoneuse.agent.ui.theme.LocalPhoneUsePalette
import kotlinx.coroutines.delay

/**
 * 第 4 页：高危动作审批弹窗（严格对齐 UI_SPEC.md 第五章）。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ApprovalDialog(
    pending: PendingApprovalUiModel,
    position: ApprovalPopupPosition,
    onApprove: (exemptCategoryForSession: Boolean) -> Unit,
    onDeny: () -> Unit,
    onTakeover: () -> Unit
) {
    val presentation = remember(pending) { ApprovalUiModelMapper.map(pending) }
    var exemptForSession by remember(presentation.requestId) { mutableStateOf(false) }
    var remainingSeconds by remember(presentation.requestId) { mutableIntStateOf(presentation.timeoutSeconds) }
    var showZoomedScreenshot by remember(presentation.requestId) { mutableStateOf(false) }

    LaunchedEffect(presentation.requestId) {
        remainingSeconds = presentation.timeoutSeconds
        while (remainingSeconds > 0) {
            delay(1_000L)
            remainingSeconds -= 1
        }
    }

    val thumbnailBitmap: Bitmap? = remember(presentation.screenshotPath) {
        presentation.screenshotPath?.let { path ->
            runCatching { BitmapFactory.decodeFile(path) }.getOrNull()
        }
    }

    if (showZoomedScreenshot && thumbnailBitmap != null) {
        Dialog(
            onDismissRequest = { showZoomedScreenshot = false },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.92f))
                    .clickable { showZoomedScreenshot = false }
                    .padding(16.dp),
                contentAlignment = Alignment.Center
            ) {
                Image(
                    bitmap = thumbnailBitmap.asImageBitmap(),
                    contentDescription = "审批现场截屏大图",
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Fit
                )
            }
        }
    }

    when (position) {
        ApprovalPopupPosition.BOTTOM_SHEET -> {
            ModalBottomSheet(
                onDismissRequest = onDeny,
                containerColor = LocalPhoneUsePalette.current.card,
                contentColor = LocalPhoneUsePalette.current.textPrimary,
                shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp)
            ) {
                ApprovalContentBody(
                    presentation = presentation,
                    remainingSeconds = remainingSeconds,
                    thumbnailBitmap = thumbnailBitmap,
                    exemptForSession = exemptForSession,
                    onToggleExempt = { exemptForSession = it },
                    onZoomScreenshot = { showZoomedScreenshot = true },
                    onApprove = { onApprove(exemptForSession) },
                    onDeny = onDeny,
                    onTakeover = onTakeover,
                    modifier = Modifier.padding(start = 18.dp, end = 18.dp, bottom = 22.dp)
                )
            }
        }

        ApprovalPopupPosition.CENTER_DIALOG -> {
            Dialog(onDismissRequest = onDeny) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = LocalPhoneUsePalette.current.card,
                    border = BorderStroke(1.dp, LocalPhoneUsePalette.current.hairline)
                ) {
                    ApprovalContentBody(
                        presentation = presentation,
                        remainingSeconds = remainingSeconds,
                        thumbnailBitmap = thumbnailBitmap,
                        exemptForSession = exemptForSession,
                        onToggleExempt = { exemptForSession = it },
                        onZoomScreenshot = { showZoomedScreenshot = true },
                        onApprove = { onApprove(exemptForSession) },
                        onDeny = onDeny,
                        onTakeover = onTakeover,
                        modifier = Modifier.padding(18.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun ApprovalContentBody(
    presentation: ApprovalDialogPresentation,
    remainingSeconds: Int,
    thumbnailBitmap: Bitmap?,
    exemptForSession: Boolean,
    onToggleExempt: (Boolean) -> Unit,
    onZoomScreenshot: () -> Unit,
    onApprove: () -> Unit,
    onDeny: () -> Unit,
    onTakeover: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalPhoneUsePalette.current
    val accent = Color(presentation.riskAccentColorArgb)

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                SafetyStatusDot(color = accent)
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = presentation.riskCategoryLabel,
                    color = accent,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
            Text(
                text = "${remainingSeconds}s 后自动拒绝",
                color = palette.textSecondary,
                fontSize = 11.sp
            )
        }

        Text(
            text = "目标应用：${presentation.targetAppPackage}",
            color = palette.textSecondary,
            fontSize = 12.sp
        )

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(palette.surface)
                .border(1.dp, palette.hairline, RoundedCornerShape(10.dp))
                .padding(12.dp)
        ) {
            Text(
                text = presentation.actionSummary,
                color = palette.textPrimary,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium
            )
        }

        if (thumbnailBitmap != null) {
            Image(
                bitmap = thumbnailBitmap.asImageBitmap(),
                contentDescription = "点击放大查看审批现场截屏",
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 140.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .border(1.dp, palette.hairline, RoundedCornerShape(10.dp))
                    .clickable(onClick = onZoomScreenshot),
                contentScale = ContentScale.Crop
            )
        }

        Text(
            text = presentation.antiDriftWarning,
            color = palette.textSecondary,
            fontSize = 11.sp
        )

        // 硬规则：仅非绝对禁区且非 FLAG_SECURE 才展示会话免问勾选框
        if (presentation.showSessionExemptCheckbox) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onToggleExempt(!exemptForSession) },
                verticalAlignment = Alignment.CenterVertically
            ) {
                Checkbox(
                    checked = exemptForSession,
                    onCheckedChange = onToggleExempt,
                    colors = CheckboxDefaults.colors(
                        checkedColor = palette.primaryAction,
                        checkmarkColor = palette.onPrimaryAction
                    )
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = "本任务内同类动作不再询问",
                    color = palette.textPrimary,
                    fontSize = 12.sp
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            MonochromeOutlinedButton(
                text = "拒绝并暂停",
                onClick = onDeny,
                modifier = Modifier.weight(1f),
                accentColor = palette.danger
            )
            MonochromeOutlinedButton(
                text = "我来手动接管",
                onClick = onTakeover,
                modifier = Modifier.weight(1f)
            )
        }

        if (presentation.showApproveButton) {
            MonochromePrimaryButton(
                text = "批准执行",
                onClick = onApprove,
                modifier = Modifier.fillMaxWidth().height(42.dp)
            )
        }
    }
}
