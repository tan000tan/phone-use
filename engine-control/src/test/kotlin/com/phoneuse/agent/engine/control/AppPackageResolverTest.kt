package com.phoneuse.agent.engine.control

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AppPackageResolverTest {

    @Test
    fun `resolves common Chinese app names to standard Android packages`() {
        assertEquals("com.tencent.mm", AppPackageResolver.resolve("微信"))
        assertEquals("com.tencent.mm", AppPackageResolver.resolve("WeChat"))
        assertEquals("com.chaoxing.mobile", AppPackageResolver.resolve("学习通"))
        assertEquals("com.chaoxing.mobile", AppPackageResolver.resolve("超星学习通"))
        assertEquals("com.unipus.ucampus", AppPackageResolver.resolve("U校园"))
        assertEquals("com.unipus.ucampus", AppPackageResolver.resolve("u校园"))
        assertEquals("com.ss.android.ugc.aweme", AppPackageResolver.resolve("抖音"))
        assertEquals("tv.danmaku.bili", AppPackageResolver.resolve("B站"))
    }

    @Test
    fun `prioritizes installed launcher label match over fallback map and preserves package names`() {
        val installed = listOf(
            InstalledAppEntry("com.custom.campus.app", "我的校园助手"),
            InstalledAppEntry("com.tencent.mm", "微信")
        )
        assertEquals("com.custom.campus.app", AppPackageResolver.resolve("我的校园助手", installed))
        assertEquals("com.custom.campus.app", AppPackageResolver.resolve("校园助手", installed))
        assertEquals("com.tencent.mm", AppPackageResolver.resolve("com.tencent.mm", installed))
        assertNull(AppPackageResolver.resolve("完全不存在的应用XYZ", installed))
    }
}
