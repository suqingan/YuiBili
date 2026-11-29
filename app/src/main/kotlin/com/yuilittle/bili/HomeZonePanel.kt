package com.yuilittle.bili

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * 首页「分区」标签页。
 *
 * 只保留 B 站六大影视分区：番剧、国创、纪录片、电影、电视剧、综艺。
 * 每个分区是一张带渐变底色的卡片，点进去是 [PgcListActivity] 片单页（可切换排序）。
 */
internal class HomeZonePanel(context: Context) : FrameLayout(context) {

    private data class Zone(
        val name: String,
        val desc: String,
        val icon: Int,
        val seasonType: Int,
        val tint: Int
    )

    private val scrollView: ScrollView
    private val cardGrid: LinearLayout
    private var entrancePlayed = false

    init {
        setBackgroundColor(Color.TRANSPARENT)
        scrollView = ScrollView(context).apply {
            isFillViewport = true
            overScrollMode = View.OVER_SCROLL_NEVER
            clipToPadding = false
            setVerticalScrollBarEnabled(false)
        }
        val column = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(4), dp(10), dp(4), dp(96))
        }

        column.addView(TextView(context).apply {
            text = "分区"
            textSize = 21f
            typeface = Ds.display(bold = true)
            setTextColor(COLOR_INK)
        })
        column.addView(TextView(context).apply {
            text = "六大影视片库 · 进去后可切换热度 / 播放 / 评分排序"
            textSize = 11.5f
            typeface = Ds.body()
            setTextColor(COLOR_MUTED)
            setPadding(0, dp(4), 0, dp(16))
        })

        val columns = if (LayoutMode.isTablet) 3 else 2
        cardGrid = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val grid = cardGrid
        ZONES.chunked(columns).forEachIndexed { rowIndex, rowZones ->
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                if (rowIndex > 0) setPadding(0, dp(CARD_GAP_DP), 0, 0)
            }
            rowZones.forEachIndexed { column, zone ->
                row.addView(buildCard(zone), LinearLayout.LayoutParams(
                    0, dp(CARD_HEIGHT_DP), 1f
                ).apply {
                    if (column > 0) leftMargin = dp(CARD_GAP_DP)
                })
            }
            repeat(columns - rowZones.size) {
                row.addView(View(context), LinearLayout.LayoutParams(0, dp(CARD_HEIGHT_DP), 1f).apply {
                    leftMargin = dp(CARD_GAP_DP)
                })
            }
            grid.addView(row, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ))
        }
        column.addView(grid)
        column.addView(TextView(context).apply {
            text = "片单来自 B 站官方番剧 / 影视接口，封面与评分实时同步。"
            textSize = 11f
            typeface = Ds.body()
            setTextColor(Ds.colors.subtle)
            setPadding(0, dp(16), 0, 0)
        })

        scrollView.addView(column, LayoutParams(
            LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT
        ))
        addView(scrollView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    /** 首次展示时做一次轻微的错峰入场，之后不再重复。 */
    fun prepareVisible() {
        if (entrancePlayed) return
        entrancePlayed = true
        if (MotionTokens.isReduced(context)) return
        for (i in 0 until cardGrid.childCount) {
            val row = cardGrid.getChildAt(i)
            row.alpha = 0f
            row.translationY = dp(10).toFloat()
            row.animate()
                .alpha(1f)
                .translationY(0f)
                .setStartDelay(i * 45L)
                .setDuration(220L)
                .setInterpolator(MotionTokens.easeOut)
                .start()
        }
    }

    fun scrollToTop(): Boolean {
        if (scrollView.scrollY <= 0) return false
        scrollView.smoothScrollTo(0, 0)
        return true
    }

    private fun buildCard(zone: Zone): View {
        val dark = Ds.colors.isDark
        val tintSoft = withAlpha(zone.tint, if (dark) 0x3A else 0x1F)
        val tintLine = withAlpha(zone.tint, if (dark) 0x4A else 0x30)

        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(tintSoft, Ds.colors.surface)
            ).apply {
                cornerRadius = dp(16).toFloat()
                setStroke(dp(1).coerceAtLeast(1), tintLine)
            }
            setPadding(dp(14), dp(13), dp(14), dp(13))
            isClickable = true
            isFocusable = true
            contentDescription = zone.name
            Ds.bindPressFeedback(this, 0.96f)
            setOnClickListener { PgcListActivity.open(context, zone.seasonType, zone.name) }
        }

        // 顶部：图标 + 右上角箭头
        val head = FrameLayout(context).apply {
            addView(ImageView(context).apply {
                setImageResource(zone.icon)
                scaleType = ImageView.ScaleType.FIT_CENTER
            }, LayoutParams(dp(34), dp(34)))
            addView(ArrowBadge(context, zone.tint), LayoutParams(dp(20), dp(20), Gravity.END or Gravity.TOP))
        }
        card.addView(head, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(34)
        ))

        card.addView(TextView(context).apply {
            text = zone.name
            textSize = 16f
            typeface = Ds.display(bold = true)
            setTextColor(COLOR_INK)
            includeFontPadding = false
            setPadding(0, dp(10), 0, 0)
        })
        card.addView(TextView(context).apply {
            text = zone.desc
            textSize = 11f
            typeface = Ds.body()
            setTextColor(COLOR_MUTED)
            includeFontPadding = false
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(0, dp(3), 0, 0)
        })

        return card
    }

    private fun withAlpha(color: Int, alpha: Int): Int =
        (color and 0x00FFFFFF) or (alpha shl 24)

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density + 0.5f).toInt()

    /** 右上角的小圆形箭头，暗示「可以进去」。 */
    private class ArrowBadge(context: Context, private val tint: Int) : View(context) {
        private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            style = android.graphics.Paint.Style.STROKE
            strokeCap = android.graphics.Paint.Cap.ROUND
            strokeJoin = android.graphics.Paint.Join.ROUND
        }

        override fun onDraw(canvas: android.graphics.Canvas) {
            val d = resources.displayMetrics.density
            paint.color = withAlpha(tint, 0x66)
            paint.strokeWidth = 1f * d
            canvas.drawCircle(width / 2f, height / 2f, width / 2f - d, paint)
            paint.color = tint
            paint.strokeWidth = 1.6f * d
            val cx = width / 2f
            val cy = height / 2f
            val r = width * 0.17f
            val path = android.graphics.Path().apply {
                moveTo(cx - r * 0.9f, cy + r * 0.9f)
                lineTo(cx + r * 0.9f, cy - r * 0.9f)
                moveTo(cx - r * 0.2f, cy - r * 0.9f)
                lineTo(cx + r * 0.9f, cy - r * 0.9f)
                lineTo(cx + r * 0.9f, cy + r * 0.2f)
            }
            canvas.drawPath(path, paint)
        }

        private fun withAlpha(color: Int, alpha: Int): Int =
            (color and 0x00FFFFFF) or (alpha shl 24)
    }

    private companion object {
        private const val CARD_GAP_DP = 10
        private const val CARD_HEIGHT_DP = 116

        /** 六大分区：名称、副标题、图标、PGC season_type、主题色。 */
        private val ZONES = listOf(
            Zone("番剧", "新番 · 追番榜 · 评分", R.drawable.zone_bangumi, 1, 0xFFE25582.toInt()),
            Zone("国创", "国漫 · 新作 · 热榜", R.drawable.zone_guochuang, 4, 0xFF4B7EC9.toInt()),
            Zone("纪录片", "人文 · 自然 · 历史", R.drawable.zone_documentary, 3, 0xFF2D8A56.toInt()),
            Zone("电影", "院线 · 高分 · 片库", R.drawable.zone_movie, 2, 0xFFB0781B.toInt()),
            Zone("电视剧", "热播 · 连载 · 全集", R.drawable.zone_tv, 5, 0xFF8E6BC9.toInt()),
            Zone("综艺", "真人秀 · 脱口秀 · 音乐", R.drawable.zone_variety, 7, 0xFFD9724B.toInt())
        )
    }
}
