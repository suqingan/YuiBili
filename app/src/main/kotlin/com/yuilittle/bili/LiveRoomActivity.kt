package com.yuilittle.bili

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextUtils
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.TextView
import android.widget.Toast
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView

/**
 * 直播间播放页。
 *
 * 布局对齐官方客户端：
 * - 竖屏：顶部 16:9 播放器（左下 暂停/刷新/弹幕开关，右下 画质/全屏），下方直播信息与弹幕列表；
 * - 横屏：左侧播放器、右侧弹幕列表面板，系统栏隐藏进入沉浸模式；
 * - 弹幕来自官方长连接（zlib 协议），叠加层复用视频播放页的 [DanmakuOverlayView]，
 *   显示区域比例、字号、只显示后 N 条等设置与视频播放页共享。
 */
class LiveRoomActivity : Activity() {

    companion object {
        private const val EXTRA_ROOM_ID = "live_room_id"
        private const val EXTRA_TITLE = "live_title"
        private const val EXTRA_OWNER = "live_owner"
        private const val EXTRA_AREA = "live_area"
        private const val EXTRA_ONLINE = "live_online"
        private const val EXTRA_COVER = "live_cover"
        private const val EXTRA_UID = "live_uid"
        private const val EXTRA_FACE = "live_face"

        /** 手势模式：无 / 亮度（左半屏）/ 音量（右半屏）。 */
        private const val GESTURE_NONE = 0
        private const val GESTURE_BRIGHTNESS = 1
        private const val GESTURE_VOLUME = 2

        internal fun open(context: Context, room: LiveRoom) {
            if (room.roomId <= 0L) return
            context.startActivity(
                Intent(context, LiveRoomActivity::class.java)
                    .putExtra(EXTRA_ROOM_ID, room.roomId)
                    .putExtra(EXTRA_TITLE, room.title)
                    .putExtra(EXTRA_OWNER, room.owner)
                    .putExtra(EXTRA_AREA, room.areaName)
                    .putExtra(EXTRA_ONLINE, room.online)
                    .putExtra(EXTRA_COVER, room.cover)
                    .putExtra(EXTRA_UID, room.uid)
                    .putExtra(EXTRA_FACE, room.face)
            )
        }

        /** 仅拿到房间号时的轻量入口（动态开播卡、空间页直播按钮使用）。 */
        internal fun open(
            context: Context,
            roomId: Long,
            title: String = "",
            owner: String = "",
            cover: String = "",
            uid: Long = 0L,
            face: String = ""
        ) {
            if (roomId <= 0L) return
            context.startActivity(
                Intent(context, LiveRoomActivity::class.java)
                    .putExtra(EXTRA_ROOM_ID, roomId)
                    .putExtra(EXTRA_TITLE, title)
                    .putExtra(EXTRA_OWNER, owner)
                    .putExtra(EXTRA_COVER, cover)
                    .putExtra(EXTRA_UID, uid)
                    .putExtra(EXTRA_FACE, face)
            )
        }
    }

    private val handler = Handler(Looper.getMainLooper())
    private val sessionBaseMs = SystemClock.elapsedRealtime()

    // 直播间基础信息
    private var roomId = 0L
    private var roomTitle = ""
    private var roomOwner = ""
    private var roomArea = ""
    private var roomOnline = 0L
    private var roomUid = 0L
    private var roomCover = ""
    private var roomFace = ""

    /** 推流源本身是竖屏（高 > 宽）。只有「竖屏源 + 手机竖屏」才切抖音式沉浸布局。 */
    private var sourcePortrait = false
    /** 当前是否处于抖音式竖屏沉浸布局。 */
    private var immersive = false
    private var following = false
    private var followBusy = false

    // 视图
    private lateinit var root: FrameLayout
    private lateinit var playerArea: FrameLayout
    private lateinit var playerView: PlayerView
    private lateinit var danmakuOverlay: DanmakuOverlayView
    private lateinit var topBar: LinearLayout
    private lateinit var barTitle: TextView
    private lateinit var onlineChip: TextView
    private lateinit var bottomBar: LinearLayout
    private lateinit var playPauseIcon: LivePlayPauseIcon
    private lateinit var danmakuToggle: DanmakuUi.ToggleIconView
    private lateinit var qualityBtn: TextView
    private lateinit var danmakuListBtn: TextView
    private lateinit var fullscreenIcon: LiveFullscreenIcon
    private lateinit var infoBlock: LinearLayout
    private lateinit var infoTitle: TextView
    private lateinit var infoMeta: TextView
    private lateinit var chatPanel: LiveDanmakuPanelView
    private lateinit var statusBox: LinearLayout
    private lateinit var statusText: TextView
    private lateinit var statusAction: TextView

    // 竖屏沉浸（抖音式）布局
    private lateinit var bottomDock: LinearLayout
    private lateinit var immersiveTopBar: LinearLayout
    private lateinit var immersiveBottomBar: LinearLayout
    private lateinit var immersiveChatScrim: LinearLayout
    private lateinit var immersiveChatList: LinearLayout
    private lateinit var immersiveAvatar: ImageView
    private lateinit var immersiveName: TextView
    private lateinit var immersiveMeta: TextView
    private lateinit var followPill: TextView
    private lateinit var immersivePlayPause: LivePlayPauseIcon
    private lateinit var immersiveQualityBtn: TextView
    private lateinit var immersiveDanmakuToggle: DanmakuUi.ToggleIconView
    private lateinit var immersiveFullscreen: LiveFullscreenIcon

    // 播放状态
    private var player: ExoPlayer? = null
    private var playRequest: BiliRequest? = null
    private var playInfo: LivePlayInfo? = null
    private var playUrls: List<String> = emptyList()
    private var playIndex = 0
    private var qualityQn = 10000
    private var retryCount = 0
    private var loadingStream = false
    /** 播放地址请求代次：切换画质会取消上一请求，只有最新一代的回调能落地。 */
    private var streamGeneration = 0

    // 弹幕状态
    private var danmakuClient: LiveDanmakuClient? = null
    private val danmakuHistory = ArrayDeque<DanmakuItem>()

    /** 本房间内被服务端降级过的档位：点了也只会回到当前清晰度，菜单里不再重复展示。 */
    private val unavailableQn = HashSet<Int>()

    private var isLandscape = false
    private var controlsVisible = true
    /** 横屏时是否在画面右侧 1/3 显示半透明弹幕列表。 */
    private var chatListVisible = false

    // 播放区手势：左侧上下滑调亮度、右侧上下滑调音量
    private lateinit var gestureHud: LiveSwipeHudView
    private var gestureMode = GESTURE_NONE
    private var gestureStartY = 0f
    private var gestureStartValue = 0f
    private var gesturePointerId = -1
    private var gestureMoved = false

    private val hideGestureHud = Runnable {
        if (::gestureHud.isInitialized) gestureHud.visibility = View.GONE
    }

    private val danmakuTicker = object : Runnable {
        override fun run() {
            if (isFinishing || isDestroyed) return
            val playing = player?.isPlaying == true
            danmakuOverlay.syncClock(liveNowMs(), playing, 1f)
            handler.postDelayed(this, 120L)
        }
    }

    private val hideControlsTask = Runnable {
        if (player?.isPlaying == true) setControlsVisible(false)
    }

    private val danmakuSettingsListener: (DanmakuSettingsStore.Snapshot) -> Unit = { snapshot ->
        danmakuOverlay.applySettings(snapshot)
        danmakuToggle.setDanmakuEnabled(snapshot.enabled)
        if (::immersiveDanmakuToggle.isInitialized) {
            immersiveDanmakuToggle.setDanmakuEnabled(snapshot.enabled)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        readIntent()
        if (roomId <= 0L) {
            finish()
            return
        }
        PlayerSettingsStore.applyPlaybackOrientation(this)
        window.setBackgroundDrawable(ColorDrawable(Color.BLACK))
        Theme.applySystemBars(this, lightContent = true)

        DanmakuSettingsStore.init(this)
        qualityQn = PlayerSettingsStore.liveQuality(this)

        buildViews()
        setContentView(root)
        setupPlayer()
        applyLayout()
        startDanmaku()

        DanmakuSettingsStore.addListener(danmakuSettingsListener)
        danmakuSettingsListener(DanmakuSettingsStore.snapshot())

        loadStream()
    }

    private fun readIntent() {
        roomId = intent.getLongExtra(EXTRA_ROOM_ID, 0L)
        roomTitle = intent.getStringExtra(EXTRA_TITLE).orEmpty().ifBlank { "直播间 $roomId" }
        roomOwner = intent.getStringExtra(EXTRA_OWNER).orEmpty().ifBlank { "哔哩哔哩主播" }
        roomArea = intent.getStringExtra(EXTRA_AREA).orEmpty()
        roomOnline = intent.getLongExtra(EXTRA_ONLINE, 0L)
        roomUid = intent.getLongExtra(EXTRA_UID, 0L)
        roomCover = intent.getStringExtra(EXTRA_COVER).orEmpty()
        roomFace = intent.getStringExtra(EXTRA_FACE).orEmpty()
    }

    // ─────────────────────────────────────────────────
    //  视图搭建
    // ─────────────────────────────────────────────────

    private fun buildViews() {
        root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }

        playerArea = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }

        playerView = PlayerView(this).apply {
            useController = false
            resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
            setShutterBackgroundColor(Color.BLACK)
            setKeepContentOnPlayerReset(true)
            setBackgroundColor(Color.BLACK)
            isClickable = true
            setOnClickListener { toggleControls() }
            setOnTouchListener { _, event -> handlePlayerGesture(event) }
        }
        playerArea.addView(playerView, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))

        danmakuOverlay = DanmakuOverlayView(this).apply {
            isClickable = false
            isFocusable = false
        }
        playerArea.addView(danmakuOverlay, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))

        buildTopBar()
        bottomDock = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        buildBottomBar()
        buildImmersiveOverlay()
        playerArea.addView(bottomDock, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))
        buildStatusBox()
        buildInfoBlock()

        chatPanel = LiveDanmakuPanelView(this).apply {
            onCloseClick = {
                chatListVisible = false
                applyLayout()
                showControlsBriefly()
            }
        }

        // 手势浮层放最上层，只在滑动时出现，不拦截点击。
        gestureHud = LiveSwipeHudView(this).apply {
            visibility = View.GONE
            isClickable = false
            isFocusable = false
        }
        playerArea.addView(gestureHud, FrameLayout.LayoutParams(
            dp(58), dp(176), Gravity.START or Gravity.CENTER_VERTICAL).apply {
            leftMargin = dp(14)
            rightMargin = dp(14)
        })
    }

    private fun buildTopBar() {
        topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(8), dp(10), dp(14))
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(0xB3000000.toInt(), 0x00000000)
            )
        }

        val back = TextView(this).apply {
            text = "‹"
            textSize = 24f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            background = Ds.circle(0x59000000)
            isClickable = true
            contentDescription = "返回"
            Ds.bindPressFeedback(this, 0.9f)
            setOnClickListener { finish() }
        }
        topBar.addView(back, LinearLayout.LayoutParams(dp(34), dp(34)))

        barTitle = TextView(this).apply {
            text = roomTitle
            textSize = 13f
            typeface = Ds.body(true)
            setTextColor(Color.WHITE)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(dp(8), 0, dp(8), 0)
            setShadowLayer(2f, 0f, 1f, 0x66000000)
        }
        topBar.addView(barTitle, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        onlineChip = TextView(this).apply {
            text = buildOnlineText()
            textSize = 10.5f
            typeface = Ds.body(true)
            gravity = Gravity.CENTER
            setTextColor(0xF2FFFFFF.toInt())
            background = Ds.pill(this@LiveRoomActivity, 0x40000000, 0x2EFFFFFF)
            setPadding(dp(9), dp(3), dp(9), dp(3))
            if (roomOnline <= 0L) visibility = View.GONE
        }
        topBar.addView(onlineChip, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        playerArea.addView(topBar, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP))
    }

    private fun buildBottomBar() {
        bottomBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(10), dp(10), dp(8))
            background = GradientDrawable(
                GradientDrawable.Orientation.BOTTOM_TOP,
                intArrayOf(0xD9000000.toInt(), 0x00000000)
            )
        }

        playPauseIcon = LivePlayPauseIcon(this).apply {
            isClickable = true
            contentDescription = "暂停"
            Ds.bindPressFeedback(this, 0.88f)
            setOnClickListener {
                val exo = player ?: return@setOnClickListener
                if (exo.isPlaying) exo.pause() else exo.play()
                showControlsBriefly()
            }
        }
        bottomBar.addView(playPauseIcon, LinearLayout.LayoutParams(dp(32), dp(32)))

        val refresh = LiveRefreshIcon(this).apply {
            isClickable = true
            contentDescription = "刷新直播"
            Ds.bindPressFeedback(this, 0.88f)
            setOnClickListener {
                retryCount = 0
                loadStream()
                restartDanmaku()
                Toast.makeText(this@LiveRoomActivity, "正在重新连接直播", Toast.LENGTH_SHORT).show()
            }
        }
        bottomBar.addView(refresh, LinearLayout.LayoutParams(dp(32), dp(32)).apply {
            leftMargin = dp(8)
        })

        danmakuToggle = DanmakuUi.ToggleIconView(this, onDarkPlayer = true).apply {
            isClickable = true
            setDanmakuEnabled(DanmakuSettingsStore.snapshot().enabled)
            Ds.bindPressFeedback(this, 0.88f)
            setOnClickListener {
                val next = DanmakuSettingsStore.toggleEnabled()
                toast(if (next.enabled) "弹幕已开启" else "弹幕已关闭")
                showControlsBriefly()
            }
        }
        bottomBar.addView(danmakuToggle, LinearLayout.LayoutParams(dp(34), dp(34)).apply {
            leftMargin = dp(10)
        })

        val settings = DanmakuUi.SettingsIconView(this).apply {
            isClickable = true
            Ds.bindPressFeedback(this, 0.88f)
            setOnClickListener { showDanmakuSettings() }
        }
        bottomBar.addView(settings, LinearLayout.LayoutParams(dp(32), dp(32)).apply {
            leftMargin = dp(4)
        })

        bottomBar.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))

        // 原画左侧：横屏开关半透明弹幕列表（占画面右侧约 1/3）
        danmakuListBtn = TextView(this).apply {
            text = "弹幕列表"
            textSize = 11f
            typeface = Ds.body(true)
            gravity = Gravity.CENTER
            includeFontPadding = false
            setTextColor(Color.WHITE)
            setPadding(dp(10), dp(4), dp(10), dp(4))
            background = Ds.pill(this@LiveRoomActivity, 0x33000000, 0x2EFFFFFF)
            isClickable = true
            Ds.bindPressFeedback(this, 0.90f)
            setOnClickListener {
                chatListVisible = !chatListVisible
                applyLayout()
                showControlsBriefly()
            }
        }
        bottomBar.addView(danmakuListBtn, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, dp(26)).apply { rightMargin = dp(8) })

        qualityBtn = TextView(this).apply {
            text = "画质"
            textSize = 11f
            typeface = Ds.body(true)
            gravity = Gravity.CENTER
            fontFeatureSettings = "tnum"
            maxLines = 1
            includeFontPadding = false
            setTextColor(Color.WHITE)
            setPadding(dp(10), dp(4), dp(10), dp(4))
            background = Ds.pill(this@LiveRoomActivity, 0x33000000, 0x2EFFFFFF)
            isClickable = true
            Ds.bindPressFeedback(this, 0.90f)
            setOnClickListener { showQualityMenu() }
        }
        bottomBar.addView(qualityBtn, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, dp(26)).apply { rightMargin = dp(8) })

        fullscreenIcon = LiveFullscreenIcon(this).apply {
            isClickable = true
            contentDescription = "切换全屏"
            Ds.bindPressFeedback(this, 0.88f)
            setOnClickListener { toggleFullscreen() }
        }
        bottomBar.addView(fullscreenIcon, LinearLayout.LayoutParams(dp(30), dp(30)))

        bottomDock.addView(bottomBar, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
    }

    /**
     * 竖屏沉浸（抖音式）覆盖层：
     * 顶部主播信息（头像/昵称/人气/关注/关闭）、左下滚动弹幕、底部操作条。
     * 只在「竖屏推流源 + 设备竖屏」时显示，横屏源与横屏播放保持原布局。
     */
    private fun buildImmersiveOverlay() {
        // ── 顶部：返回 + 头像 + 主播 + 关注 + 关闭 ──
        immersiveTopBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(8), dp(8), dp(16))
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(0xCC000000.toInt(), 0x00000000)
            )
            visibility = View.GONE
        }
        val back = TextView(this).apply {
            text = "‹"
            textSize = 24f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            background = Ds.circle(0x40000000)
            isClickable = true
            contentDescription = "返回"
            Ds.bindPressFeedback(this, 0.9f)
            setOnClickListener { finish() }
        }
        immersiveTopBar.addView(back, LinearLayout.LayoutParams(dp(32), dp(32)))

        val avatarBox = FrameLayout(this).apply {
            background = Ds.circle(0x00000000, 0x66FFFFFF, dp(1).coerceAtLeast(1))
            clipToOutline = false
            setPadding(dp(1), dp(1), dp(1), dp(1))
        }
        immersiveAvatar = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = Ds.circle(0xFF2A2C33.toInt())
            clipToOutline = true
        }
        avatarBox.addView(immersiveAvatar, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        immersiveTopBar.addView(avatarBox, LinearLayout.LayoutParams(dp(34), dp(34)).apply {
            leftMargin = dp(8)
        })

        val nameBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), 0, dp(6), 0)
        }
        immersiveName = TextView(this).apply {
            text = roomOwner
            textSize = 13f
            typeface = Ds.body(true)
            setTextColor(Color.WHITE)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setShadowLayer(3f, 0f, 1f, 0x99000000.toInt())
        }
        nameBox.addView(immersiveName, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        immersiveMeta = TextView(this).apply {
            text = buildImmersiveMeta()
            textSize = 10.5f
            typeface = Ds.body()
            setTextColor(0xCCFFFFFF.toInt())
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setShadowLayer(3f, 0f, 1f, 0x99000000.toInt())
        }
        nameBox.addView(immersiveMeta, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(1)
        })
        immersiveTopBar.addView(nameBox, LinearLayout.LayoutParams(
            0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        followPill = TextView(this).apply {
            text = "关注"
            textSize = 11.5f
            typeface = Ds.body(true)
            gravity = Gravity.CENTER
            includeFontPadding = false
            setTextColor(Color.WHITE)
            background = Ds.pill(this@LiveRoomActivity, COLOR_ROSE)
            setPadding(dp(12), dp(5), dp(12), dp(5))
            isClickable = true
            Ds.bindPressFeedback(this, 0.94f)
            setOnClickListener { toggleFollow() }
            visibility = if (roomUid > 0L) View.VISIBLE else View.GONE
        }
        immersiveTopBar.addView(followPill, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        val close = TextView(this).apply {
            text = "×"
            textSize = 20f
            typeface = Ds.body(true)
            gravity = Gravity.CENTER
            includeFontPadding = false
            setTextColor(Color.WHITE)
            background = Ds.circle(0x40000000)
            isClickable = true
            contentDescription = "关闭直播间"
            Ds.bindPressFeedback(this, 0.9f)
            setOnClickListener { finish() }
        }
        immersiveTopBar.addView(close, LinearLayout.LayoutParams(dp(30), dp(30)).apply {
            leftMargin = dp(8)
        })

        playerArea.addView(immersiveTopBar, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP))

        // ── 左下：滚动弹幕（半透明，不挡操作） ──
        immersiveChatList = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.BOTTOM
            clipChildren = false
            isClickable = false
            isFocusable = false
        }
        immersiveChatScrim = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.BOTTOM
            setPadding(dp(14), dp(12), dp(72), dp(6))
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(0x00000000, 0x66000000.toInt())
            )
            isClickable = false
            isFocusable = false
            visibility = View.GONE
        }
        immersiveChatScrim.addView(immersiveChatList, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        playerArea.addView(immersiveChatScrim, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, dp(196), Gravity.BOTTOM).apply {
            bottomMargin = dp(78)
        })

        // ── 底部：播放/暂停 + 弹幕列表 + 画质 + 弹幕开关 + 转横屏 ──
        immersiveBottomBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(9), dp(10), dp(10))
            background = GradientDrawable(
                GradientDrawable.Orientation.BOTTOM_TOP,
                intArrayOf(0xD9000000.toInt(), 0x00000000)
            )
            visibility = View.GONE
        }
        immersivePlayPause = LivePlayPauseIcon(this).apply {
            isClickable = true
            contentDescription = "暂停"
            Ds.bindPressFeedback(this, 0.88f)
            setOnClickListener {
                val exo = player ?: return@setOnClickListener
                if (exo.isPlaying) exo.pause() else exo.play()
                showControlsBriefly()
            }
        }
        immersiveBottomBar.addView(immersivePlayPause, LinearLayout.LayoutParams(dp(30), dp(30)))

        val danmakuPill = TextView(this).apply {
            text = "弹幕列表 · 点击查看"
            textSize = 11.5f
            typeface = Ds.body(true)
            gravity = Gravity.CENTER_VERTICAL
            includeFontPadding = false
            setTextColor(0xE6FFFFFF.toInt())
            background = Ds.pill(this@LiveRoomActivity, 0x33FFFFFF, 0x2EFFFFFF)
            setPadding(dp(13), dp(7), dp(13), dp(7))
            isClickable = true
            Ds.bindPressFeedback(this, 0.94f)
            setOnClickListener {
                chatListVisible = true
                applyLayout()
                showControlsBriefly()
            }
        }
        immersiveBottomBar.addView(danmakuPill, LinearLayout.LayoutParams(
            0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
            leftMargin = dp(8)
            rightMargin = dp(8)
        })

        immersiveQualityBtn = TextView(this).apply {
            text = "画质"
            textSize = 11f
            typeface = Ds.body(true)
            gravity = Gravity.CENTER
            fontFeatureSettings = "tnum"
            includeFontPadding = false
            setTextColor(Color.WHITE)
            background = Ds.pill(this@LiveRoomActivity, 0x33000000, 0x2EFFFFFF)
            setPadding(dp(10), dp(4), dp(10), dp(4))
            isClickable = true
            Ds.bindPressFeedback(this, 0.90f)
            setOnClickListener { showQualityMenu() }
        }
        immersiveBottomBar.addView(immersiveQualityBtn, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, dp(26)).apply { rightMargin = dp(8) })

        immersiveDanmakuToggle = DanmakuUi.ToggleIconView(this, onDarkPlayer = true).apply {
            isClickable = true
            setDanmakuEnabled(DanmakuSettingsStore.snapshot().enabled)
            Ds.bindPressFeedback(this, 0.88f)
            setOnClickListener {
                val next = DanmakuSettingsStore.toggleEnabled()
                toast(if (next.enabled) "弹幕已开启" else "弹幕已关闭")
                showControlsBriefly()
            }
        }
        immersiveBottomBar.addView(immersiveDanmakuToggle, LinearLayout.LayoutParams(dp(32), dp(32)).apply {
            rightMargin = dp(6)
        })

        immersiveFullscreen = LiveFullscreenIcon(this).apply {
            isClickable = true
            contentDescription = "切换全屏"
            Ds.bindPressFeedback(this, 0.88f)
            setOnClickListener { toggleFullscreen() }
        }
        immersiveBottomBar.addView(immersiveFullscreen, LinearLayout.LayoutParams(dp(28), dp(28)))

        bottomDock.addView(immersiveBottomBar, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        // 顶部状态栏/挖孔高度交给 insets 处理，避免头像被时间电量压住。
        root.setOnApplyWindowInsetsListener { _, insets ->
            val topInset: Int
            val bottomInset: Int
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                topInset = insets.getInsets(WindowInsets.Type.statusBars()).top
                bottomInset = insets.getInsets(WindowInsets.Type.navigationBars()).bottom
            } else {
                @Suppress("DEPRECATION")
                topInset = insets.systemWindowInsetTop
                @Suppress("DEPRECATION")
                bottomInset = insets.systemWindowInsetBottom
            }
            if (immersive) {
                immersiveTopBar.setPadding(dp(8), dp(8) + topInset, dp(8), dp(16))
                immersiveBottomBar.setPadding(dp(10), dp(9), dp(10), dp(10) + bottomInset)
            } else {
                immersiveTopBar.setPadding(dp(8), dp(8), dp(8), dp(16))
                immersiveBottomBar.setPadding(dp(10), dp(9), dp(10), dp(10))
            }
            insets
        }

        loadImmersiveAvatar()
        applyFollowState()
    }

    private fun buildImmersiveMeta(): String {
        val parts = ArrayList<String>(2)
        if (roomOnline > 0L) parts += "${formatCount(roomOnline)} 人气"
        if (roomArea.isNotBlank()) parts += roomArea
        return if (parts.isEmpty()) "直播中" else parts.joinToString(" · ")
    }

    private fun loadImmersiveAvatar() {
        val url = roomFace.ifBlank { roomCover }
        if (url.isBlank()) return
        CoverLoader.load(immersiveAvatar, url, thumbEdge = dp(120))
    }

    /** 关注按钮的视觉状态（乐观更新由 [toggleFollow] 负责）。 */
    private fun applyFollowState() {
        if (!::followPill.isInitialized) return
        followPill.text = if (following) "已关注" else "关注"
        followPill.setTextColor(if (following) 0xCCFFFFFF.toInt() else Color.WHITE)
        followPill.background = Ds.pill(
            this,
            if (following) 0x33FFFFFF else COLOR_ROSE,
            if (following) 0x33FFFFFF else null
        )
    }

    private fun toggleFollow() {
        if (roomUid <= 0L || followBusy) return
        if (!BiliSessionStore.isLoggedIn()) {
            toast("登录后才能关注主播")
            return
        }
        followBusy = true
        val target = !following
        following = target
        applyFollowState()
        BiliApi.modifyRelation(roomUid, target) { ok, error ->
            followBusy = false
            if (isFinishing || isDestroyed) return@modifyRelation
            if (!ok) {
                following = !target
                applyFollowState()
                toast(error ?: "关注失败，请稍后再试")
            } else {
                toast(if (target) "已关注主播" else "已取消关注")
            }
        }
    }

    /** 竖屏沉浸时把弹幕同步到左下角滚动列表，最多保留 7 条，新的淡入。 */
    private fun appendImmersiveChat(item: LiveDanmaku) {
        if (!immersive || !::immersiveChatList.isInitialized) return
        val row = TextView(this).apply {
            textSize = 12f
            typeface = Ds.body()
            includeFontPadding = false
            setLineSpacing(dp(2).toFloat(), 1f)
            maxLines = 3
            ellipsize = TextUtils.TruncateAt.END
            setShadowLayer(4f, 0f, 1f, 0xCC000000.toInt())
            val builder = SpannableStringBuilder()
            val name = item.user.ifBlank { "匿名用户" }
            builder.append(name)
            builder.append("  ")
            builder.setSpan(
                ForegroundColorSpan(if (item.isAdmin) 0xFFFF8FB0.toInt() else 0xFF8FC4F5.toInt()),
                0, name.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )
            val bodyStart = builder.length
            builder.append(item.text)
            builder.setSpan(
                ForegroundColorSpan(0xFFFFFFFF.toInt()),
                bodyStart, builder.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )
            text = builder
            alpha = 0f
            translationY = dp(6).toFloat()
        }
        immersiveChatList.addView(row, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(3)
        })
        row.animate().alpha(1f).translationY(0f).setDuration(180L).start()
        while (immersiveChatList.childCount > 7) immersiveChatList.removeViewAt(0)
        if (!chatListVisible) immersiveChatScrim.visibility = View.VISIBLE
    }

    /** 控制栏显隐：竖屏沉浸时作用于沉浸覆盖层，其余模式保持原顶部/底部控制条。 */
    private fun chromeTop(): View = if (immersive) immersiveTopBar else topBar
    private fun chromeBottom(): View = if (immersive) immersiveBottomBar else bottomBar

    private fun buildStatusBox() {
        statusBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(18), dp(12), dp(18), dp(12))
            background = Ds.plate(0xA6000000.toInt(), 0x1FFFFFFF, Ds.hairline(this@LiveRoomActivity), dp(14).toFloat())
            visibility = View.VISIBLE
        }
        statusText = TextView(this).apply {
            text = "正在连接直播…"
            textSize = 12.5f
            typeface = Ds.body()
            gravity = Gravity.CENTER
            setTextColor(0xF2FFFFFF.toInt())
        }
        statusBox.addView(statusText, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        statusAction = TextView(this).apply {
            text = "重新连接"
            textSize = 12f
            typeface = Ds.body(true)
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            background = Ds.pill(this@LiveRoomActivity, COLOR_ROSE)
            isClickable = true
            visibility = View.GONE
            setPadding(dp(16), dp(7), dp(16), dp(7))
            Ds.bindPressFeedback(this, 0.94f)
            setOnClickListener {
                retryCount = 0
                loadStream()
                restartDanmaku()
            }
        }
        statusBox.addView(statusAction, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(10)
            gravity = Gravity.CENTER_HORIZONTAL
        })

        playerArea.addView(statusBox, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
    }

    private fun buildInfoBlock() {
        infoBlock = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(12))
            setBackgroundColor(0xFF0B0C10.toInt())
        }
        infoTitle = TextView(this).apply {
            text = roomTitle
            textSize = 16.5f
            typeface = Ds.body(true)
            setTextColor(Color.WHITE)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            setLineSpacing(dp(2).toFloat(), 1f)
        }
        infoBlock.addView(infoTitle, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        infoMeta = TextView(this).apply {
            text = buildMeta()
            textSize = 12f
            typeface = Ds.body()
            setTextColor(0x99FFFFFF.toInt())
            setPadding(0, dp(7), 0, 0)
        }
        infoBlock.addView(infoMeta, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        val hint = TextView(this).apply {
            text = "直播画面存在延迟；卡顿时可点击画面中的刷新按钮重新连接。画面左侧上下滑调亮度、右侧上下滑调音量（可在设置中关闭手势调节）。"
            textSize = 11.5f
            typeface = Ds.body()
            setTextColor(0x59FFFFFF)
            setLineSpacing(dp(3).toFloat(), 1f)
            setPadding(0, dp(10), 0, 0)
        }
        infoBlock.addView(hint, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
    }

    // ─────────────────────────────────────────────────
    //  布局适配（竖屏 / 横屏）
    // ─────────────────────────────────────────────────

    private fun applyLayout() {
        val config = resources.configuration
        val nextLandscape = config.orientation == Configuration.ORIENTATION_LANDSCAPE
        isLandscape = nextLandscape
        // 只有竖屏推流源 + 设备竖屏才切抖音式沉浸；横屏源继续保持原「上播放器下弹幕」布局。
        immersive = !nextLandscape && sourcePortrait

        val dm = resources.displayMetrics
        val screenW = dm.widthPixels
        val screenH = dm.heightPixels

        (playerArea.parent as? ViewGroup)?.removeView(playerArea)
        (infoBlock.parent as? ViewGroup)?.removeView(infoBlock)
        (chatPanel.parent as? ViewGroup)?.removeView(chatPanel)
        root.removeAllViews()

        if (nextLandscape) {
            // 全屏默认是纯直播画面；打开「弹幕列表」后才在右侧 1/3 叠半透明弹幕面板。
            playerView.resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
            root.addView(playerArea, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
            if (chatListVisible) {
                chatPanel.setTranslucent(true)
                root.addView(chatPanel, FrameLayout.LayoutParams(
                    (screenW / 3f).toInt().coerceAtLeast(dp(200)),
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    Gravity.END
                ).apply {
                    // 底部留出控制条高度，避免「隐藏弹幕」/画质按钮被面板盖住。
                    bottomMargin = dp(58)
                })
            } else {
                chatPanel.setTranslucent(false)
            }
            danmakuOverlay.setFullscreenMode(true)
            hideSystemBars()
        } else if (immersive) {
            // 抖音式竖屏：画面等比铺满整屏（中心裁切），信息与弹幕全部叠在画面上。
            playerView.resizeMode = AspectRatioFrameLayout.RESIZE_MODE_ZOOM
            root.addView(playerArea, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
            if (chatListVisible) {
                chatPanel.setTranslucent(true)
                root.addView(chatPanel, FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    (screenH * 0.52f).toInt(),
                    Gravity.BOTTOM
                ).apply {
                    bottomMargin = dp(76)
                })
            } else {
                chatPanel.setTranslucent(false)
            }
            danmakuOverlay.setFullscreenMode(true)
            setImmersiveBars()
            immersiveChatScrim.visibility =
                if (immersiveChatList.childCount > 0 && !chatListVisible) View.VISIBLE else View.GONE
            // 顶部信息条要避开状态栏：等控制条完成布局后按实际高度调整弹幕层位置。
            bottomDock.post {
                if (isFinishing || isDestroyed || !immersive) return@post
                val lp = immersiveChatScrim.layoutParams as? FrameLayout.LayoutParams ?: return@post
                val target = bottomDock.height + dp(4)
                if (lp.bottomMargin != target) {
                    lp.bottomMargin = target
                    immersiveChatScrim.layoutParams = lp
                }
            }
        } else {
            playerView.resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
            val column = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundColor(Color.BLACK)
            }
            val playerHeight = minOf(
                (screenW * 9f / 16f).toInt(),
                (screenH * 0.46f).toInt()
            ).coerceAtLeast(dp(120))
            column.addView(playerArea, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, playerHeight))
            column.addView(infoBlock, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            chatPanel.setTranslucent(false)
            column.addView(chatPanel, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
            root.addView(column, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
            danmakuOverlay.setFullscreenMode(false)
            showSystemBars()
        }

        // 沉浸覆盖层显隐与普通控制条互斥。
        topBar.visibility = if (immersive) View.GONE else View.VISIBLE
        bottomBar.visibility = if (immersive) View.GONE else View.VISIBLE
        topBar.alpha = 1f
        bottomBar.alpha = 1f
        if (::immersiveTopBar.isInitialized) {
            immersiveTopBar.visibility = if (immersive) View.VISIBLE else View.GONE
            immersiveTopBar.alpha = if (immersive) 1f else 1f
            immersiveBottomBar.visibility = if (immersive) View.VISIBLE else View.GONE
            immersiveBottomBar.alpha = 1f
            immersiveChatScrim.visibility =
                if (immersive && immersiveChatList.childCount > 0 && !chatListVisible) {
                    View.VISIBLE
                } else {
                    View.GONE
                }
            controlsVisible = true
        }

        fullscreenIcon.setFullscreen(nextLandscape)
        immersiveFullscreen.setFullscreen(false)
        danmakuListBtn.visibility = if (nextLandscape) View.VISIBLE else View.GONE
        danmakuListBtn.text = if (chatListVisible) "隐藏弹幕" else "弹幕列表"
        // 竖屏时标题在播放区下方展示，顶部栏不再重复，只保留返回与人气。
        barTitle.text = if (nextLandscape) roomTitle else ""
        immersiveQualityBtn.text = qualityBtn.text
        danmakuOverlay.syncClock(liveNowMs(), player?.isPlaying == true, 1f)
    }

    /** 沉浸式系统栏：透明状态栏 + 内容延伸到系统栏下方（与抖音一致）。 */
    private fun setImmersiveBars() {
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isStatusBarContrastEnforced = false
            window.isNavigationBarContrastEnforced = false
        }
        val decor = window.decorView
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.setDecorFitsSystemWindows(false)
            decor.windowInsetsController?.apply {
                systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                show(WindowInsets.Type.statusBars())
            }
        } else {
            @Suppress("DEPRECATION")
            decor.systemUiVisibility = (View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION)
        }
    }

    // ─────────────────────────────────────────────────
    //  播放器
    // ─────────────────────────────────────────────────

    private fun setupPlayer() {
        val http = OkHttpDataSource.Factory(BiliHttp.mediaClient)
            .setDefaultRequestProperties(
                mapOf(
                    "User-Agent" to NETWORK_USER_AGENT,
                    "Referer" to "https://live.bilibili.com/",
                    "Origin" to "https://live.bilibili.com"
                )
            )
        val exo = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(http))
            .build()
        player = exo
        playerView.player = exo
        exo.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_READY) {
                    hideStatus()
                }
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                // 直播播放期间保持屏幕常亮，避免跟随系统息屏时间被灭屏。
                window.decorView.keepScreenOn = isPlaying
                playPauseIcon.setPlaying(isPlaying)
                playPauseIcon.contentDescription = if (isPlaying) "暂停" else "播放"
                if (::immersivePlayPause.isInitialized) {
                    immersivePlayPause.setPlaying(isPlaying)
                    immersivePlayPause.contentDescription = if (isPlaying) "暂停" else "播放"
                }
                if (isPlaying) {
                    scheduleHideControls()
                } else {
                    handler.removeCallbacks(hideControlsTask)
                    setControlsVisible(true)
                }
            }

            /** 推流源本身是竖屏时才启用抖音式沉浸布局（横屏源保持原样）。 */
            override fun onVideoSizeChanged(videoSize: androidx.media3.common.VideoSize) {
                if (videoSize.width <= 0 || videoSize.height <= 0) return
                val portrait = videoSize.height > videoSize.width
                if (portrait == sourcePortrait) return
                sourcePortrait = portrait
                if (!isFinishing && !isDestroyed) applyLayout()
            }

            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                if (playIndex + 1 < playUrls.size) {
                    playIndex++
                    playCurrent()
                } else if (retryCount < 1) {
                    retryCount++
                    loadStream()
                } else {
                    setControlsVisible(true)
                    showError("直播流连接失败，请稍后重试")
                }
            }
        })
    }

    private fun loadStream(fromQualityChange: Boolean = false) {
        // 旧请求直接取消并用代次隔离回调：取消的请求不会再回调，
        // 之前用 loadingStream 布尔锁会让后续切换画质被静默吞掉。
        val generation = ++streamGeneration
        playRequest?.cancel()
        playRequest = null
        loadingStream = true
        if (!fromQualityChange) showStatus("正在连接直播…", actionVisible = false)
        playRequest = LiveApi.fetchPlayInfo(roomId, qualityQn) { info, error ->
            if (generation != streamGeneration) return@fetchPlayInfo
            loadingStream = false
            if (isFinishing || isDestroyed) return@fetchPlayInfo
            if (info == null) {
                showError(error ?: "直播加载失败")
                statusAction.visibility = View.VISIBLE
                return@fetchPlayInfo
            }
            playInfo = info
            qualityQn = info.qn
            qualityBtn.text = info.qualityLabel
            if (::immersiveQualityBtn.isInitialized) immersiveQualityBtn.text = info.qualityLabel
            if (fromQualityChange && info.qn != info.requestedQn) {
                unavailableQn += info.requestedQn
                toast("当前仅可观看 ${info.qualityLabel}")
            }
            playUrls = info.urls
            playIndex = 0
            retryCount = 0
            playCurrent()
        }
    }

    private fun playCurrent() {
        val exo = player ?: return
        val url = playUrls.getOrNull(playIndex) ?: run {
            showError("直播流连接失败，请稍后重试")
            return
        }
        showStatus("正在缓冲…", actionVisible = false)
        // setMediaItem 会在内部按后缀/Content-Type 反射挑选 MediaSource 工厂，
        // 缺少对应模块时同步抛 IllegalStateException（旧版本 HLS 房间即因此闪退），
        // 这里兜底：换下一个可用线路，全部失败则回到列表而不是整个进程崩掉。
        val ok = try {
            exo.setMediaItem(MediaItem.fromUri(url))
            exo.prepare()
            true
        } catch (t: Throwable) {
            false
        }
        if (!ok) {
            if (playIndex + 1 < playUrls.size) {
                playIndex++
                playCurrent()
            } else {
                showError("当前线路无法播放，请切换画质或稍后重试")
            }
            return
        }
        exo.playWhenReady = true
    }

    private fun startDanmaku() {
        if (danmakuClient != null) return
        val client = LiveDanmakuClient(roomId, ::onDanmakuReceived) { connected ->
            chatPanel.setConnectionState(connected)
        }
        danmakuClient = client
        client.start()
    }

    private fun restartDanmaku() {
        danmakuClient?.stop()
        danmakuClient = null
        startDanmaku()
    }

    private fun onDanmakuReceived(item: LiveDanmaku) {
        chatPanel.addDanmaku(item)
        appendImmersiveChat(item)
        val snapshot = DanmakuSettingsStore.snapshot()
        if (!snapshot.enabled) return

        val nowMs = liveNowMs()
        val model = DanmakuItem(
            id = item.id,
            progressMs = nowMs.toInt(),
            text = item.text,
            colorArgb = 0xFF000000.toInt() or (item.color and 0xFFFFFF),
            fontSize = 25,
            mode = DanmakuItem.MODE_SCROLL_NORMAL,
            weight = 0,
            pool = DanmakuItem.POOL_NORMAL,
            flags = 0
        )
        danmakuHistory.addLast(model)
        danmakuOverlay.setSegmentData(0, danmakuHistory.toList(), nowMs)
    }

    // ─────────────────────────────────────────────────
    //  全屏 / 控制栏
    // ─────────────────────────────────────────────────

    private fun toggleFullscreen() {
        if (isLandscape) {
            if (PlayerSettingsStore.orientation(this) == PlayerSettingsStore.OrientationMode.LANDSCAPE) {
                toast("已按设置锁定横屏，可在「设置 - 播放页屏幕方向」中调整")
                return
            }
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            showSystemBars()
        } else {
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            hideSystemBars()
        }
        setControlsVisible(true)
    }

    private fun toggleControls() {
        if (controlsVisible) setControlsVisible(false) else setControlsVisible(true)
    }

    private fun showControlsBriefly() {
        setControlsVisible(true)
        scheduleHideControls()
    }

    private fun setControlsVisible(visible: Boolean) {
        if (controlsVisible == visible) {
            if (visible) scheduleHideControls()
            return
        }
        controlsVisible = visible
        handler.removeCallbacks(hideControlsTask)
        val topChrome = chromeTop()
        val bottomChrome = chromeBottom()
        if (visible) {
            topChrome.visibility = View.VISIBLE
            bottomChrome.visibility = View.VISIBLE
            topChrome.animate().alpha(1f).setDuration(150).start()
            bottomChrome.animate().alpha(1f).setDuration(150).start()
            scheduleHideControls()
        } else {
            topChrome.animate().alpha(0f).setDuration(200)
                .withEndAction { if (!controlsVisible) topChrome.visibility = View.INVISIBLE }
                .start()
            bottomChrome.animate().alpha(0f).setDuration(200)
                .withEndAction { if (!controlsVisible) bottomChrome.visibility = View.INVISIBLE }
                .start()
        }
        // 沉浸模式下控制条隐藏时，左下弹幕保持可见（抖音也是常驻显示）。
        if (::immersiveChatScrim.isInitialized && immersive) {
            immersiveChatScrim.visibility =
                if (immersiveChatList.childCount > 0 && !chatListVisible) View.VISIBLE else View.GONE
        }
    }

    private fun scheduleHideControls() {
        handler.removeCallbacks(hideControlsTask)
        if (player?.isPlaying == true) handler.postDelayed(hideControlsTask, 3600L)
    }

    // ─────────────────────────────────────────────────
    //  播放区手势：左亮度 / 右音量
    // ─────────────────────────────────────────────────

    /**
     * 左半屏上下滑调亮度、右半屏上下滑调音量；轻点仍然切换控制栏。
     * 垂直位移超过阈值才锁定方向，避免误触把点击吃掉。
     */
    private fun handlePlayerGesture(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                gestureStartY = event.y
                gesturePointerId = event.getPointerId(event.actionIndex)
                gestureMode = GESTURE_NONE
                gestureMoved = false
            }

            MotionEvent.ACTION_MOVE -> {
                if (event.getPointerId(event.actionIndex) != gesturePointerId) return true
                val dy = event.y - gestureStartY
                if (gestureMode == GESTURE_NONE) {
                    if (kotlin.math.abs(dy) < dp(10)) return true
                    if (!PlayerSettingsStore.gestureBrightnessVolume(this)) {
                        // 关闭手势调节后只保留轻点切换控制栏，上下滑不再改亮度/音量
                        gestureMoved = true
                        return true
                    }
                    gestureMode = if (event.x < playerView.width / 2f) {
                        GESTURE_BRIGHTNESS
                    } else {
                        GESTURE_VOLUME
                    }
                    gestureStartValue = if (gestureMode == GESTURE_BRIGHTNESS) {
                        currentBrightness()
                    } else {
                        currentVolumeFraction()
                    }
                    gestureMoved = true
                    handler.removeCallbacks(hideControlsTask)
                }
                val span = playerView.height.coerceAtLeast(dp(180)) * 0.72f
                val next = (gestureStartValue - dy / span).coerceIn(0f, 1f)
                if (gestureMode == GESTURE_BRIGHTNESS) applyBrightness(next) else applyVolume(next)
                showGestureHud(gestureMode, next)
                return true
            }

            MotionEvent.ACTION_UP -> {
                val wasGesture = gestureMode != GESTURE_NONE
                gestureMode = GESTURE_NONE
                gesturePointerId = -1
                if (wasGesture) {
                    dismissGestureHudSoon()
                    scheduleHideControls()
                } else if (!gestureMoved) {
                    toggleControls()
                }
                gestureMoved = false
                return true
            }

            MotionEvent.ACTION_CANCEL -> {
                gestureMode = GESTURE_NONE
                gesturePointerId = -1
                gestureMoved = false
                dismissGestureHudSoon()
                return true
            }
        }
        return true
    }

    private fun showGestureHud(mode: Int, value: Float) {
        gestureHud.show(mode, value)
        val lp = gestureHud.layoutParams as FrameLayout.LayoutParams
        val gravity = (if (mode == GESTURE_BRIGHTNESS) Gravity.START else Gravity.END) or
            Gravity.CENTER_VERTICAL
        if (lp.gravity != gravity) {
            lp.gravity = gravity
            gestureHud.layoutParams = lp
        }
        gestureHud.visibility = View.VISIBLE
        handler.removeCallbacks(hideGestureHud)
    }

    private fun dismissGestureHudSoon() {
        handler.removeCallbacks(hideGestureHud)
        handler.postDelayed(hideGestureHud, 700L)
    }

    private fun currentBrightness(): Float {
        val fromWindow = window.attributes.screenBrightness
        if (fromWindow >= 0f) return fromWindow.coerceIn(0f, 1f)
        val system = runCatching {
            Settings.System.getInt(contentResolver, Settings.System.SCREEN_BRIGHTNESS)
        }.getOrDefault(128)
        return (system / 255f).coerceIn(0.02f, 1f)
    }

    private fun applyBrightness(value: Float) {
        val lp = window.attributes
        lp.screenBrightness = value.coerceIn(0.02f, 1f)
        window.attributes = lp
    }

    private fun musicManager(): AudioManager? =
        getSystemService(Context.AUDIO_SERVICE) as? AudioManager

    private fun currentVolumeFraction(): Float {
        val am = musicManager() ?: return 0.5f
        val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        return am.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / max
    }

    private fun applyVolume(value: Float) {
        val am = musicManager() ?: return
        val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val target = Math.round(value.coerceIn(0f, 1f) * max).coerceIn(0, max)
        runCatching { am.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0) }
    }

    private fun showStatus(text: String, actionVisible: Boolean) {
        statusText.text = text
        statusBox.visibility = View.VISIBLE
        statusAction.visibility = if (actionVisible) View.VISIBLE else View.GONE
    }

    private fun hideStatus() {
        statusBox.visibility = View.GONE
    }

    private fun showError(message: String) {
        showStatus(message, actionVisible = true)
        setControlsVisible(true)
        bottomBar.visibility = View.VISIBLE
        topBar.visibility = View.VISIBLE
        bottomBar.alpha = 1f
        topBar.alpha = 1f
        controlsVisible = true
    }

    // ─────────────────────────────────────────────────
    //  画质
    // ─────────────────────────────────────────────────

    private fun showQualityMenu() {
        val info = playInfo ?: return
        val qualities = info.qualities
            .filter { it.qn == info.qn || it.qn !in unavailableQn }
            .ifEmpty { listOf(LiveQuality(info.qn, info.qualityLabel)) }
        val menu = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(6), dp(6), dp(6), dp(6))
            background = Ds.plate(0xE6181A20.toInt(), 0x26FFFFFF, Ds.hairline(this@LiveRoomActivity), dp(14).toFloat())
        }
        lateinit var popup: PopupWindow
        qualities.forEachIndexed { index, quality ->
            val selected = quality.qn == info.qn
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(12), 0, dp(12), 0)
                if (selected) background = Ds.card(
                    this@LiveRoomActivity, fill = 0x28F27D9E, border = null, radiusDp = 9
                )
                isClickable = true
                Ds.bindPressFeedback(this, 0.96f)
                setOnClickListener {
                    popup.dismiss()
                    if (quality.qn != info.qn) {
                        PlayerSettingsStore.setLiveQuality(this@LiveRoomActivity, quality.qn)
                        qualityQn = quality.qn
                        qualityBtn.text = quality.label
                        if (::immersiveQualityBtn.isInitialized) immersiveQualityBtn.text = quality.label
                        // 接口本次已下发的档位直接用它的地址，切档立即生效且不再等一次网络往返。
                        val cached = info.streamsByQn[quality.qn]
                        if (!cached.isNullOrEmpty()) {
                            playInfo = info.copy(
                                urls = cached,
                                qn = quality.qn,
                                qualityLabel = quality.label,
                                requestedQn = quality.qn
                            )
                            playUrls = cached
                            playIndex = 0
                            retryCount = 0
                            playCurrent()
                        } else {
                            loadStream(fromQualityChange = true)
                        }
                    }
                }
            }
            row.addView(TextView(this).apply {
                text = quality.label
                textSize = 13f
                typeface = Ds.body(selected)
                setTextColor(if (selected) COLOR_ROSE else Color.WHITE)
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            if (selected) {
                row.addView(TextView(this).apply {
                    text = "当前"
                    textSize = 10.5f
                    setTextColor(COLOR_ROSE)
                })
            }
            menu.addView(row, LinearLayout.LayoutParams(dp(150), dp(38)).apply {
                if (index > 0) topMargin = dp(2)
            })
        }
        if (qualities.size <= 1) {
            menu.addView(TextView(this).apply {
                text = "该直播间当前仅提供这一档清晰度（受推流与账号权限限制）"
                textSize = 10.5f
                typeface = Ds.body()
                setTextColor(0x8CFFFFFF.toInt())
                maxLines = 3
                setLineSpacing(dp(2).toFloat(), 1f)
                setPadding(dp(12), dp(8), dp(12), dp(6))
            }, LinearLayout.LayoutParams(dp(190), LinearLayout.LayoutParams.WRAP_CONTENT))
        }

        menu.measure(
            View.MeasureSpec.makeMeasureSpec(dp(200), View.MeasureSpec.AT_MOST),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        val menuW = menu.measuredWidth.coerceAtLeast(dp(132))
        val menuH = menu.measuredHeight
        popup = PopupWindow(menu, menuW, LinearLayout.LayoutParams.WRAP_CONTENT, true).apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            elevation = dp(10).toFloat()
            isOutsideTouchable = true
        }
        val location = IntArray(2)
        qualityBtn.getLocationInWindow(location)
        val x = (location[0] + qualityBtn.width - menuW).coerceAtLeast(dp(8))
        val y = (location[1] - menuH - dp(8)).coerceAtLeast(dp(8))
        popup.showAtLocation(root, Gravity.NO_GRAVITY, x, y)
        showControlsBriefly()
    }

    // ─────────────────────────────────────────────────
    //  弹幕设置
    // ─────────────────────────────────────────────────

    private fun showDanmakuSettings() {
        setControlsVisible(true)
        val dialog = Dialog(this)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)

        val sheet = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(14), dp(18), dp(18))
            background = Ds.plate(0xFF15171D.toInt(), 0x26FFFFFF, Ds.hairline(this@LiveRoomActivity), dp(20).toFloat())
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(TextView(this).apply {
            text = "弹幕设置"
            textSize = 15f
            typeface = Ds.body(true)
            setTextColor(Color.WHITE)
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        val close = TextView(this).apply {
            text = "完成"
            textSize = 12f
            typeface = Ds.body(true)
            gravity = Gravity.CENTER
            setTextColor(COLOR_ROSE)
            setPadding(dp(10), dp(4), dp(10), dp(4))
            isClickable = true
            Ds.bindPressFeedback(this, 0.92f)
            setOnClickListener { dialog.dismiss() }
        }
        header.addView(close, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        sheet.addView(header, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        val areaChips = ArrayList<Pair<Float, TextView>>()
        val sizeChips = ArrayList<Pair<Float, TextView>>()

        fun styleChip(chip: TextView, active: Boolean) {
            if (active) {
                chip.background = Ds.card(
                    this, fill = COLOR_ROSE_SOFT, border = COLOR_ROSE, radiusDp = Ds.Radius.chip
                )
                chip.setTextColor(COLOR_ROSE)
            } else {
                chip.background = Ds.card(
                    this, fill = 0x16FFFFFF, border = 0x24FFFFFF, radiusDp = Ds.Radius.chip
                )
                chip.setTextColor(0xDCFFFFFF.toInt())
            }
        }

        fun applyStates() {
            val snapshot = DanmakuSettingsStore.snapshot()
            areaChips.forEach { (fraction, chip) ->
                styleChip(chip, kotlin.math.abs(snapshot.areaFraction - fraction) < 0.05f)
            }
            sizeChips.forEach { (scale, chip) ->
                styleChip(chip, kotlin.math.abs(snapshot.textScale - scale) < 0.01f)
            }
        }

        fun chip(label: String, onClick: () -> Unit): TextView = TextView(this).apply {
            text = label
            textSize = 12f
            typeface = Ds.body(true)
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            includeFontPadding = false
            isClickable = true
            Ds.bindPressFeedback(this, 0.94f)
            setOnClickListener {
                onClick()
                applyStates()
            }
        }

        fun addSection(title: String) {
            sheet.addView(TextView(this).apply {
                text = title
                textSize = 11.5f
                typeface = Ds.body(true)
                setTextColor(0xA6FFFFFF.toInt())
            }, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(16)
                bottomMargin = dp(8)
            })
        }

        fun addChipRow(chips: List<TextView>) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            chips.forEachIndexed { index, chip ->
                row.addView(chip, LinearLayout.LayoutParams(0, dp(34), 1f).apply {
                    if (index > 0) leftMargin = dp(6)
                })
            }
            sheet.addView(row, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        }

        // 显示区域（弹幕覆盖屏幕比例）
        addSection("弹幕显示区域")
        val areaOptions = listOf(0.25f to "1/4 屏", 0.50f to "半屏", 0.75f to "3/4 屏", 1.00f to "全屏")
        addChipRow(areaOptions.map { (fraction, label) ->
            chip(label) {
                DanmakuSettingsStore.update { it.copy(areaFraction = fraction) }
            }.also { areaChips += fraction to it }
        })

        // 字号
        addSection("弹幕大小")
        val sizeOptions = listOf(0.80f to "小", 1.00f to "标准", 1.20f to "大", 1.40f to "特大")
        addChipRow(sizeOptions.map { (scale, label) ->
            chip(label) {
                DanmakuSettingsStore.update { it.copy(textScale = scale) }
            }.also { sizeChips += scale to it }
        })

        sheet.addView(TextView(this).apply {
            text = "设置与视频播放页共用；弹幕关闭后仍可在控制栏重新开启。"
            textSize = 11f
            typeface = Ds.body()
            setTextColor(0x66FFFFFF)
            setLineSpacing(dp(3).toFloat(), 1f)
        }, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(14)
        })

        val host = FrameLayout(this).apply {
            setPadding(dp(10), 0, dp(10), dp(10))
        }
        host.addView(sheet, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT))

        dialog.setContentView(host)
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT)
            setGravity(Gravity.BOTTOM)
            addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            setDimAmount(0.45f)
        }
        dialog.setOnDismissListener { DanmakuSettingsStore.flushPersist() }
        dialog.show()
        applyStates()
    }

    // ─────────────────────────────────────────────────
    //  系统栏 / 生命周期
    // ─────────────────────────────────────────────────

    private fun hideSystemBars() {
        window.statusBarColor = Color.BLACK
        window.navigationBarColor = Color.BLACK
        val decor = window.decorView
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            decor.windowInsetsController?.apply {
                systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                hide(WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars())
            }
        } else {
            window.addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
            @Suppress("DEPRECATION")
            decor.systemUiVisibility = (View.SYSTEM_UI_FLAG_FULLSCREEN
                or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY)
        }
    }

    private fun showSystemBars() {
        val decor = window.decorView
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.clearFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
            window.setDecorFitsSystemWindows(true)
            decor.windowInsetsController?.show(WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars())
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
            @Suppress("DEPRECATION")
            decor.systemUiVisibility = View.SYSTEM_UI_FLAG_VISIBLE
        }
        Theme.applySystemBars(this, lightContent = true)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        handler.post {
            if (isFinishing || isDestroyed) return@post
            applyLayout()
            when {
                isLandscape -> hideSystemBars()
                immersive -> setImmersiveBars()
                else -> showSystemBars()
            }
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (isLandscape) {
            toggleFullscreen()
            return
        }
        super.onBackPressed()
    }

    override fun onResume() {
        super.onResume()
        if (playUrls.isNotEmpty()) player?.play()
        startDanmaku()
        handler.removeCallbacks(danmakuTicker)
        handler.post(danmakuTicker)
        setControlsVisible(true)
    }

    override fun onPause() {
        player?.pause()
        window.decorView.keepScreenOn = false
        handler.removeCallbacks(danmakuTicker)
        handler.removeCallbacks(hideControlsTask)
        danmakuClient?.stop()
        danmakuClient = null
        chatPanel.setConnectionState(false)
        super.onPause()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        DanmakuSettingsStore.removeListener(danmakuSettingsListener)
        DanmakuSettingsStore.flushPersist()
        danmakuClient?.stop()
        danmakuClient = null
        playRequest?.cancel()
        playerView.player = null
        player?.release()
        player = null
        super.onDestroy()
    }

    // ─────────────────────────────────────────────────
    //  文案与工具
    // ─────────────────────────────────────────────────

    private fun liveNowMs(): Long =
        (SystemClock.elapsedRealtime() - sessionBaseMs).coerceAtLeast(0L)

    private fun buildOnlineText(): String {
        if (roomOnline <= 0L) return ""
        return "${formatCount(roomOnline)} 人气"
    }

    private fun buildMeta(): String {
        val parts = ArrayList<String>(3)
        parts += roomOwner
        if (roomArea.isNotBlank()) parts += roomArea
        if (roomOnline > 0L) parts += "${formatCount(roomOnline)} 人气"
        return parts.joinToString(" · ")
    }

    private fun formatCount(value: Long): String = when {
        value >= 100_000_000L -> String.format("%.1f亿", value / 100_000_000.0)
        value >= 10_000L -> String.format("%.1f万", value / 10_000.0)
        else -> value.toString()
    }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density + 0.5f).toInt()

    override fun finish() {
        super.finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }
}

/**
 * 亮度 / 音量手势的浮层：一根竖条 + 底部图标。
 * mode 与 Activity 里的手势常量一致（1 亮度，2 音量）。
 */
private class LiveSwipeHudView(context: Context) : View(context) {

    private val density = resources.displayMetrics.density
    private val platePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x99000000.toInt() }
    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x3DFFFFFF }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.8f * density
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = Color.WHITE
    }
    private val solidPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val rect = RectF()
    private val path = Path()

    private var progress = 0.5f
    private var mode = 1

    fun show(mode: Int, progress: Float) {
        this.mode = mode
        this.progress = progress.coerceIn(0f, 1f)
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        rect.set(0f, 0f, w, h)
        canvas.drawRoundRect(rect, 14f * density, 14f * density, platePaint)

        val barWidth = 7f * density
        val left = (w - barWidth) / 2f
        val top = 20f * density
        val bottom = h - 56f * density
        val radius = barWidth / 2f
        rect.set(left, top, left + barWidth, bottom)
        canvas.drawRoundRect(rect, radius, radius, trackPaint)
        if (progress > 0.002f) {
            val fillTop = bottom - (bottom - top) * progress
            rect.set(left, fillTop, left + barWidth, bottom)
            canvas.drawRoundRect(rect, radius, radius, fillPaint)
        }

        val cx = w / 2f
        val cy = h - 31f * density
        if (mode == 1) drawSun(canvas, cx, cy) else drawSpeaker(canvas, cx, cy)
    }

    private fun drawSun(canvas: Canvas, cx: Float, cy: Float) {
        val r = 5.5f * density
        canvas.drawCircle(cx, cy, r, iconPaint)
        for (i in 0 until 8) {
            val angle = Math.toRadians((i * 45).toDouble())
            val cos = kotlin.math.cos(angle).toFloat()
            val sin = kotlin.math.sin(angle).toFloat()
            canvas.drawLine(
                cx + (r + 3f * density) * cos, cy + (r + 3f * density) * sin,
                cx + (r + 6.5f * density) * cos, cy + (r + 6.5f * density) * sin,
                iconPaint
            )
        }
    }

    private fun drawSpeaker(canvas: Canvas, cx: Float, cy: Float) {
        val u = density
        path.rewind()
        path.moveTo(cx - 10f * u, cy - 2.5f * u)
        path.lineTo(cx - 5f * u, cy - 2.5f * u)
        path.lineTo(cx + 1f * u, cy - 7.5f * u)
        path.lineTo(cx + 1f * u, cy + 7.5f * u)
        path.lineTo(cx - 5f * u, cy + 2.5f * u)
        path.lineTo(cx - 10f * u, cy + 2.5f * u)
        path.close()
        canvas.drawPath(path, solidPaint)
        rect.set(cx + 2f * u, cy - 6f * u, cx + 12f * u, cy + 6f * u)
        canvas.drawArc(rect, -55f, 110f, false, iconPaint)
        rect.set(cx + 2f * u, cy - 10f * u, cx + 17f * u, cy + 10f * u)
        canvas.drawArc(rect, -50f, 100f, false, iconPaint)
    }
}
