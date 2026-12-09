package com.phoneuse.agent.ui

/**
 * 全局返回键拦截优先级结果：
 * 1. 关闭当前打开的弹窗/底部 Sheet/编辑对话框；
 * 2. 收起展开的左侧抽屉；
 * 3. 从二级页面返回上一级页面（最终回到聊天主页）；
 * 4. 仅在聊天主页且无弹窗、无抽屉时交还系统退出/退后台。
 */
sealed interface BackAction {
    data object DismissOverlay : BackAction
    data object CloseDrawer : BackAction
    data class NavigateTo(val destination: AppDestination) : BackAction
    data object PassToSystem : BackAction
}

/**
 * 纯 Kotlin 导航栈与系统返回键优先级裁决器，支持离线 JVM 单元测试。
 */
class AppBackNavigator(
    initial: AppDestination = AppDestination.CHAT
) {
    private val backStack = ArrayDeque<AppDestination>().apply { addLast(initial) }

    val currentDestination: AppDestination
        get() = backStack.last()

    fun navigateTo(destination: AppDestination) {
        if (destination == AppDestination.CHAT) {
            backStack.clear()
            backStack.addLast(AppDestination.CHAT)
            return
        }
        if (backStack.lastOrNull() != destination) {
            backStack.addLast(destination)
        }
    }

    fun popToPrevious(): AppDestination {
        if (backStack.size > 1) {
            backStack.removeLast()
        }
        return backStack.last()
    }

    fun resolveSystemBack(
        hasOpenOverlay: Boolean,
        isDrawerOpen: Boolean
    ): BackAction {
        if (hasOpenOverlay) return BackAction.DismissOverlay
        if (isDrawerOpen) return BackAction.CloseDrawer
        if (backStack.size > 1) {
            val previous = popToPrevious()
            return BackAction.NavigateTo(previous)
        }
        if (currentDestination != AppDestination.CHAT) {
            backStack.clear()
            backStack.addLast(AppDestination.CHAT)
            return BackAction.NavigateTo(AppDestination.CHAT)
        }
        return BackAction.PassToSystem
    }

    fun shouldInterceptSystemBack(
        hasOpenOverlay: Boolean,
        isDrawerOpen: Boolean
    ): Boolean = hasOpenOverlay || isDrawerOpen || backStack.size > 1 || currentDestination != AppDestination.CHAT
}
