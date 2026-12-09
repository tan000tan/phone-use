package com.phoneuse.agent.engine.control

/**
 * 已安装应用信息轻量摘要（便于纯 Kotlin JVM 离线单测与 Android PackageManager 桥接）。
 */
data class InstalledAppEntry(
    val packageName: String,
    val label: String
)

/**
 * 应用名 -> Android 包名智能解析器：
 * 1. 若入参本身就是标准包名且存在于已安装列表，直接返回；
 * 2. 优先匹配已安装应用列表的真实应用标签（精确忽略大小写 -> 子串包含）；
 * 3. 兜底查询国内常用应用包名映射表（微信、QQ、学习通、U校园、抖音、支付宝、高德、美团、淘宝、B站等）。
 */
object AppPackageResolver {

    private val PACKAGE_NAME_REGEX = Regex("^[a-zA-Z][a-zA-Z0-9_]*(\\.[a-zA-Z0-9_]+)+$")

    private val KNOWN_APP_PACKAGES: Map<String, String> = linkedMapOf(
        "微信" to "com.tencent.mm",
        "wechat" to "com.tencent.mm",
        "qq" to "com.tencent.mobileqq",
        "腾讯qq" to "com.tencent.mobileqq",
        "学习通" to "com.chaoxing.mobile",
        "超星学习通" to "com.chaoxing.mobile",
        "chaoxing" to "com.chaoxing.mobile",
        "u校园" to "com.unipus.ucampus",
        "u校园ai" to "com.unipus.ucampus",
        "ucampus" to "com.unipus.ucampus",
        "抖音" to "com.ss.android.ugc.aweme",
        "douyin" to "com.ss.android.ugc.aweme",
        "支付宝" to "com.eg.android.AlipayGphone",
        "alipay" to "com.eg.android.AlipayGphone",
        "高德地图" to "com.autonavi.minimap",
        "高德" to "com.autonavi.minimap",
        "美团" to "com.sankuai.meituan",
        "meituan" to "com.sankuai.meituan",
        "淘宝" to "com.taobao.taobao",
        "taobao" to "com.taobao.taobao",
        "哔哩哔哩" to "tv.danmaku.bili",
        "b站" to "tv.danmaku.bili",
        "bilibili" to "tv.danmaku.bili",
        "小红书" to "com.xingin.xhs",
        "xiaohongshu" to "com.xingin.xhs",
        "京东" to "com.jingdong.app.mall",
        "jd" to "com.jingdong.app.mall",
        "拼多多" to "com.xunmeng.pinduoduo",
        "pdd" to "com.xunmeng.pinduoduo",
        "钉钉" to "com.alibaba.android.rimet",
        "dingtalk" to "com.alibaba.android.rimet",
        "企业微信" to "com.tencent.wework",
        "wecom" to "com.tencent.wework",
        "飞书" to "com.ss.android.lark",
        "feishu" to "com.ss.android.lark",
        "知乎" to "com.zhihu.android",
        "zhihu" to "com.zhihu.android",
        "网易云音乐" to "com.netease.cloudmusic",
        "qq音乐" to "com.tencent.qqmusic",
        "chrome" to "com.android.chrome",
        "谷歌浏览器" to "com.android.chrome",
        "浏览器" to "com.android.browser",
        "系统浏览器" to "com.android.browser",
        "设置" to "com.android.settings",
        "系统设置" to "com.android.settings"
    )

    fun isLikelyPackageName(raw: String): Boolean = PACKAGE_NAME_REGEX.matches(raw.trim())

    fun resolve(
        rawQuery: String,
        installedApps: List<InstalledAppEntry> = emptyList()
    ): String? {
        val query = rawQuery.trim()
        if (query.isEmpty()) return null

        val normalized = normalize(query)

        // 1. 若已是标准包名，直接返回
        if (isLikelyPackageName(query)) {
            return query
        }

        // 2. 优先从已安装应用标签精确匹配
        installedApps.firstOrNull { normalize(it.label) == normalized }?.let { return it.packageName }

        // 3. 已安装应用标签子串匹配（优先较短的更贴近目标名称的标签）
        installedApps
            .filter { app ->
                val labelNorm = normalize(app.label)
                labelNorm.isNotEmpty() && (labelNorm.contains(normalized) || normalized.contains(labelNorm))
            }
            .minByOrNull { it.label.length }
            ?.let { return it.packageName }

        // 4. 兜底查询国内常用应用映射表（精确匹配 -> 子串匹配）
        KNOWN_APP_PACKAGES[normalized]?.let { return it }
        KNOWN_APP_PACKAGES.entries.firstOrNull { (alias, _) ->
            normalized.contains(alias) || alias.contains(normalized)
        }?.let { return it.value }

        return null
    }

    private fun normalize(text: String): String =
        text.trim()
            .lowercase()
            .replace(" ", "")
            .replace("　", "")
            .replace("-", "")
            .replace("_", "")
}
