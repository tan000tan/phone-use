package com.phoneuse.agent.state

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.phoneuse.agent.device.DevicePermissionInspector
import com.phoneuse.agent.device.DevicePermissionReport
import com.phoneuse.agent.device.PermissionCheckResult
import com.phoneuse.agent.device.RomBrand
import com.phoneuse.agent.device.RomSettingsNavigator
import com.phoneuse.agent.device.RomSettingsTarget
import com.phoneuse.agent.di.PhoneUseAppContainer
import com.phoneuse.agent.engine.control.ShizukuAvailability
import com.phoneuse.agent.service.InProcessAccessibilityBridge
import com.phoneuse.agent.service.PhoneUseAccessibilityService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class PermissionsUiState(
    val report: DevicePermissionReport = DevicePermissionInspector.buildPermissionReport(
        romBrand = RomBrand.GENERIC_ANDROID,
        accessibilityEnabled = false,
        overlayGranted = false,
        imeEnabled = false,
        shizukuAvailability = ShizukuAvailability.NOT_INSTALLED,
        ignoringBatteryOptimizations = false
    ),
    val isRestoringAccessibility: Boolean = false,
    val lastRestoreMessage: String? = null
)

/**
 * 荣耀 MagicOS / 红米 HyperOS 权限体检与 Shizuku 一键恢复 ViewModel。
 */
class PermissionsViewModel(
    private val container: PhoneUseAppContainer,
    private val inspector: DevicePermissionInspector? = null,
    private val navigator: RomSettingsNavigator? = null,
    private val snapshotSupplier: (() -> PermissionCheckResult)? = null,
    private val packageName: String = "com.phoneuse.agent"
) : ViewModel() {

    private val _uiState = MutableStateFlow(PermissionsUiState())
    val uiState: StateFlow<PermissionsUiState> = _uiState.asStateFlow()

    init {
        if (inspector != null) {
            viewModelScope.launch {
                InProcessAccessibilityBridge.connectedFlow.collect {
                    refresh()
                }
            }
        }
    }

    fun refresh() {
        val report = when {
            snapshotSupplier != null -> DevicePermissionInspector.buildPermissionReport(snapshotSupplier.invoke())
            inspector != null -> inspector.inspect()
            else -> return
        }
        _uiState.update { it.copy(report = report) }
    }

    fun openSettings(target: RomSettingsTarget, callerContext: Context? = null): Boolean {
        val nav = navigator ?: return false
        return if (callerContext != null) {
            nav.launchSettings(target, _uiState.value.report.romBrand, callerContext)
        } else {
            nav.launchSettings(target, _uiState.value.report.romBrand)
        }
    }

    fun restoreAccessibilityViaShizuku() {
        viewModelScope.launch {
            _uiState.update { it.copy(isRestoringAccessibility = true, lastRestoreMessage = null) }
            val serviceComponent = "$packageName/${PhoneUseAccessibilityService::class.java.name}"
            val outcome = container.shizukuControlChannel.restoreAccessibilityService(serviceComponent)
            val msg = if (outcome.success) {
                outcome.message ?: "已通过 Shizuku 恢复无障碍服务"
            } else {
                outcome.message ?: "Shizuku 恢复失败（${outcome.errorCode}）"
            }
            _uiState.update {
                it.copy(
                    isRestoringAccessibility = false,
                    lastRestoreMessage = msg
                )
            }
            refresh()
        }
    }
}
