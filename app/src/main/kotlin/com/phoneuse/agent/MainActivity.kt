package com.phoneuse.agent

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text

/**
 * M8a 极简壳入口：仅验证全局装配容器 [PhoneUseApplication.container] 就绪；
 * 正式纯黑白极简 Compose 界面将在 M8b 严格按 `UI_SPEC.md` 替换实现。
 */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val appContainer = (application as PhoneUseApplication).container
        val modeLabel = appContainer.appSettingsRepository.safetyPolicyFlow.value.mode.name
        setContent {
            MaterialTheme {
                Surface {
                    Text(text = "Phone Use M8a Ready ($modeLabel)")
                }
            }
        }
    }
}
