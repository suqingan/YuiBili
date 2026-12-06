package com.yuilittle.bili

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.database.ContentObserver
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import java.util.WeakHashMap

/**
 * 播放相关全局设置：屏幕方向与默认画质。
 *
 * 与项目里其它偏好项保持一致，使用 SharedPreferences 单例范式；
 * 这里刻意不缓存静态状态，确保从任意入口直接启动播放页时也能读到最新设置。
 */
internal object PlayerSettingsStore {

    enum class OrientationMode(val key: String, val label: String, val summary: String) {
        FOLLOW_SYSTEM("system", "跟随系统", "进入播放页后仍可随系统旋转"),
        PORTRAIT("portrait", "锁定竖屏", "播放页与全屏都保持竖屏"),
        LANDSCAPE("landscape", "锁定横屏", "播放页与全屏都保持横屏");

        companion object {
            fun fromKey(raw: String?): OrientationMode =
                entries.firstOrNull { it.key == raw } ?: FOLLOW_SYSTEM
        }
    }

    data class QualityOption(val qn: Int, val label: String, val summary: String)

    /** qn = 0 表示保留原有「跟随上次手动选择」行为。 */
    val QUALITY_OPTIONS: List<QualityOption> = listOf(
        QualityOption(0, "跟随上次选择", "沿用播放页手动切换过的画质"),
        QualityOption(BiliPlayUrl.QUALITY_360, "360P", "较省流量"),
        QualityOption(BiliPlayUrl.QUALITY_480, "480P", "游客可用画质"),
        QualityOption(BiliPlayUrl.QUALITY_720, "720P", "默认推荐画质"),
        QualityOption(BiliPlayUrl.QUALITY_1080, "1080P", "需登录"),
        QualityOption(BiliPlayUrl.QUALITY_1080_PLUS, "1080P+", "需大会员"),
        QualityOption(116, "1080P60", "需大会员"),
        QualityOption(BiliPlayUrl.QUALITY_4K, "4K", "需大会员"),
        QualityOption(125, "HDR", "需设备与大会员支持"),
        QualityOption(126, "杜比视界", "需设备与大会员支持"),
        QualityOption(127, "8K", "需设备与大会员支持")
    )

    private const val PREFS = "yuibili_settings"
    private const val KEY_ORIENTATION = "play_orientation"
    private const val KEY_HOME_ORIENTATION = "home_orientation"
    private const val KEY_LANDSCAPE_AUTO_FULLSCREEN = "landscape_auto_fullscreen"
    private const val KEY_SMART_FULLSCREEN = "smart_fullscreen_by_video_ratio"
    private const val KEY_DEFAULT_QUALITY = "default_quality"
    private const val KEY_LIVE_QUALITY = "live_quality"
    private const val KEY_AUTO_PLAY_NEXT = "auto_play_next_video"
    private const val KEY_AUTO_PLAY_NEXT_DELAY = "auto_play_next_delay_seconds"
    private const val KEY_AUTO_PLAY_ON_SWITCH = "auto_play_on_video_switch"
    private const val KEY_CLIPBOARD_LINK = "clipboard_link_prompt"
    private const val KEY_PICTURE_IN_PICTURE = "picture_in_picture_playback"
    private const val KEY_GESTURE_ADJUST = "gesture_brightness_volume"

    /** 自动连播可选等待秒数。 */
    val AUTO_PLAY_NEXT_DELAY_OPTIONS: List<Int> = listOf(1, 2, 3, 4, 5)

    private const val DEFAULT_AUTO_PLAY_NEXT_DELAY = 3

    /**
     * 「跟随系统」模式下，每个 Activity 在锁定瞬间记下的方向。
     *
     * 系统关闭自动旋转后，跟随系统就等于「冻结当前方向」，不再响应重力感应；
     * 记录而不是每次实时读 config，可以在退出全屏时正确回到进入播放页前的方向。
     * 用弱引用键，Activity 销毁时在生命周期回调里一并清理。
     */
    private val followSystemLocks = WeakHashMap<Activity, Int>()

    /** 已注册的系统旋转开关监听，避免同一 Activity 重复注册。 */
    private val rotationObservers = WeakHashMap<Activity, ContentObserver>()

    @Volatile
    private var lifecycleHooked = false

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun orientation(context: Context): OrientationMode =
        OrientationMode.fromKey(prefs(context).getString(KEY_ORIENTATION, null))

    fun setOrientation(context: Context, mode: OrientationMode) {
        prefs(context).edit().putString(KEY_ORIENTATION, mode.key).apply()
    }

    /** 主页（全局）方向，与播放页方向相互独立。 */
    fun homeOrientation(context: Context): OrientationMode =
        OrientationMode.fromKey(prefs(context).getString(KEY_HOME_ORIENTATION, null))

    fun setHomeOrientation(context: Context, mode: OrientationMode) {
        prefs(context).edit().putString(KEY_HOME_ORIENTATION, mode.key).apply()
    }

    /** 横屏进入播放页时是否自动进入全屏，默认关闭（避免覆盖平板分栏布局）。 */
    fun landscapeAutoFullscreen(context: Context): Boolean =
        prefs(context).getBoolean(KEY_LANDSCAPE_AUTO_FULLSCREEN, false)

    fun setLandscapeAutoFullscreen(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_LANDSCAPE_AUTO_FULLSCREEN, enabled).apply()
    }

    /** 竖屏点全屏时是否按视频宽高比智能决定全屏方向，默认开启。 */
    fun smartFullscreenByVideoRatio(context: Context): Boolean =
        prefs(context).getBoolean(KEY_SMART_FULLSCREEN, true)

    fun setSmartFullscreenByVideoRatio(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_SMART_FULLSCREEN, enabled).apply()
    }

    /**
     * 计算进入全屏时应请求的屏幕方向。
     *
     * 仅当「播放页屏幕方向 = 跟随系统」、当前处于竖屏且智能全屏开关开启时按视频比例切换：
     * 竖屏视频保持竖屏全屏，横屏视频旋转为横屏全屏；其余情况尊重用户锁定设置。
     */
    fun resolveFullscreenOrientation(activity: Activity, portraitVideo: Boolean): Int {
        val mode = orientation(activity)
        if (mode != OrientationMode.FOLLOW_SYSTEM) return orientationValue(activity, mode)
        val portraitNow = activity.resources.configuration.orientation != Configuration.ORIENTATION_LANDSCAPE
        if (!portraitNow || !smartFullscreenByVideoRatio(activity)) return orientationValue(activity, mode)
        return if (portraitVideo) {
            ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        } else {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        }
    }

    fun defaultQuality(context: Context): Int {
        val qn = prefs(context).getInt(KEY_DEFAULT_QUALITY, 0)
        return if (qn == 0 || QUALITY_OPTIONS.any { it.qn == qn }) qn else 0
    }

    fun setDefaultQuality(context: Context, qn: Int) {
        if (qn == 0 || QUALITY_OPTIONS.any { it.qn == qn }) {
            prefs(context).edit().putInt(KEY_DEFAULT_QUALITY, qn).apply()
        }
    }

    /** 设置里选了具体画质时优先生效；选「跟随上次选择」则回退到播放器原有的 last_quality。 */
    fun resolveQuality(context: Context, fallback: Int): Int {
        val preset = defaultQuality(context)
        return if (preset > 0) preset else fallback
    }

    /** 直播画质（qn），默认 10000 = 原画；实际可用档位以直播间接口返回为准。 */
    fun liveQuality(context: Context): Int {
        val qn = prefs(context).getInt(KEY_LIVE_QUALITY, 10000)
        return if (qn > 0) qn else 10000
    }

    fun setLiveQuality(context: Context, qn: Int) {
        if (qn > 0) prefs(context).edit().putInt(KEY_LIVE_QUALITY, qn).apply()
    }

    /** 是否开启「切换播放视频时自动继续播放」（播放完自动接推荐里的下一个视频）。 */
    fun autoPlayNextVideo(context: Context): Boolean =
        prefs(context).getBoolean(KEY_AUTO_PLAY_NEXT, false)

    fun setAutoPlayNextVideo(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_AUTO_PLAY_NEXT, enabled).apply()
    }

    /** 自动连播的等待秒数（1–5 秒），默认 3 秒。 */
    fun autoPlayNextDelaySeconds(context: Context): Int {
        val raw = prefs(context).getInt(KEY_AUTO_PLAY_NEXT_DELAY, DEFAULT_AUTO_PLAY_NEXT_DELAY)
        return if (raw in AUTO_PLAY_NEXT_DELAY_OPTIONS) raw else DEFAULT_AUTO_PLAY_NEXT_DELAY
    }

    fun setAutoPlayNextDelaySeconds(context: Context, seconds: Int) {
        if (seconds in AUTO_PLAY_NEXT_DELAY_OPTIONS) {
            prefs(context).edit().putInt(KEY_AUTO_PLAY_NEXT_DELAY, seconds).apply()
        }
    }

    /** 是否开启「切换视频时自动播放」：点推荐/选集换视频后是否立即开始播放。 */
    fun autoPlayOnSwitch(context: Context): Boolean =
        prefs(context).getBoolean(KEY_AUTO_PLAY_ON_SWITCH, true)

    fun setAutoPlayOnSwitch(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_AUTO_PLAY_ON_SWITCH, enabled).apply()
    }

    /** 是否识别剪贴板里的视频链接 / BV 号，并在回到应用时弹窗询问跳转。默认开启。 */
    fun clipboardLinkPrompt(context: Context): Boolean =
        prefs(context).getBoolean(KEY_CLIPBOARD_LINK, true)

    fun setClipboardLinkPrompt(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_CLIPBOARD_LINK, enabled).apply()
    }

    /** 是否允许播放时进入画中画（小窗）。默认开启。 */
    fun pictureInPicture(context: Context): Boolean =
        prefs(context).getBoolean(KEY_PICTURE_IN_PICTURE, true)

    fun setPictureInPicture(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_PICTURE_IN_PICTURE, enabled).apply()
    }

    /** 播放页 / 直播间是否允许左右两侧上下滑调亮度与音量。默认开启。 */
    fun gestureBrightnessVolume(context: Context): Boolean =
        prefs(context).getBoolean(KEY_GESTURE_ADJUST, true)

    fun setGestureBrightnessVolume(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_GESTURE_ADJUST, enabled).apply()
    }

    /**
     * 系统「自动旋转」总开关状态。
     *
     * 「跟随系统」必须与它绑定：关闭时锁定当前方向、不再响应重力感应。
     * 读取失败按开启处理，避免个别机型读取受限导致整个 App 被锁死在竖屏。
     */
    fun isSystemAutoRotateEnabled(context: Context): Boolean = runCatching {
        Settings.System.getInt(
            context.contentResolver,
            Settings.System.ACCELEROMETER_ROTATION,
            1
        ) == 1
    }.getOrDefault(true)

    /**
     * 锁到当前屏幕方向。
     * 用进入页面时记录的方向，避免全屏退出后把横屏「锁死」成新的常态。
     */
    fun lockCurrentOrientation(activity: Activity): Int =
        followSystemLocks.getOrPut(activity) { currentScreenOrientation(activity) }

    private fun currentScreenOrientation(activity: Activity): Int =
        if (activity.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE) {
            ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
        } else {
            ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        }

    /**
     * 统一应用播放页方向，覆盖进入页面、全屏与退出全屏三个时机，
     * 避免全屏按钮把「锁定横屏/竖屏」设置覆盖掉。
     */
    fun applyPlaybackOrientation(activity: Activity) {
        // 分屏 / 小窗里绝不主动锁定方向：Android 12 起应用在分屏中改横屏会被系统直接
        // 拉出分屏变成整屏，用户侧表现就是「分屏进视频详情页被强制全屏」。
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && activity.isInMultiWindowMode) {
            return
        }
        watchSystemRotation(activity)
        activity.requestedOrientation = orientationValue(activity, orientation(activity))
    }

    /** 把主页方向设置应用到主页/全局页面，与播放页互不影响。 */
    fun applyHomeOrientation(activity: Activity) {
        watchSystemRotation(activity)
        activity.requestedOrientation = orientationValue(activity, homeOrientation(activity))
    }

    /**
     * 监听系统「自动旋转」开关：用户在通知栏/设置里关掉时立即冻结当前方向，
     * 重新打开时恢复重力感应。监听随 Activity 销毁自动注销，不产生泄漏。
     */
    private fun watchSystemRotation(activity: Activity) {
        hookActivityLifecycle(activity.application)
        if (rotationObservers.containsKey(activity)) return
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                if (activity.isFinishing || activity.isDestroyed) return
                // 开关恢复时丢弃旧的冻结方向，重新按当前姿态接管
                if (isSystemAutoRotateEnabled(activity)) followSystemLocks.remove(activity)
                applyPlaybackOrientation(activity)
            }
        }
        val registered = runCatching {
            activity.contentResolver.registerContentObserver(
                Settings.System.getUriFor(Settings.System.ACCELEROMETER_ROTATION),
                false,
                observer
            )
        }.isSuccess
        if (registered) rotationObservers[activity] = observer
    }

    private fun hookActivityLifecycle(app: Application) {
        if (lifecycleHooked) return
        val ok = runCatching {
            app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
                override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
                override fun onActivityStarted(activity: Activity) = Unit
                override fun onActivityResumed(activity: Activity) = Unit
                override fun onActivityPaused(activity: Activity) = Unit
                override fun onActivityStopped(activity: Activity) = Unit
                override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
                override fun onActivityDestroyed(activity: Activity) {
                    followSystemLocks.remove(activity)
                    rotationObservers.remove(activity)?.let { observer ->
                        runCatching { activity.contentResolver.unregisterContentObserver(observer) }
                    }
                }
            })
        }.isSuccess
        if (ok) lifecycleHooked = true
    }

    private fun orientationValue(activity: Activity, mode: OrientationMode): Int = when (mode) {
        OrientationMode.PORTRAIT -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        OrientationMode.LANDSCAPE -> ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
        OrientationMode.FOLLOW_SYSTEM -> followSystemOrientation(activity)
    }

    /**
     * 「跟随系统」真正生效的方向：
     * - 系统自动旋转开启：手机端跟随重力（SENSOR），平板端允许四个方向（FULL_SENSOR）；
     * - 系统自动旋转关闭：与系统行为一致，锁定当前横/竖屏，不再被重力感应切换。
     */
    fun followSystemOrientation(activity: Activity): Int {
        if (!isSystemAutoRotateEnabled(activity)) return lockCurrentOrientation(activity)
        return if (LayoutMode.isTablet) {
            ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR
        } else {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR
        }
    }
}
