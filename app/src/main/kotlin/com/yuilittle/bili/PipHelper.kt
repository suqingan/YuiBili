package com.yuilittle.bili

import android.app.Activity
import android.app.PictureInPictureParams
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.util.Rational

/**
 * 画中画（Picture-in-Picture）通用逻辑。
 *
 * - 仅 Android 8.0+ 且系统声明支持 PiP 时才可用；
 * - 窗口比例按视频真实宽高比换算，并限制在系统允许的 1:2.39 ~ 2.39:1 之间，
 *   这样 16:10、21:9 这类非常规比例也不会被系统拒绝；
 * - 进入前由调用方保证设置开关已开启。
 */
internal object PipHelper {

    private const val MAX_RATIO = 2.39f
    /** 低于该比例（偏竖屏）时直接按 16:9 横屏小窗呈现。 */
    private const val LANDSCAPE_MIN_RATIO = 1.2f

    fun isSupported(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return false
        return runCatching {
            context.packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)
        }.getOrDefault(false)
    }

    /** 设置开关 + 系统能力都满足时才允许进入画中画。 */
    fun isEnabled(context: Context): Boolean =
        isSupported(context) && PlayerSettingsStore.pictureInPicture(context)

    /**
     * 进入画中画。videoWidth/videoHeight 传 0 时按 16:9 处理。
     * @return 是否成功发起（部分 ROM 会静默拒绝，这里只反映调用结果）。
     */
    fun enter(activity: Activity, videoWidth: Int, videoHeight: Int): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return false
        if (activity.isFinishing) return false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && activity.isInPictureInPictureMode) return true
        if (!isSupported(activity)) return false
        return runCatching {
            val params = PictureInPictureParams.Builder()
                .setAspectRatio(aspectRatio(videoWidth, videoHeight))
                .build()
            activity.enterPictureInPictureMode(params)
        }.getOrDefault(false)
    }

    /**
     * 画中画统一按「横屏视频」呈现：
     * 竖屏/方形素材也放大到 16:9 的小窗，避免小窗瘦高、只露出一条画面。
     * 返回的比例始终落在系统允许区间内。
     */
    fun aspectRatio(videoWidth: Int, videoHeight: Int): Rational {
        val w = if (videoWidth > 0) videoWidth else 16
        val h = if (videoHeight > 0) videoHeight else 9
        val raw = w.toFloat() / h.toFloat()
        val target = if (raw < LANDSCAPE_MIN_RATIO) 16f / 9f else raw.coerceAtMost(MAX_RATIO)
        return if (target >= 1f) {
            Rational((target * 1000f).toInt(), 1000)
        } else {
            Rational(1000, (1000f / target).toInt())
        }
    }

}
