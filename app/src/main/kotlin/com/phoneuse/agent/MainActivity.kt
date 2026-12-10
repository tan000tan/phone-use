package com.phoneuse.agent

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.core.view.WindowCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.phoneuse.agent.di.createDevicePermissionInspector
import com.phoneuse.agent.di.createRomSettingsNavigator
import com.phoneuse.agent.state.ChatSessionViewModel
import com.phoneuse.agent.state.PermissionsViewModel
import com.phoneuse.agent.state.SettingsViewModel
import com.phoneuse.agent.ui.PhoneUseAppRoot

/**
 * Phone Use 主宿主 Activity：
 * - 严格遵循 `ARCHITECTURE.md` UI 隔离规范，仅向 Compose 根壳注入三大 `ViewModel`；
 * - 使用 Activity Context 构造 `RomSettingsNavigator`，避免从系统设置跳转时产生任务栈冲突退出；
 * - 在 `onResume` 自动刷新权限状态与无障碍连接状态。
 */
class MainActivity : ComponentActivity() {

    private val container by lazy { (application as PhoneUseApplication).container }
    private var chatViewModelRef: ChatSessionViewModel? = null
    private var permissionsViewModelRef: PermissionsViewModel? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)

        val factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = when (modelClass) {
                ChatSessionViewModel::class.java -> ChatSessionViewModel(container) as T
                SettingsViewModel::class.java -> SettingsViewModel(container) as T
                PermissionsViewModel::class.java -> PermissionsViewModel(
                    container = container,
                    inspector = createDevicePermissionInspector(applicationContext, container),
                    navigator = createRomSettingsNavigator(this@MainActivity),
                    packageName = packageName
                ) as T
                else -> error("Unknown ViewModel class: ${modelClass.name}")
            }
        }

        val provider = ViewModelProvider(this, factory)
        val chatViewModel = provider[ChatSessionViewModel::class.java].also { chatViewModelRef = it }
        val settingsViewModel = provider[SettingsViewModel::class.java]
        val permissionsViewModel = provider[PermissionsViewModel::class.java].also { permissionsViewModelRef = it }

        setContent {
            PhoneUseAppRoot(
                chatViewModel = chatViewModel,
                settingsViewModel = settingsViewModel,
                permissionsViewModel = permissionsViewModel
            )
        }
    }

    override fun onStart() {
        super.onStart()
        container.isMainActivityForeground.value = true
    }

    override fun onResume() {
        super.onResume()
        permissionsViewModelRef?.refresh()
        chatViewModelRef?.refreshAccessibilityStatus()
    }

    override fun onStop() {
        container.isMainActivityForeground.value = false
        super.onStop()
    }
}
