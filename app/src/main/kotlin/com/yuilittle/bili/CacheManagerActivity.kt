package com.yuilittle.bili

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import java.io.File
import java.util.Locale
import kotlin.concurrent.thread

/**
 * 缓存管理。
 *
 * 把应用占用拆成三块：离线下载（files/downloads，用户主动保存的内容）、
 * 图片缓存（封面 / 表情）、临时缓存（其余 cacheDir）。提供分项清理与一键清理，
 * 下载内容默认不动，只给入口跳去下载管理，避免误删。
 */
class CacheManagerActivity : Activity() {

    companion object {
        fun open(context: Context) {
            context.startActivity(Intent(context, CacheManagerActivity::class.java))
            if (context is Activity) {
                @Suppress("DEPRECATION")
                context.overridePendingTransition(R.anim.slide_in_right, R.anim.slide_out_left_soft)
            }
        }
    }

    private val handler = Handler(Looper.getMainLooper())

    private lateinit var totalText: TextView
    private lateinit var barHost: FrameLayout
    private lateinit var barDownload: View
    private lateinit var barImage: View
    private lateinit var barTemp: View
    private lateinit var legendDownload: TextView
    private lateinit var legendImage: TextView
    private lateinit var legendTemp: TextView
    private lateinit var rowDownloadValue: TextView
    private lateinit var rowImageValue: TextView
    private lateinit var rowEmoteValue: TextView
    private lateinit var rowTempValue: TextView
    private lateinit var clearAllButton: TextView

    private var downloading = 0L
    private var imageBytes = 0L
    private var emoteBytes = 0L
    private var tempBytes = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Theme.init(this)
        Theme.applySystemBars(this)
        PlayerSettingsStore.applyHomeOrientation(this)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(COLOR_BACKGROUND)
        }
        root.addView(buildHeader(), LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ))

        val scroll = android.widget.ScrollView(this).apply {
            isFillViewport = true
            clipToPadding = false
            overScrollMode = View.OVER_SCROLL_NEVER
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(6), dp(16), dp(30))
        }
        content.addView(buildHero())
        content.addView(buildCard(), LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(14) })
        content.addView(buildClearAll(), LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(16) })
        content.addView(TextView(this).apply {
            text = "清理缓存不会影响登录状态、收藏与追番记录。"
            textSize = 11.5f
            typeface = Ds.body()
            setTextColor(Ds.colors.subtle)
            gravity = Gravity.CENTER
            setPadding(0, dp(12), 0, 0)
        })
        scroll.addView(content, android.widget.FrameLayout.LayoutParams(
            android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
            android.widget.FrameLayout.LayoutParams.WRAP_CONTENT
        ))
        root.addView(scroll, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
        ))
        setContentView(root)

        refreshSizes()
    }

    private fun buildHeader(): View {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(6), dp(6), dp(16), dp(4))
        }
        bar.addView(
            Ds.backIcon(this, COLOR_INK) { finishWithAnim() },
            LinearLayout.LayoutParams(dp(40), dp(40))
        )
        bar.addView(TextView(this).apply {
            text = "缓存管理"
            textSize = 18f
            typeface = Ds.display(bold = true)
            setTextColor(COLOR_INK)
            setPadding(dp(4), 0, 0, 0)
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        bar.addView(TextView(this).apply {
            text = "刷新"
            textSize = 12.5f
            typeface = Ds.body(true)
            setTextColor(Ds.colors.muted)
            background = Ds.pill(this@CacheManagerActivity, Ds.colors.surfaceRaised, Ds.colors.lineSoft, Ds.hairline(this@CacheManagerActivity))
            setPadding(dp(12), dp(6), dp(12), dp(6))
            Ds.bindPressFeedback(this, 0.94f)
            setOnClickListener { refreshSizes() }
        })
        return bar
    }

    private fun buildHero(): View {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = Ds.card(this@CacheManagerActivity, COLOR_CARD, Ds.colors.lineSoft, Ds.Radius.card)
            setPadding(dp(20), dp(20), dp(20), dp(18))
        }
        card.addView(TextView(this).apply {
            text = "应用占用"
            textSize = 12f
            typeface = Ds.body(true)
            setTextColor(Ds.colors.subtle)
            letterSpacing = 0.06f
        })
        totalText = TextView(this).apply {
            text = "计算中…"
            textSize = 30f
            typeface = Ds.display(bold = true)
            setTextColor(COLOR_INK)
            includeFontPadding = false
            setPadding(0, dp(6), 0, dp(14))
        }
        card.addView(totalText)

        barHost = FrameLayout(this).apply {
            background = Ds.card(this@CacheManagerActivity, Ds.colors.surfaceRaised, null, Ds.Radius.chip, 0)
            clipToOutline = true
        }
        barHost.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(View(this@CacheManagerActivity).also { barDownload = it }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f))
            addView(View(this@CacheManagerActivity).also { barImage = it }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f))
            addView(View(this@CacheManagerActivity).also { barTemp = it }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f))
        }, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT
        ))
        barDownload.setBackgroundColor(COLOR_ROSE)
        barImage.setBackgroundColor(0xFF9C8CFF.toInt())
        barTemp.setBackgroundColor(0xFF7FC7B8.toInt())
        card.addView(barHost, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(8)
        ))

        val legend = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(12), 0, 0)
        }
        legendDownload = legendItem(legend, "下载", COLOR_ROSE)
        legendImage = legendItem(legend, "图片", 0xFF9C8CFF.toInt())
        legendTemp = legendItem(legend, "临时", 0xFF7FC7B8.toInt())
        card.addView(legend, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ))
        return card
    }

    private fun legendItem(parent: LinearLayout, label: String, color: Int): TextView {
        val item = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, dp(16), 0)
        }
        item.addView(View(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(color)
            }
        }, LinearLayout.LayoutParams(dp(7), dp(7)).apply { rightMargin = dp(6) })
        val value = TextView(this).apply {
            text = "$label 0B"
            textSize = 11.5f
            typeface = Ds.body()
            setTextColor(Ds.colors.muted)
        }
        item.addView(value)
        parent.addView(item)
        return value
    }

    private fun buildCard(): View {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = Ds.card(this@CacheManagerActivity, COLOR_CARD, Ds.colors.lineSoft, Ds.Radius.card)
            setPadding(0, dp(4), 0, dp(4))
        }
        rowDownloadValue = cacheRow(
            card,
            title = "离线下载",
            summary = "已缓存的视频、音频与封面",
            action = "管理",
            actionColor = COLOR_ROSE
        ) {
            DownloadManagerActivity.open(this)
        }
        cardDivider(card)
        rowImageValue = cacheRow(
            card,
            title = "图片缓存",
            summary = "封面、海报与头像缩略图",
            action = "清理"
        ) { confirmClear("图片缓存") { clearDirs(listOf("cover_thumbs", "gif_cache")) } }
        cardDivider(card)
        rowEmoteValue = cacheRow(
            card,
            title = "表情缓存",
            summary = "评论区与动态里的表情图片",
            action = "清理"
        ) { confirmClear("表情缓存") { clearDirs(listOf("emote_cache")) } }
        cardDivider(card)
        rowTempValue = cacheRow(
            card,
            title = "临时缓存",
            summary = "页面截图、导出中间文件等",
            action = "清理"
        ) { confirmClear("临时缓存") { clearDirs(listOf("fav_covers", "webview", "image_cache")) } }
        return card
    }

    private fun cacheRow(
        parent: LinearLayout,
        title: String,
        summary: String,
        action: String,
        actionColor: Int = Ds.colors.muted,
        onClick: () -> Unit
    ): TextView {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(18), dp(14), dp(16), dp(14))
        }
        val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        texts.addView(TextView(this).apply {
            text = title
            textSize = 15f
            typeface = Ds.body(true)
            setTextColor(COLOR_INK)
        })
        texts.addView(TextView(this).apply {
            text = summary
            textSize = 11.5f
            typeface = Ds.body()
            setTextColor(Ds.colors.subtle)
            setPadding(0, dp(2), 0, 0)
        })
        row.addView(texts, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        val value = TextView(this).apply {
            text = "—"
            textSize = 12.5f
            typeface = Ds.body(true)
            setTextColor(Ds.colors.muted)
            setPadding(0, 0, dp(12), 0)
        }
        row.addView(value)

        val button = TextView(this).apply {
            text = action
            textSize = 12f
            typeface = Ds.body(true)
            setTextColor(actionColor)
            background = Ds.pill(
                this@CacheManagerActivity, Ds.colors.surfaceRaised, Ds.colors.lineSoft,
                Ds.hairline(this@CacheManagerActivity)
            )
            setPadding(dp(12), dp(5), dp(12), dp(5))
            isClickable = true
            isFocusable = true
            Ds.bindPressFeedback(this, 0.94f)
            setOnClickListener { onClick() }
        }
        row.addView(button)
        parent.addView(row, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ))
        return value
    }

    private fun cardDivider(parent: LinearLayout) {
        parent.addView(View(this).apply { setBackgroundColor(Ds.colors.lineSoft) },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, Ds.hairline(this)).apply {
                leftMargin = dp(18)
                rightMargin = dp(18)
            })
    }

    private fun buildClearAll(): View {
        clearAllButton = TextView(this).apply {
            text = "一键清理缓存"
            textSize = 14.5f
            typeface = Ds.body(true)
            gravity = Gravity.CENTER
            setTextColor(COLOR_ON_ROSE)
            background = Ds.pill(this@CacheManagerActivity, COLOR_ROSE)
            setPadding(0, dp(13), 0, dp(13))
            isClickable = true
            isFocusable = true
            Ds.bindPressFeedback(this, 0.97f)
            setOnClickListener {
                confirmClear("全部缓存（不含下载）") {
                    clearDirs(listOf("cover_thumbs", "gif_cache", "emote_cache", "fav_covers", "webview", "image_cache"))
                    // 其余零散临时文件一并清掉，但保留下载目录
                    cacheDir.listFiles()?.forEach { file ->
                        if (file.name != "downloads") {
                            runCatching { file.deleteRecursively() }
                        }
                    }
                    refreshSizes()
                }
            }
        }
        return clearAllButton
    }

    private fun confirmClear(label: String, onConfirm: () -> Unit) {
        AlertDialog.Builder(this)
            .setTitle("清理$label")
            .setMessage("确定清理吗？该操作不可撤销。")
            .setNegativeButton("取消", null)
            .setPositiveButton("清理") { _, _ -> onConfirm() }
            .show()
    }

    private fun clearDirs(names: List<String>) {
        names.forEach { name ->
            runCatching { File(cacheDir, name).deleteRecursively() }
        }
        Toast.makeText(this, "已清理", Toast.LENGTH_SHORT).show()
        refreshSizes()
    }

    // ── 统计 ─────────────────────────────────────────────

    private fun refreshSizes() {
        totalText.text = "计算中…"
        thread(name = "cache-size") {
            val downloadDir = File(filesDir, "downloads")
            val download = sizeOf(downloadDir)
            val image = sizeOf(File(cacheDir, "cover_thumbs")) + sizeOf(File(cacheDir, "gif_cache"))
            val emote = sizeOf(File(cacheDir, "emote_cache"))
            val cacheTotal = sizeOf(cacheDir)
            val temp = (cacheTotal - image - emote).coerceAtLeast(0L)
            handler.post {
                if (isFinishing || isDestroyed) return@post
                downloading = download
                imageBytes = image
                emoteBytes = emote
                tempBytes = temp
                renderSizes()
            }
        }
    }

    private fun renderSizes() {
        val total = downloading + imageBytes + emoteBytes + tempBytes
        totalText.text = formatBytes(total)
        rowDownloadValue.text = formatBytes(downloading)
        rowImageValue.text = formatBytes(imageBytes)
        rowEmoteValue.text = formatBytes(emoteBytes)
        rowTempValue.text = formatBytes(tempBytes)
        legendDownload.text = "下载 ${formatBytes(downloading)}"
        legendImage.text = "图片 ${formatBytes(imageBytes + emoteBytes)}"
        legendTemp.text = "临时 ${formatBytes(tempBytes)}"

        val whole = total.coerceAtLeast(1L).toFloat()
        setWeight(barDownload, downloading / whole)
        setWeight(barImage, (imageBytes + emoteBytes) / whole)
        setWeight(barTemp, tempBytes / whole)
        barHost.invalidate()
    }

    private fun setWeight(view: View, fraction: Float) {
        val lp = view.layoutParams as? LinearLayout.LayoutParams ?: return
        lp.weight = fraction.coerceAtLeast(0f)
        view.layoutParams = lp
        view.visibility = if (fraction <= 0.0005f) View.GONE else View.VISIBLE
    }

    private fun sizeOf(file: File?): Long {
        if (file == null || !file.exists()) return 0L
        if (file.isFile) return file.length()
        var sum = 0L
        val stack = ArrayDeque<File>()
        stack.addLast(file)
        while (stack.isNotEmpty()) {
            val dir = stack.removeLast()
            val children = dir.listFiles() ?: continue
            for (child in children) {
                if (child.isDirectory) stack.addLast(child) else sum += child.length()
            }
        }
        return sum
    }

    private fun formatBytes(bytes: Long): String {
        val safe = bytes.coerceAtLeast(0L)
        if (safe < 1024L) return "${safe}B"
        val kb = safe / 1024.0
        if (kb < 1024.0) return String.format(Locale.US, "%.0fKB", kb)
        val mb = kb / 1024.0
        if (mb < 1024.0) return String.format(Locale.US, "%.1fMB", mb)
        return String.format(Locale.US, "%.2fGB", mb / 1024.0)
    }

    private fun finishWithAnim() {
        finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(R.anim.slide_in_left_soft, R.anim.slide_out_right)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density + 0.5f).toInt()
}
