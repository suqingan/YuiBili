package com.yuilittle.bili

import android.app.Activity
import android.app.Dialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.Window
import android.widget.LinearLayout
import android.widget.TextView
import java.util.WeakHashMap

/**
 * 剪贴板视频链接识别。
 *
 * Android 10 起，只有「获得窗口焦点」的应用才能读剪贴板，所以在 onResume 里读往往拿到空值。
 * 这里改成三路触发：回到前台、拿到窗口焦点、前台时剪贴板内容变化，任一命中就检测一次；
 * 只要里面是 B 站视频链接、BV 号或 av 号，就弹窗问一句「是否打开这个视频」。
 * 同一条文本只问一次（按文本内容记在本地），不会反复打扰；设置里可以整体关掉。
 */
internal object ClipboardLinkWatcher {

    private const val PREFS = "yuibili_clipboard"
    private const val KEY_LAST = "last_prompted_text"

    /** 只认短文本，避免用户复制整篇文章时误判。 */
    private const val MAX_TEXT_LENGTH = 600

    /** 焦点 / 剪贴板事件可能连续触发多次，短时间内的重复检测直接丢掉。 */
    private const val THROTTLE_MS = 500L

    private val BV_REGEX = Regex("(?i)BV([0-9A-Za-z]{10})")
    private val AV_REGEX = Regex("(?i)(?<![0-9A-Za-z])av(\\d{1,12})(?![0-9A-Za-z])")
    private val SHORT_REGEX = Regex(
        "(?i)(?:https?://)?(?:b23\\.tv|bili2233\\.cn|bili22\\.cn|bili33\\.cn)/[A-Za-z0-9]+"
    )

    private val mainHandler = Handler(Looper.getMainLooper())
    private val listeners = WeakHashMap<Activity, ClipboardManager.OnPrimaryClipChangedListener>()
    /** 上一次「真正读到内容」的时间，用于抑制焦点/前台重复回调；读不到时不做节流，保证换焦点后还能补读一次。 */
    private var lastHitAt = 0L
    private var prompting = false

    private data class Hit(
        val bvid: String = "",
        val aid: Long = 0L,
        val shortUrl: String = ""
    )

    /** 在 Activity 回到前台时调用：注册剪贴板监听并立即检测一次。 */
    fun onResume(activity: Activity) {
        registerListener(activity)
        check(activity)
    }

    fun onPause(activity: Activity) {
        prompting = false
        listeners.remove(activity)?.let { listener ->
            runCatching {
                (activity.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager)
                    ?.removePrimaryClipChangedListener(listener)
            }
        }
    }

    /** 拿到窗口焦点时调用（Android 10+ 读剪贴板的前提条件）。 */
    fun onFocus(activity: Activity) {
        // 个别 ROM 焦点稳定得慢，先快读一次，再补一次稍晚的读取
        check(activity, delayMs = 120L)
        check(activity, delayMs = 600L)
    }

    private fun registerListener(activity: Activity) {
        if (listeners.containsKey(activity)) return
        val manager = activity.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        val listener = ClipboardManager.OnPrimaryClipChangedListener {
            if (activity.hasWindowFocus()) check(activity, delayMs = 120L, fromClipChanged = true)
        }
        runCatching { manager.addPrimaryClipChangedListener(listener) }.onSuccess {
            listeners[activity] = listener
        }
    }

    private fun check(activity: Activity, delayMs: Long = 0L, fromClipChanged: Boolean = false) {
        if (activity.isFinishing || activity.isDestroyed) return
        val task = Runnable { perform(activity, fromClipChanged) }
        if (delayMs > 0L) mainHandler.postDelayed(task, delayMs) else mainHandler.post(task)
    }

    private fun perform(activity: Activity, fromClipChanged: Boolean) {
        if (activity.isFinishing || activity.isDestroyed) return
        if (prompting) return
        if (!PlayerSettingsStore.clipboardLinkPrompt(activity)) return
        // 剪贴板变化事件本身携带新内容，不需要节流；焦点/前台重复触发时做一次节流
        if (!fromClipChanged) {
            val now = android.os.SystemClock.elapsedRealtime()
            if (now - lastHitAt < THROTTLE_MS) return
        }
        val text = readClipboard(activity)?.trim().orEmpty()
        if (text.isEmpty() || text.length > MAX_TEXT_LENGTH) return
        lastHitAt = android.os.SystemClock.elapsedRealtime()

        val prefs = activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.getString(KEY_LAST, null) == text) return

        val hit = detect(text) ?: return
        prompting = true
        if (hit.shortUrl.isNotBlank()) {
            Thread {
                val resolved = resolveShortLink(hit.shortUrl, depth = 0)
                val bvid = resolved?.let { bvOf(it) }.orEmpty()
                val aid = if (bvid.isBlank() && resolved != null) {
                    AV_REGEX.find(resolved)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
                } else 0L
                mainHandler.post {
                    if (bvid.isBlank() && aid <= 0L) {
                        prompting = false
                        return@post
                    }
                    prefs.edit().putString(KEY_LAST, text).apply()
                    prompt(activity, bvid, aid) { prompting = false }
                }
            }.start()
            return
        }
        prefs.edit().putString(KEY_LAST, text).apply()
        prompt(activity, hit.bvid, hit.aid) { prompting = false }
    }

    private fun readClipboard(activity: Activity): String? = runCatching {
        val manager = activity.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            ?: return@runCatching null
        if (!manager.hasPrimaryClip()) return@runCatching null
        val clip: ClipData = manager.primaryClip ?: return@runCatching null
        if (clip.itemCount <= 0) return@runCatching null
        clip.getItemAt(0).coerceToText(activity)?.toString()
    }.getOrNull()

    private fun detect(text: String): Hit? {
        BV_REGEX.find(text)?.let { match ->
            return Hit(bvid = "BV" + match.groupValues[1])
        }
        AV_REGEX.find(text)?.let { match ->
            val aid = match.groupValues[1].toLongOrNull() ?: 0L
            if (aid > 0L) return Hit(aid = aid)
        }
        SHORT_REGEX.find(text)?.let { match ->
            val raw = match.value
            val url = if (raw.startsWith("http", true)) raw else "https://$raw"
            return Hit(shortUrl = url)
        }
        return null
    }

    private fun bvOf(url: String): String? =
        BV_REGEX.find(url)?.let { "BV" + it.groupValues[1] }

    /** 短链跟随跳转（b23.tv 可能多级跳转），返回最终地址；失败返回 null。 */
    private fun resolveShortLink(url: String, depth: Int): String? = runCatching {
        BiliHttp.mediaClient.newCall(BiliHttp.request(url).build()).execute().use { response ->
            val finalUrl = response.request.url.toString()
            if (depth < 3 && finalUrl != url && SHORT_REGEX.containsMatchIn(finalUrl)) {
                resolveShortLink(finalUrl, depth + 1)
            } else {
                finalUrl
            }
        }
    }.getOrNull()

    private fun prompt(activity: Activity, bvid: String, aid: Long, onClosed: () -> Unit = {}) {
        if (activity.isFinishing || activity.isDestroyed) {
            onClosed()
            return
        }
        val c = Ds.colors
        val dialog = Dialog(activity)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        dialog.setCanceledOnTouchOutside(true)
        dialog.setOnDismissListener { onClosed() }

        val label = if (bvid.isNotBlank()) bvid else "av$aid"
        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = Ds.card(activity, c.surface, c.lineSoft, Ds.Radius.dialog)
            setPadding(activity.dp(20), activity.dp(18), activity.dp(20), activity.dp(16))
        }
        root.addView(TextView(activity).apply {
            text = "检测到视频链接"
            textSize = 17f
            typeface = Ds.display(bold = true)
            setTextColor(c.text)
        })
        root.addView(TextView(activity).apply {
            text = label
            textSize = 13f
            typeface = Ds.body(true)
            setTextColor(c.accent)
            setPadding(0, activity.dp(10), 0, 0)
        })
        root.addView(TextView(activity).apply {
            text = "剪贴板里是 B 站视频，是否直接打开？"
            textSize = 13.5f
            setTextColor(c.muted)
            setLineSpacing(activity.dp(4).toFloat(), 1f)
            setPadding(0, activity.dp(6), 0, 0)
        })

        val btnRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
        }
        btnRow.addView(TextView(activity).apply {
            text = "取消"
            textSize = 13.5f
            setTextColor(c.muted)
            gravity = Gravity.CENTER
            setPadding(activity.dp(18), activity.dp(9), activity.dp(18), activity.dp(9))
            isClickable = true
            Ds.bindPressFeedback(this, 0.95f)
            setOnClickListener { dialog.dismiss() }
        })
        btnRow.addView(TextView(activity).apply {
            text = "打开视频"
            textSize = 13.5f
            typeface = Ds.body(bold = true)
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = Ds.pill(activity, c.accent)
            setPadding(activity.dp(20), activity.dp(9), activity.dp(20), activity.dp(9))
            isClickable = true
            Ds.bindPressFeedback(this, 0.95f)
            setOnClickListener {
                dialog.dismiss()
                VideoDetailActivity.open(activity, bvid, aid)
            }
        }, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { leftMargin = activity.dp(6) })
        root.addView(btnRow, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = activity.dp(18) })

        dialog.setContentView(root)
        LayoutMode.applyDialogWidth(dialog, activity, maxTabletDp = 400)
        dialog.show()
    }
}
