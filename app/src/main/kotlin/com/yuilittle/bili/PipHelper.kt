package com.yuilittle.bili

import android.app.Activity
import android.app.PendingIntent
import android.app.PictureInPictureParams
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.drawable.Icon
import android.os.Build
import android.util.Rational

/**
 * 画中画（Picture-in-Picture）通用逻辑。
 *
 * - 仅 Android 8.0+ 且系统声明支持 PiP 时才可用；
 * - 窗口比例按视频真实宽高比换算，并限制在系统允许的 1:2.39 ~ 2.39:1 之间，
 *   这样 16:10、21:9 这类非常规比例也不会被系统拒绝；
 * - 小窗画面本身收不到普通点击，所以通过 [setActions] 挂三个系统菜单按钮：
 *   播放/暂停、快进 10 秒、关闭，保证「坐在小窗里也能操作」；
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
    fun enter(
        activity: Activity,
        videoWidth: Int,
        videoHeight: Int,
        playing: Boolean = true
    ): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return false
        if (activity.isFinishing) return false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && activity.isInPictureInPictureMode) return true
        if (!isSupported(activity)) return false
        return runCatching {
            activity.enterPictureInPictureMode(buildParams(activity, videoWidth, videoHeight, playing))
        }.getOrDefault(false)
    }

    /** 播放状态变化时刷新菜单按钮（播放 <-> 暂停）。 */
    fun update(activity: Activity, videoWidth: Int, videoHeight: Int, playing: Boolean) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        if (activity.isFinishing || activity.isDestroyed) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && !activity.isInPictureInPictureMode) return
        runCatching {
            activity.setPictureInPictureParams(buildParams(activity, videoWidth, videoHeight, playing))
        }
    }

    fun buildParams(
        activity: Activity,
        videoWidth: Int,
        videoHeight: Int,
        playing: Boolean
    ): PictureInPictureParams {
        val builder = PictureInPictureParams.Builder()
            .setAspectRatio(aspectRatio(videoWidth, videoHeight))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val actions = arrayListOf(
                remoteAction(
                    activity, 1001, PipActionBus.ACTION_TOGGLE_PLAY,
                    if (playing) "暂停" else "播放",
                    if (playing) ICON_PAUSE else ICON_PLAY
                ),
                remoteAction(
                    activity, 1002, PipActionBus.ACTION_FORWARD,
                    "快进10秒", ICON_FORWARD
                ),
                remoteAction(
                    activity, 1003, PipActionBus.ACTION_CLOSE,
                    "关闭", ICON_CLOSE
                )
            )
            builder.setActions(actions)
        }
        return builder.build()
    }

    private fun remoteAction(
        activity: Activity,
        requestCode: Int,
        action: String,
        title: String,
        iconKind: Int
    ) = android.app.RemoteAction(
        icon(activity, iconKind),
        title,
        description(title),
        PendingIntent.getBroadcast(
            activity,
            requestCode,
            Intent(activity, PipActionReceiver::class.java).setAction(action).setPackage(activity.packageName),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    )

    private fun description(text: String) = text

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

    // ── 菜单图标：系统只接受 Bitmap/资源图标，这里直接画矢量形状 ──
    private const val ICON_PLAY = 0
    private const val ICON_PAUSE = 1
    private const val ICON_FORWARD = 2
    private const val ICON_CLOSE = 3

    private fun icon(activity: Activity, kind: Int): Icon {
        val size = (activity.resources.displayMetrics.density * 28f).toInt().coerceAtLeast(42)
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.FILL
        }
        val s = size.toFloat()
        when (kind) {
            ICON_PLAY -> {
                val path = Path().apply {
                    moveTo(s * 0.32f, s * 0.22f)
                    lineTo(s * 0.80f, s * 0.50f)
                    lineTo(s * 0.32f, s * 0.78f)
                    close()
                }
                canvas.drawPath(path, paint)
            }
            ICON_PAUSE -> {
                val w = s * 0.13f
                canvas.drawRoundRect(RectF(s * 0.32f, s * 0.24f, s * 0.32f + w, s * 0.76f), w / 2f, w / 2f, paint)
                canvas.drawRoundRect(RectF(s * 0.55f, s * 0.24f, s * 0.55f + w, s * 0.76f), w / 2f, w / 2f, paint)
            }
            ICON_FORWARD -> {
                val path = Path().apply {
                    moveTo(s * 0.30f, s * 0.26f)
                    lineTo(s * 0.62f, s * 0.50f)
                    lineTo(s * 0.30f, s * 0.74f)
                    close()
                }
                canvas.drawPath(path, paint)
                val path2 = Path().apply {
                    moveTo(s * 0.54f, s * 0.26f)
                    lineTo(s * 0.86f, s * 0.50f)
                    lineTo(s * 0.54f, s * 0.74f)
                    close()
                }
                canvas.drawPath(path2, paint)
            }
            else -> {
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = s * 0.10f
                paint.strokeCap = Paint.Cap.ROUND
                canvas.drawLine(s * 0.30f, s * 0.30f, s * 0.70f, s * 0.70f, paint)
                canvas.drawLine(s * 0.70f, s * 0.30f, s * 0.30f, s * 0.70f, paint)
            }
        }
        return Icon.createWithBitmap(bitmap)
    }
}
