package com.yuilittle.bili

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.Manifest
import android.app.Activity
import android.app.Dialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.animation.PathInterpolator
import android.widget.CheckBox
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import kotlin.math.hypot
import kotlin.math.max

/** Extra flag: when set, MainActivity switches to the account ("我的") page. */
const val EXTRA_SWITCH_TO_ACCOUNT = "main_switch_to_account"

class MainActivity : Activity() {
    private lateinit var pageHost: FrameLayout
    private var bottomNavigation: FrostedBottomNavigation? = null
    private var tabletRail: TabletRailNav? = null
    private var tabletStage: TabletVerticalStage? = null
    /** 按目的地常量索引缓存页面（手机端与平板端共用）。 */
    private val pages = arrayOfNulls<View>(TabletRailNav.DEST_COUNT)
    /** 手机端底栏当前显示的目的地顺序，与 RootPager 页码一一对应。 */
    private var navDests: List<Int> = emptyList()
    private var currentDest = TabletRailNav.DEST_HOME
    private var currentTabletDest = TabletRailNav.DEST_HOME
    /** 已经应用到界面上的导航配置签名，用于从设置页返回时检测变化。 */
    private var appliedNavSignature = ""
    /** 已应用到首页的标签配置签名（推荐 / 热门 / 直播 / 分区 的开关组合）。 */
    private var appliedHomeTabSignature = ""
    private var refreshOnEntry = true
    private var restoredHomeState: Bundle? = null
    private var resumed = false
    private var reducedMotion = false
    private var builtAsTablet = false
    /** 本次进程只做一次自动更新检查，避免 onResume 反复触发。 */
    private var updateCheckStarted = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        reducedMotion = MotionTokens.isReduced(this)
        Theme.init(this)
        builtAsTablet = LayoutMode.isTablet
        PlayerSettingsStore.applyHomeOrientation(this)
        // Paint the window with the current theme colour BEFORE any content so
        // recreate() after night-mode toggle never flashes the light styles.xml
        // windowBackground (#FFFCFA) for one frame.
        window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(COLOR_BACKGROUND))
        // Suppress the default activity cross-fade that fights the circular reveal.
        if (Theme.peekCircularTransition()) {
            overridePendingTransition(0, 0)
        }
        BiliSessionStore.init(this)
        // A new task/activity entry refreshes the feeds; state restoration (such as
        // rotation or process recreation with saved state) keeps the visible feed.
        refreshOnEntry = savedInstanceState == null
        restoredHomeState = savedInstanceState?.getBundle(STATE_HOME) ?: savedInstanceState
        navDests = NavPrefs.visibleDestinations(this, tablet = builtAsTablet)
        appliedNavSignature = navSignature()
        appliedHomeTabSignature = HomeTabPrefs.signature(this)
        val restoredDest = savedInstanceState?.getInt(STATE_CURRENT_DEST, -1) ?: -1
        currentDest = when {
            restoredDest >= 0 && navDests.contains(restoredDest) -> restoredDest
            destinationFor(intent) != null && navDests.contains(destinationFor(intent)!!) -> destinationFor(intent)!!
            else -> navDests.firstOrNull() ?: TabletRailNav.DEST_HOME
        }
        currentTabletDest = savedInstanceState?.getInt(STATE_TABLET_DEST, TabletRailNav.DEST_HOME)
            ?.coerceIn(0, TabletRailNav.DEST_COUNT - 1)
            ?.takeIf { NavPrefs.isEnabled(this, it, tablet = true) }
            ?: if (destinationFor(intent) == TabletRailNav.DEST_PROFILE) TabletRailNav.DEST_PROFILE else TabletRailNav.DEST_HOME
        configureSystemBars()

        val root = FrameLayout(this).apply {
            setBackgroundColor(COLOR_BACKGROUND)
        }

        if (builtAsTablet) {
            // 平板一体化工作台：左侧固定 Navigation Rail（首页/搜索/下载/收藏/历史/我的+夜间）+ 右侧纵向弹簧滚动舞台
            val shell = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setBackgroundColor(COLOR_BACKGROUND)
            }
            val rail = TabletRailNav(
                context = this,
                onSelectDestination = { dest -> showTabletDestination(dest, animate = true) },
                onToggleTheme = { anchor -> toggleDarkModeFromRail(anchor) }
            )
            tabletRail = rail
            val stage = TabletVerticalStage(this)
            tabletStage = stage
            pageHost = stage
            rail.applyVisibility(this)

            shell.addView(
                rail,
                LinearLayout.LayoutParams(
                    dp(TabletRailNav.RAIL_WIDTH_DP),
                    LinearLayout.LayoutParams.MATCH_PARENT
                )
            )
            shell.addView(
                View(this).apply { setBackgroundColor(Ds.colors.lineSoft) },
                LinearLayout.LayoutParams(Ds.hairline(this), LinearLayout.LayoutParams.MATCH_PARENT)
            )
            shell.addView(
                stage,
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f)
            )
            root.addView(
                shell,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                )
            )
            if (BiliSessionStore.isLoggedIn()) {
                BiliSessionStore.preloadProfileIfNeeded(this) { info ->
                    runOnUiThread {
                        (tabletStage?.getPage(TabletRailNav.DEST_PROFILE) as? AccountPageView)?.syncCachedProfile(info)
                    }
                }
            }
            showTabletDestination(currentTabletDest, animate = false)
            setContentView(root)
            playPendingThemeTransition(root)
            requestNotificationPermissionIfNeeded()
            showDisclaimerIfNeeded()
            root.postDelayed({
                if (!isFinishing && !isDestroyed) BiliPlayUrl.prewarm()
            }, 650L)
            return
        }

        // 手机端：保持原左右滑动 RootPager + 悬浮底部胶囊导航（导航项按用户配置生成）
        val pager = RootPager(this)
        pageHost = pager
        pager.setOnPageSelectedListener { index ->
            val dest = navDests.getOrNull(index) ?: TabletRailNav.DEST_HOME
            currentDest = dest
            syncHomeSwipeGuard()
            if (!pager.isTransitioning()) updateActivePage()
            bottomNavigation?.setSelectedIndex(index)
        }
        pager.setOnPageRevealListener { index ->
            when (navDests.getOrNull(index)) {
                TabletRailNav.DEST_HOME ->
                    (pages[TabletRailNav.DEST_HOME] as? HomeFeedView)?.prepareVisible()
                TabletRailNav.DEST_DYNAMIC ->
                    (pages[TabletRailNav.DEST_DYNAMIC] as? FollowingDynamicPageView)?.prepareVisible()
                TabletRailNav.DEST_WATCH_LATER ->
                    (pages[TabletRailNav.DEST_WATCH_LATER] as? WatchLaterPageView)?.onPageActivated()
                TabletRailNav.DEST_FAVORITES ->
                    (pages[TabletRailNav.DEST_FAVORITES] as? MobileFavoritesPageView)?.onPageActivated()
                TabletRailNav.DEST_HISTORY ->
                    (pages[TabletRailNav.DEST_HISTORY] as? TabletHistoryPageView)?.onPageActivated()
                else -> Unit
            }
        }
        pager.setOnPageScrollListener { progress ->
            bottomNavigation?.setScrollProgress(progress)
        }
        root.addView(
            pageHost,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )

        val dock = FrostedBottomNavigation(this).apply {
            setItems(navDests.map { FrostedBottomNavigation.NavItem(it, NavPrefs.labelOf(it)) })
            setOnDestinationSelectedListener { index ->
                navDests.getOrNull(index)?.let { showPage(it) }
            }
            // 已在首页/动态时再点对应项：快速回顶；动态页已在顶部则刷新
            setOnDestinationReselectedListener { index ->
                when (navDests.getOrNull(index)) {
                    TabletRailNav.DEST_HOME ->
                        (pages[TabletRailNav.DEST_HOME] as? HomeFeedView)?.scrollToTop()
                    TabletRailNav.DEST_DYNAMIC -> {
                        val dynamicPage = pages[TabletRailNav.DEST_DYNAMIC] as? FollowingDynamicPageView
                        if (dynamicPage?.scrollToTop() != true) dynamicPage?.refresh()
                    }
                    else -> Unit
                }
            }
        }
        bottomNavigation = dock
        // 项数多时底栏自动变宽；屏宽不足时贴边收窄
        val preferredDockWidth = dp(62 * navDests.size.coerceAtLeast(3))
        val dockWidth = minOf(preferredDockWidth, resources.displayMetrics.widthPixels - dp(32))
        root.addView(
            dock,
            FrameLayout.LayoutParams(
                dockWidth,
                dp(62),
                Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            ).apply {
                bottomMargin = dp(12)
            }
        )

        if (BiliSessionStore.isLoggedIn()) {
            BiliSessionStore.preloadProfileIfNeeded(this) { info ->
                runOnUiThread {
                    (pages[TabletRailNav.DEST_PROFILE] as? AccountPageView)?.syncCachedProfile(info)
                }
            }
        }
        navDests.forEach { obtainPage(it) }
        pager.showPage(navDests.indexOf(currentDest).coerceAtLeast(0), animate = false)
        syncHomeSwipeGuard()
        setContentView(root)
        playPendingThemeTransition(root)
        requestNotificationPermissionIfNeeded()
        showDisclaimerIfNeeded()
        // 冷启动空闲阶段预热 WBI 密钥与匿名 buvid（合并单飞），首屏稳定后点开视频或搜索无需再临时握手
        root.postDelayed({
            if (!isFinishing && !isDestroyed) BiliPlayUrl.prewarm()
        }, 650L)
        bottomNavigation?.setSelectedIndex(navDests.indexOf(currentDest).coerceAtLeast(0))
        root.post {
            bottomNavigation?.alpha = 1f
            bottomNavigation?.translationY = 0f
        }
    }

    private fun showTabletDestination(dest: Int, animate: Boolean) {
        val stage = tabletStage ?: return
        currentTabletDest = dest.coerceIn(0, TabletRailNav.DEST_COUNT - 1)
        tabletRail?.setSelectedDestination(currentTabletDest)
        stage.showPage(currentTabletDest, { createTabletPage(currentTabletDest) }, animate = animate)
        updateActivePage()
    }

    private fun createTabletPage(dest: Int): View = when (dest) {
        TabletRailNav.DEST_HOME -> HomeFeedView(this, refreshOnEntry, restoredHomeState).also {
            restoredHomeState = null
            pages[TabletRailNav.DEST_HOME] = it
        }
        TabletRailNav.DEST_SEARCH -> TabletSearchPageView(this)
        TabletRailNav.DEST_DYNAMIC -> FollowingDynamicPageView(this).also {
            pages[TabletRailNav.DEST_DYNAMIC] = it
        }
        TabletRailNav.DEST_DOWNLOADS -> DownloadPageView(this, initialTab = DownloadPageView.TAB_VIDEO, onClose = null)
        TabletRailNav.DEST_FAVORITES -> TabletFavoritesPageView(this)
        TabletRailNav.DEST_HISTORY -> TabletHistoryPageView(this)
        TabletRailNav.DEST_WATCH_LATER -> WatchLaterPageView(this)
        TabletRailNav.DEST_MESSAGE -> MessageCenterPageView(this, showBack = false)
        else -> AccountPageView(this).also { pages[TabletRailNav.DEST_PROFILE] = it }
    }

    private fun toggleDarkModeFromRail(anchor: View) {
        val next = !Theme.isDark
        try {
            val content = window.decorView.findViewById<View>(android.R.id.content) ?: window.decorView
            val anchorLoc = IntArray(2)
            val contentLoc = IntArray(2)
            anchor.getLocationOnScreen(anchorLoc)
            content.getLocationOnScreen(contentLoc)
            val cx = anchorLoc[0] - contentLoc[0] + anchor.width / 2f
            val cy = anchorLoc[1] - contentLoc[1] + anchor.height / 2f
            val bmp = Bitmap.createBitmap(
                content.width.coerceAtLeast(1),
                content.height.coerceAtLeast(1),
                Bitmap.Config.ARGB_8888
            )
            content.draw(Canvas(bmp))
            Theme.prepareCircularTransition(bmp, cx, cy, expand = next)
        } catch (_: Exception) {
        }
        Theme.setDark(this, next)
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
        recreate()
    }

    override fun onResume() {
        super.onResume()
        // 从设置页改完主页方向返回时重新应用
        PlayerSettingsStore.applyHomeOrientation(this)
        resumed = true
        // 首页标签的显示项变了（设置 → 首页标签）就整页重建，保证滑动页顺序与标签一致
        val homeTabSignature = HomeTabPrefs.signature(this)
        if (homeTabSignature != appliedHomeTabSignature) {
            appliedHomeTabSignature = homeTabSignature
            recreate()
            return
        }
        if (navSignature() != appliedNavSignature) applyNavConfigChange()
        updateActivePage()
        maybeAutoCheckUpdate()
        ClipboardLinkWatcher.onResume(this)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        // Android 10+ 只有获得焦点的应用才能读剪贴板，所以拿到焦点后再检测一次
        if (hasFocus) ClipboardLinkWatcher.onFocus(this)
    }

    /** 首页自带「推荐 / 热门 / 直播 / 分区」标签滑动时，关闭根容器的左右滑动，避免手势互相抢。 */
    private fun syncHomeSwipeGuard() {
        if (builtAsTablet) return
        val home = pages[TabletRailNav.DEST_HOME] as? HomeFeedView
        (pageHost as? RootPager)?.swipeEnabled =
            currentDest != TabletRailNav.DEST_HOME || home?.canSwipeTabs() == false
    }

    private fun navSignature(): String =
        NavPrefs.visibleDestinations(this, builtAsTablet).joinToString(",")

    /** 从「设置 → 导航栏」返回后同步侧边栏 / 底栏的显示项。 */
    private fun applyNavConfigChange() {
        appliedNavSignature = navSignature()
        if (builtAsTablet) {
            tabletRail?.applyVisibility(this)
            if (!NavPrefs.isEnabled(this, currentTabletDest, tablet = true)) {
                showTabletDestination(TabletRailNav.DEST_HOME, animate = false)
            } else {
                tabletRail?.setSelectedDestination(currentTabletDest)
            }
            return
        }
        val dest = currentDest.takeIf { navDests.contains(it) } ?: TabletRailNav.DEST_HOME
        currentDest = dest
        // 手机端底栏项与 RootPager 页一一对应，重建最稳妥
        recreate()
    }

    /**
     * 启动时的静默更新检查：受「自动检查更新」开关控制，每天最多一次，
     * 同一版本被忽略后不再弹窗。
     */
    private fun maybeAutoCheckUpdate() {
        if (updateCheckStarted) return
        if (!UpdateChecker.shouldAutoCheck(this)) return
        updateCheckStarted = true
        UpdateChecker.check(this) { release, error ->
            if (isFinishing || isDestroyed) return@check
            if (error != null || release == null) return@check
            val current = UpdateChecker.currentVersionName(this)
            if (!UpdateChecker.isNewer(release, current)) return@check
            if (UpdateChecker.dismissedTag(this) == release.tag) return@check
            showUpdatePrompt(release, current)
        }
    }

    /** 自动检查发现新版本时的弹窗（可忽略该版本）。 */
    private fun showUpdatePrompt(release: UpdateChecker.Release, currentVersion: String) {
        val dialog = android.app.Dialog(this)
        dialog.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
        dialog.setCancelable(true)
        dialog.setCanceledOnTouchOutside(true)
        dialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(0x00000000))
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = Ds.card(this@MainActivity, COLOR_SURFACE, Ds.colors.lineSoft, Ds.Radius.dialog)
            setPadding(dp(22), dp(22), dp(22), dp(18))
        }
        panel.addView(TextView(this).apply {
            text = "发现新版本 ${release.tag}"
            textSize = 17f
            typeface = Ds.display(bold = true)
            setTextColor(COLOR_INK)
        })
        panel.addView(TextView(this).apply {
            text = "当前版本 v$currentVersion，可前往网盘下载更新。"
            textSize = 13f
            typeface = Ds.body()
            setTextColor(COLOR_MUTED)
            setPadding(0, dp(6), 0, 0)
        })
        panel.addView(TextView(this).apply {
            text = "前往网盘下载"
            textSize = 14f
            typeface = Ds.body(true)
            gravity = Gravity.CENTER
            setTextColor(COLOR_ON_ROSE)
            background = Ds.pill(this@MainActivity, COLOR_ROSE)
            setPadding(dp(20), dp(10), dp(20), dp(10))
            Ds.bindPressFeedback(this, 0.96f)
            setOnClickListener {
                try {
                    startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(UpdateChecker.PAN_URL)))
                } catch (_: Exception) {
                    Toast.makeText(this@MainActivity, "没有可用的浏览器", Toast.LENGTH_SHORT).show()
                }
                dialog.dismiss()
            }
        }, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(18) })
        panel.addView(TextView(this).apply {
            text = "网盘密码：${UpdateChecker.PAN_PASSWORD}（点击复制）"
            textSize = 13f
            typeface = Ds.body()
            gravity = Gravity.CENTER
            setTextColor(COLOR_ROSE)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            setOnClickListener {
                val cm = getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                cm.setPrimaryClip(android.content.ClipData.newPlainText("YuiBiliX 网盘密码", UpdateChecker.PAN_PASSWORD))
                Toast.makeText(this@MainActivity, "网盘密码已复制", Toast.LENGTH_SHORT).show()
            }
        }, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ))
        panel.addView(TextView(this).apply {
            text = "忽略此版本"
            textSize = 13f
            typeface = Ds.body()
            gravity = Gravity.CENTER
            setTextColor(COLOR_MUTED)
            setPadding(dp(12), dp(6), dp(12), dp(6))
            setOnClickListener {
                UpdateChecker.dismiss(this@MainActivity, release.tag)
                dialog.dismiss()
            }
        }, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ))
        dialog.setContentView(panel)
        dialog.show()
        LayoutMode.applyDialogWidth(dialog, this, maxTabletDp = 440)
    }

    override fun onPause() {
        resumed = false
        updateActivePage()
        ClipboardLinkWatcher.onPause(this)
        super.onPause()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        destinationFor(intent)?.let { dest ->
            if (builtAsTablet) {
                showTabletDestination(
                    if (dest == TabletRailNav.DEST_PROFILE) TabletRailNav.DEST_PROFILE else TabletRailNav.DEST_HOME,
                    animate = true
                )
            } else {
                showPage(dest)
            }
        }
    }

    @Suppress("DEPRECATION")
    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (builtAsTablet) {
            val curView = tabletStage?.getPage(currentTabletDest)
            if (curView is TabletSearchPageView && curView.handleBack()) return
            if (curView is DownloadPageView && curView.handleBack()) return
            if (currentTabletDest != TabletRailNav.DEST_HOME) {
                showTabletDestination(TabletRailNav.DEST_HOME, animate = true)
                return
            }
        }
        super.onBackPressed()
    }

    override fun onDestroy() {
        (tabletStage?.getPage(TabletRailNav.DEST_SEARCH) as? TabletSearchPageView)?.destroy()
        (tabletStage?.getPage(TabletRailNav.DEST_MESSAGE) as? MessageCenterPageView)?.destroy()
        super.onDestroy()
    }

    private fun destinationFor(intent: Intent): Int? = when {
        intent.getBooleanExtra(EXTRA_SWITCH_TO_ACCOUNT, false) -> TabletRailNav.DEST_PROFILE
        else -> null
    }

    private fun updateActivePage() {
        if (builtAsTablet) {
            (tabletStage?.getPage(TabletRailNav.DEST_HOME) as? HomeFeedView)
                ?.setActive(resumed && currentTabletDest == TabletRailNav.DEST_HOME)
            (tabletStage?.getPage(TabletRailNav.DEST_PROFILE) as? AccountPageView)
                ?.setActive(resumed && currentTabletDest == TabletRailNav.DEST_PROFILE)
            (tabletStage?.getPage(TabletRailNav.DEST_DOWNLOADS) as? DownloadPageView)
                ?.setActive(resumed && currentTabletDest == TabletRailNav.DEST_DOWNLOADS)
            (tabletStage?.getPage(TabletRailNav.DEST_DYNAMIC) as? FollowingDynamicPageView)
                ?.setActive(resumed && currentTabletDest == TabletRailNav.DEST_DYNAMIC)
            if (resumed) {
                when (currentTabletDest) {
                    TabletRailNav.DEST_SEARCH ->
                        (tabletStage?.getPage(TabletRailNav.DEST_SEARCH) as? TabletSearchPageView)?.onPageActivated()
                    TabletRailNav.DEST_FAVORITES ->
                        (tabletStage?.getPage(TabletRailNav.DEST_FAVORITES) as? TabletFavoritesPageView)?.onPageActivated()
                    TabletRailNav.DEST_HISTORY ->
                        (tabletStage?.getPage(TabletRailNav.DEST_HISTORY) as? TabletHistoryPageView)?.onPageActivated()
                    TabletRailNav.DEST_WATCH_LATER ->
                        (tabletStage?.getPage(TabletRailNav.DEST_WATCH_LATER) as? WatchLaterPageView)?.onPageActivated()
                    TabletRailNav.DEST_MESSAGE ->
                        (tabletStage?.getPage(TabletRailNav.DEST_MESSAGE) as? MessageCenterPageView)
                            ?.setActive(true)
                }
            }
            return
        }
        (pages[TabletRailNav.DEST_HOME] as? HomeFeedView)
            ?.setActive(resumed && currentDest == TabletRailNav.DEST_HOME)
        (pages[TabletRailNav.DEST_DYNAMIC] as? FollowingDynamicPageView)
            ?.setActive(resumed && currentDest == TabletRailNav.DEST_DYNAMIC)
        (pages[TabletRailNav.DEST_PROFILE] as? AccountPageView)
            ?.setActive(resumed && currentDest == TabletRailNav.DEST_PROFILE)
        if (resumed) {
            when (currentDest) {
                TabletRailNav.DEST_WATCH_LATER ->
                    (pages[TabletRailNav.DEST_WATCH_LATER] as? WatchLaterPageView)?.onPageActivated()
                TabletRailNav.DEST_FAVORITES ->
                    (pages[TabletRailNav.DEST_FAVORITES] as? MobileFavoritesPageView)?.onPageActivated()
                TabletRailNav.DEST_HISTORY ->
                    (pages[TabletRailNav.DEST_HISTORY] as? TabletHistoryPageView)?.onPageActivated()
            }
        }
    }

    /** Android 13+ 需要运行时授予通知权限，后台下载进度通知依赖它。 */
    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                try {
                    requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 4201)
                } catch (_: Throwable) {
                }
            }
        }
    }

    /** First launch: show the disclaimer dialog; "取消" exits the app. */
    private fun showDisclaimerIfNeeded() {        val prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
        if (prefs.getBoolean(KEY_DISCLAIMER_ACCEPTED, false)) return

        val dialog = Dialog(this)
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(24), dp(24), dp(20))
            background = Ds.card(this@MainActivity, COLOR_CARD, Ds.colors.lineSoft, Ds.Radius.dialog)
        }
        content.addView(TextView(this).apply {
            text = "免责声明"
            textSize = 18f
            typeface = Ds.display(bold = true)
            gravity = Gravity.CENTER
            setTextColor(COLOR_INK)
        }, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        content.addView(TextView(this).apply {
            text = "该应用用于持久化的所有数据均仅明文存储于用户本地!\n" +
                "因使用本项目而产生的任何后果均由用户个人承担,与开发者无关,概不负责。\n" +
                "\"哔哩哔哩\"及\"Bilibili\"名称、LOGO及相关图形是上海幻电信息科技有限公司的注册商标或商标。\n" +
                "本项目与哔哩哔哩及其关联公司无任何关联、合作、授权或背书等关系。"
            textSize = 13f
            typeface = Ds.body()
            setLineSpacing(dp(6).toFloat(), 1f)
            setTextColor(COLOR_MUTED)
            setPadding(0, dp(16), 0, 0)
        }, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        val agreeBox = CheckBox(this).apply {
            text = "我已阅读免责声明，继续使用"
            textSize = 13f
            typeface = Ds.body()
            setTextColor(COLOR_INK)
            setPadding(0, dp(12), 0, 0)
        }
        content.addView(agreeBox, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        val buttonRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, dp(20), 0, 0)
        }
        val cancelButton = TextView(this).apply {
            text = "取消"
            textSize = 14f
            typeface = Ds.body()
            gravity = Gravity.CENTER
            setTextColor(COLOR_MUTED)
            background = Ds.pill(this@MainActivity, COLOR_SURFACE, Ds.colors.lineSoft)
            isClickable = true
        }
        val confirmButton = TextView(this).apply {
            text = "确定"
            textSize = 14f
            typeface = Ds.body(true)
            gravity = Gravity.CENTER
            setTextColor(COLOR_ON_ROSE)
            background = Ds.pill(this@MainActivity, COLOR_ROSE)
            isClickable = true
            isEnabled = false
            alpha = 0.4f
        }
        agreeBox.setOnCheckedChangeListener { _, checked ->
            confirmButton.isEnabled = checked
            confirmButton.alpha = if (checked) 1f else 0.4f
        }
        cancelButton.setOnClickListener {
            dialog.dismiss()
            finishAffinity()
        }
        confirmButton.setOnClickListener {
            prefs.edit().putBoolean(KEY_DISCLAIMER_ACCEPTED, true).apply()
            dialog.dismiss()
        }
        buttonRow.addView(cancelButton, LinearLayout.LayoutParams(0, dp(44), 1f))
        buttonRow.addView(confirmButton, LinearLayout.LayoutParams(0, dp(44), 1f).apply {
            leftMargin = dp(12)
        })
        content.addView(buttonRow, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        dialog.setContentView(content)
        dialog.setCancelable(false)
        dialog.setCanceledOnTouchOutside(false)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        dialog.window?.setLayout(
            minOf(resources.displayMetrics.widthPixels - dp(48), dp(420)),
            android.view.ViewGroup.LayoutParams.WRAP_CONTENT
        )
        dialog.show()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt(STATE_CURRENT_DEST, currentDest)
        outState.putInt(STATE_TABLET_DEST, currentTabletDest)
        val home = (if (builtAsTablet) {
            tabletStage?.getPage(TabletRailNav.DEST_HOME)
        } else {
            pages[TabletRailNav.DEST_HOME]
        }) as? HomeFeedView
        val homeState = if (home == null) restoredHomeState else Bundle().also { home.saveState(it) }
        if (homeState != null) outState.putBundle(STATE_HOME, homeState)
        super.onSaveInstanceState(outState)
    }

    private fun obtainPage(dest: Int): View {
        pages[dest]?.let { return it }
        val page = createRootPage(dest).apply {
            contentDescription = pageDescription(dest)
        }
        (pageHost as RootPager).addPage(page)
        pages[dest] = page
        return page
    }

    private fun createRootPage(dest: Int): View = when (dest) {
        TabletRailNav.DEST_HOME -> HomeFeedView(this, refreshOnEntry, restoredHomeState).also {
            restoredHomeState = null
        }
        TabletRailNav.DEST_DYNAMIC -> FollowingDynamicPageView(this)
        TabletRailNav.DEST_DOWNLOADS ->
            DownloadPageView(this, initialTab = DownloadPageView.TAB_VIDEO, onClose = null)
        TabletRailNav.DEST_FAVORITES -> MobileFavoritesPageView(this)
        TabletRailNav.DEST_HISTORY -> TabletHistoryPageView(this)
        TabletRailNav.DEST_WATCH_LATER -> WatchLaterPageView(this)
        else -> AccountPageView(this)
    }

    /** 根页面切换：底栏点击与左右滑动走同一个滑动容器。 */
    private fun showPage(dest: Int) {
        val index = navDests.indexOf(dest)
        if (index < 0) return
        if (dest == currentDest) {
            bottomNavigation?.setSelectedIndex(index)
            return
        }
        if (dest == TabletRailNav.DEST_HOME) (pages[TabletRailNav.DEST_HOME] as? HomeFeedView)?.prepareVisible()
        currentDest = dest
        bottomNavigation?.setSelectedIndex(index)
        (pageHost as? RootPager)?.showPage(index, animate = !reducedMotion)
        syncHomeSwipeGuard()
        if ((pageHost as? RootPager)?.isTransitioning() != true) {
            updateActivePage()
        }
    }

    private fun configureSystemBars() {
        Theme.applySystemBars(this)
    }

    /**
     * Circular theme hand-off after night-mode toggle:
     * - expand=true  (light→dark): old light screenshot is punched open from the
     *   switch, revealing the new dark content underneath (night spreads out).
     * - expand=false (dark→light): old dark screenshot is clipped to a shrinking
     *   circle that collapses into the switch (night is sucked back in).
     */
    private fun playPendingThemeTransition(root: FrameLayout) {
        val pending = Theme.consumeCircularTransition() ?: return
        val (bitmap, center, expand) = pending
        if (reducedMotion) {
            bitmap.recycle()
            return
        }
        val cx = center.first
        val cy = center.second
        // Smooth theme switch: subtle fade-out of the previous window snapshot
        // when reduced motion is enabled, or fast snappy circular reveal from
        // the toggle switch.
        val overlay = object : View(this) {
            private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            private val path = Path()
            private val destination = RectF()
            var radius = 0f
            var modeExpand = true

            override fun onDraw(canvas: Canvas) {
                if (width <= 0 || height <= 0 || bitmap.isRecycled) return
                destination.set(0f, 0f, width.toFloat(), height.toFloat())
                path.rewind()
                path.addCircle(cx, cy, radius.coerceAtLeast(0f), Path.Direction.CW)
                val save = canvas.save()
                if (modeExpand) {
                    if (Build.VERSION.SDK_INT >= 26) canvas.clipOutPath(path)
                    else {
                        @Suppress("DEPRECATION")
                        canvas.clipPath(path, android.graphics.Region.Op.DIFFERENCE)
                    }
                } else canvas.clipPath(path)
                canvas.drawBitmap(bitmap, null, destination, paint)
                canvas.restoreToCount(save)
            }
        }
        overlay.modeExpand = expand
        root.addView(
            overlay,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )
        fun startAnim(maxR: Float) {
            val start = if (expand) 0f else maxR
            val end = if (expand) maxR else 0f
            overlay.radius = start
            ValueAnimator.ofFloat(start, end).apply {
                duration = 380L
                interpolator = MotionTokens.easeOut
                addUpdateListener {
                    overlay.radius = it.animatedValue as Float
                    overlay.invalidate()
                }
                addListener(object : AnimatorListenerAdapter() {
                    private fun cleanup() {
                        root.removeView(overlay)
                        if (!bitmap.isRecycled) bitmap.recycle()
                    }
                    override fun onAnimationEnd(animation: Animator) = cleanup()
                    override fun onAnimationCancel(animation: Animator) = cleanup()
                })
                start()
            }
        }
        if (overlay.width > 0 && overlay.height > 0) {
            val maxR = maxRadius(cx, cy, overlay.width, overlay.height)
            startAnim(maxR)
        } else {
            overlay.addOnLayoutChangeListener(object : View.OnLayoutChangeListener {
                override fun onLayoutChange(
                    v: View, left: Int, top: Int, right: Int, bottom: Int,
                    oldLeft: Int, oldTop: Int, oldRight: Int, oldBottom: Int
                ) {
                    overlay.removeOnLayoutChangeListener(this)
                    startAnim(maxRadius(cx, cy, overlay.width, overlay.height))
                }
            })
        }
    }

    private fun maxRadius(cx: Float, cy: Float, w: Int, h: Int): Float {
        val corners = listOf(
            hypot(cx.toDouble(), cy.toDouble()),
            hypot((w - cx).toDouble(), cy.toDouble()),
            hypot(cx.toDouble(), (h - cy).toDouble()),
            hypot((w - cx).toDouble(), (h - cy).toDouble())
        )
        return (corners.maxOrNull() ?: 1.0).toFloat() + dp(24).toFloat()
    }

    private fun pageDescription(dest: Int): String = NavPrefs.labelOf(dest)

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density + 0.5f).toInt()

    private companion object {
        const val STATE_CURRENT_DEST = "main_current_dest"
        const val STATE_TABLET_DEST = "main_tablet_dest"
        const val STATE_HOME = "main_home_state"
        const val PREFS_NAME = "yuibili_settings"
        const val KEY_DISCLAIMER_ACCEPTED = "disclaimer_accepted"
    }
}
