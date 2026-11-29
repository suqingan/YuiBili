package com.yuilittle.bili

import android.content.Context

/**
 * 底栏 / 侧边栏的显示配置。
 *
 * - 平板（左侧 Navigation Rail）：首页、搜索、收藏、历史 固定；动态、下载、稍后再看 可选。
 * - 手机（底部胶囊 Dock）：首页、我的 固定；动态、下载、收藏、历史、稍后再看 可选。
 *
 * 两套模式的开关各自独立存储，切回另一套布局时不会互相覆盖。
 */
object NavPrefs {

    private const val PREFS = "yuibili_nav"
    private const val KEY_PHONE_PREFIX = "phone_"
    private const val KEY_TABLET_PREFIX = "tablet_"

    /** 平板侧边栏固定项（「我的」「消息」为底部常驻入口，不参与可选配置）。 */
    private val TABLET_REQUIRED = setOf(
        TabletRailNav.DEST_HOME,
        TabletRailNav.DEST_SEARCH,
        TabletRailNav.DEST_FAVORITES,
        TabletRailNav.DEST_HISTORY,
        TabletRailNav.DEST_MESSAGE,
        TabletRailNav.DEST_PROFILE
    )

    /** 手机底栏固定项。 */
    private val PHONE_REQUIRED = setOf(
        TabletRailNav.DEST_HOME,
        TabletRailNav.DEST_PROFILE
    )

    /** 平板可选项目的默认状态：保留现有动态与下载入口，稍后再看默认收进「我的」。 */
    private fun tabletDefault(dest: Int): Boolean = when (dest) {
        TabletRailNav.DEST_DYNAMIC, TabletRailNav.DEST_DOWNLOADS -> true
        else -> false
    }

    /** 手机可选项目的默认状态：维持原来的「首页 / 动态 / 我的」三项底栏。 */
    private fun phoneDefault(dest: Int): Boolean = dest == TabletRailNav.DEST_DYNAMIC

    fun isRequired(dest: Int, tablet: Boolean): Boolean =
        (if (tablet) TABLET_REQUIRED else PHONE_REQUIRED).contains(dest)

    fun isEnabled(context: Context, dest: Int, tablet: Boolean = LayoutMode.isTablet): Boolean {
        if (isRequired(dest, tablet)) return true
        val defaultValue = if (tablet) tabletDefault(dest) else phoneDefault(dest)
        return prefs(context).getBoolean(key(tablet, dest), defaultValue)
    }

    fun setEnabled(context: Context, dest: Int, enabled: Boolean, tablet: Boolean = LayoutMode.isTablet) {
        if (isRequired(dest, tablet)) return
        prefs(context).edit().putBoolean(key(tablet, dest), enabled).apply()
    }

    /**
     * 当前可见的目的地，按导航顺序返回。
     * 手机端不包含搜索（搜索在首页顶部）；平板端不包含「我的」以外的手机专属页。
     */
    fun visibleDestinations(context: Context, tablet: Boolean = LayoutMode.isTablet): List<Int> =
        if (tablet) {
            val ordered = listOf(
                TabletRailNav.DEST_HOME,
                TabletRailNav.DEST_SEARCH,
                TabletRailNav.DEST_DYNAMIC,
                TabletRailNav.DEST_DOWNLOADS,
                TabletRailNav.DEST_FAVORITES,
                TabletRailNav.DEST_HISTORY,
                TabletRailNav.DEST_WATCH_LATER,
                TabletRailNav.DEST_MESSAGE,
                TabletRailNav.DEST_PROFILE
            )
            ordered.filter { isEnabled(context, it, tablet = true) }
        } else {
            val ordered = listOf(
                TabletRailNav.DEST_HOME,
                TabletRailNav.DEST_DYNAMIC,
                TabletRailNav.DEST_DOWNLOADS,
                TabletRailNav.DEST_FAVORITES,
                TabletRailNav.DEST_HISTORY,
                TabletRailNav.DEST_WATCH_LATER,
                TabletRailNav.DEST_PROFILE
            )
            ordered.filter { isEnabled(context, it, tablet = false) }
        }

    /** 可选项目（用于设置页渲染开关）。 */
    fun optionalDestinations(tablet: Boolean): List<Int> =
        if (tablet) {
            listOf(
                TabletRailNav.DEST_DYNAMIC,
                TabletRailNav.DEST_DOWNLOADS,
                TabletRailNav.DEST_WATCH_LATER
            )
        } else {
            listOf(
                TabletRailNav.DEST_DYNAMIC,
                TabletRailNav.DEST_DOWNLOADS,
                TabletRailNav.DEST_FAVORITES,
                TabletRailNav.DEST_HISTORY,
                TabletRailNav.DEST_WATCH_LATER
            )
        }

    fun labelOf(dest: Int): String = when (dest) {
        TabletRailNav.DEST_HOME -> "首页"
        TabletRailNav.DEST_SEARCH -> "搜索"
        TabletRailNav.DEST_DYNAMIC -> "动态"
        TabletRailNav.DEST_DOWNLOADS -> "下载"
        TabletRailNav.DEST_FAVORITES -> "收藏"
        TabletRailNav.DEST_HISTORY -> "历史"
        TabletRailNav.DEST_WATCH_LATER -> "稍后再看"
        TabletRailNav.DEST_MESSAGE -> "消息"
        else -> "我的"
    }

    private fun key(tablet: Boolean, dest: Int): String =
        (if (tablet) KEY_TABLET_PREFIX else KEY_PHONE_PREFIX) + dest

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
