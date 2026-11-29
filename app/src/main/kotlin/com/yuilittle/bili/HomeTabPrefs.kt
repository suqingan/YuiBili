package com.yuilittle.bili

import android.content.Context

/**
 * 首页顶部标签（推荐 / 热门 / 直播 / 分区）的显示配置。
 *
 * 四个标签都可以在「设置 → 首页标签」里自由开关，但至少保留一个，
 * 否则首页会没有任何内容可看。顺序固定，与官方客户端的直觉一致。
 */
internal object HomeTabPrefs {

    const val TAB_RECOMMEND = 0
    const val TAB_POPULAR = 1
    const val TAB_LIVE = 2
    const val TAB_ZONE = 3

    /** 全部标签，顺序即首页展示顺序。 */
    val ALL: List<Int> = listOf(TAB_RECOMMEND, TAB_POPULAR, TAB_LIVE, TAB_ZONE)

    private const val PREFS = "yuibili_home_tabs"

    fun label(tab: Int): String = when (tab) {
        TAB_RECOMMEND -> "推荐"
        TAB_POPULAR -> "热门"
        TAB_LIVE -> "直播"
        TAB_ZONE -> "分区"
        else -> "推荐"
    }

    fun summary(tab: Int): String = when (tab) {
        TAB_RECOMMEND -> "首页默认的信息流"
        TAB_POPULAR -> "全站综合热门排行"
        TAB_LIVE -> "正在直播的房间"
        TAB_ZONE -> "番剧 / 国创 / 纪录片 / 电影 / 电视剧 / 综艺"
        else -> ""
    }

    fun isEnabled(context: Context, tab: Int): Boolean {
        if (tab !in ALL) return false
        return prefs(context).getBoolean("tab_$tab", true)
    }

    /** 当前启用的标签，顺序固定；若配置被清空则兜底只留「推荐」。 */
    fun enabledTabs(context: Context): List<Int> {
        val enabled = ALL.filter { isEnabled(context, it) }
        return enabled.ifEmpty { listOf(TAB_RECOMMEND) }
    }

    /**
     * 开关某个标签，至少保留一个。
     * @return false 表示这次关闭被拒绝（因为只剩最后一个标签）。
     */
    fun setEnabled(context: Context, tab: Int, enabled: Boolean): Boolean {
        if (tab !in ALL) return false
        if (!enabled) {
            val current = enabledTabs(context)
            if (current.size <= 1 && current.contains(tab)) return false
        }
        prefs(context).edit().putBoolean("tab_$tab", enabled).apply()
        return true
    }

    /** 配置签名，用于从设置页返回时判断是否需要重建首页。 */
    fun signature(context: Context): String = enabledTabs(context).joinToString(",")

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
