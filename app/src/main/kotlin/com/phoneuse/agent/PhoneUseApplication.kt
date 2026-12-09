package com.phoneuse.agent

import android.app.Application
import com.phoneuse.agent.di.PhoneUseAppContainer

/**
 * Phone Use 全局应用入口，持有纯手工单例装配容器 [container]。
 */
class PhoneUseApplication : Application() {

    val container: PhoneUseAppContainer by lazy {
        PhoneUseAppContainer.createAndroid(this)
    }
}
