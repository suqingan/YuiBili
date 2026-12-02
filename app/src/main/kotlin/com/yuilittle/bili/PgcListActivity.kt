package com.yuilittle.bili

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.AbsListView
import android.widget.BaseAdapter
import android.widget.FrameLayout
import android.widget.GridView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/**
 * 番剧 / 影视类分区的片单页（番剧、国创、纪录片、电影、电视剧、综艺）。
 *
 * 数据来自 pgc/season/index/result，支持按追番人数 / 播放数 / 评分 / 更新时间等排序，
 * 分页拉取；点任意封面进入 [PgcDetailActivity]（剧集详情与播放）。
 *
 * 布局：封面为 3:4 竖版海报，一行 6 张（窄屏自动降到 3 张，避免封面被压得过小）。
 */
class PgcListActivity : Activity() {

    companion object {
        private const val EXTRA_SEASON_TYPE = "pgc_season_type"
        private const val EXTRA_TITLE = "pgc_title"

        fun open(context: Context, seasonType: Int, title: String) {
            val intent = Intent(context, PgcListActivity::class.java)
                .putExtra(EXTRA_SEASON_TYPE, seasonType)
                .putExtra(EXTRA_TITLE, title)
            context.startActivity(intent)
            if (context is Activity) {
                @Suppress("DEPRECATION")
                context.overridePendingTransition(R.anim.slide_in_right, R.anim.slide_out_left_soft)
            }
        }
    }

    private var seasonType = 1
    private var feedTitle = "番剧"

    private lateinit var headerSub: TextView
    private lateinit var gridView: GridView
    private lateinit var adapter: SeasonAdapter
    private lateinit var stateView: TextView
    private lateinit var sortMenu: SortMenuUi

    private val items = ArrayList<PgcSeason>()
    private var page = 1
    private var loading = false
    private var hasMore = true
    private var generation = 0
    private var order = 3

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Theme.init(this)
        Theme.applySystemBars(this)
        PlayerSettingsStore.applyHomeOrientation(this)

        seasonType = intent.getIntExtra(EXTRA_SEASON_TYPE, 1)
        feedTitle = intent.getStringExtra(EXTRA_TITLE).orEmpty().ifBlank { "番剧" }
        order = sortOptions().first().second

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(COLOR_BACKGROUND)
        }

        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(6), dp(6), dp(14), dp(2))
        }
        bar.addView(
            Ds.backIcon(this, COLOR_INK) { finishWithAnim() },
            LinearLayout.LayoutParams(dp(40), dp(40))
        )
        val titleBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(4), 0, dp(6), 0)
        }
        titleBox.addView(TextView(this).apply {
            text = feedTitle
            textSize = 18f
            typeface = Ds.display(bold = true)
            setTextColor(COLOR_INK)
        })
        headerSub = TextView(this).apply {
            text = subtitle()
            textSize = 11.5f
            typeface = Ds.body()
            setTextColor(COLOR_MUTED)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, dp(2), 0, 0)
        }
        titleBox.addView(headerSub)
        bar.addView(titleBox, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        sortMenu = SortMenuUi(
            this,
            sortOptions().map { it.first },
            0
        ) { index -> onSortPicked(index) }
        bar.addView(sortMenu.view, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { rightMargin = dp(6) })

        bar.addView(TextView(this).apply {
            text = "刷新"
            textSize = 12.5f
            typeface = Ds.body(true)
            setTextColor(Ds.colors.muted)
            background = Ds.pill(
                this@PgcListActivity, Ds.colors.surfaceRaised, Ds.colors.lineSoft,
                Ds.hairline(this@PgcListActivity)
            )
            setPadding(dp(12), dp(6), dp(12), dp(6))
            Ds.bindPressFeedback(this, 0.94f)
            setOnClickListener { reload() }
        })
        root.addView(bar, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ))

        adapter = SeasonAdapter()
        gridView = GridView(this).apply {
            numColumns = columns()
            horizontalSpacing = dp(7)
            verticalSpacing = dp(11)
            stretchMode = GridView.STRETCH_COLUMN_WIDTH
            setSelector(android.R.color.transparent)
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            clipToPadding = false
            setPadding(dp(12), dp(8), dp(12), dp(26))
            adapter = this@PgcListActivity.adapter
            setOnScrollListener(object : AbsListView.OnScrollListener {
                override fun onScrollStateChanged(view: AbsListView?, state: Int) = Unit
                override fun onScroll(
                    view: AbsListView?, firstVisibleItem: Int,
                    visibleItemCount: Int, totalItemCount: Int
                ) {
                    if (totalItemCount == 0) return
                    if (firstVisibleItem + visibleItemCount >= totalItemCount - 4) loadNextPage()
                }
            })
        }
        root.addView(gridView, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
        ))

        stateView = TextView(this).apply {
            textSize = 13.5f
            gravity = Gravity.CENTER
            setTextColor(COLOR_MUTED)
            setLineSpacing(dp(4).toFloat(), 1f)
            setPadding(dp(28), dp(48), dp(28), dp(40))
            visibility = View.GONE
        }
        root.addView(stateView, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ))

        setContentView(root)
        reload()
    }

    // ── 排序 ─────────────────────────────────────────────────

    /** 每个 season_type 可用的排序：标签 -> pgc order 参数。 */
    private fun sortOptions(): List<Pair<String, Int>> = when (seasonType) {
        1, 4 -> listOf(
            "按追番人数" to 3,
            "按播放数" to 2,
            "按评分" to 4,
            "按更新时间" to 1
        )
        2 -> listOf(
            "按热度" to 0,
            "按播放数" to 2,
            "按评分" to 4,
            "按上映时间" to 6
        )
        else -> listOf(
            "按热度" to 0,
            "按播放数" to 2,
            "按评分" to 4,
            "按更新时间" to 1
        )
    }

    private fun onSortPicked(index: Int) {
        val next = sortOptions().getOrNull(index) ?: return
        if (next.second == order) return
        order = next.second
        reload()
    }

    private fun subtitle(): String =
        "$feedTitle · ${sortOptions().firstOrNull { it.second == order }?.first ?: "排序"}"

    /**
     * 手机一行 4 张竖版海报（封面尺寸正常、不糊），宽屏平板 6 张，超大屏 8 张。
     * 之前手机 6 张会让每张只有 50dp 左右，封面被压得又小又糊。
     */
    private fun columns(): Int {
        val widthDp = resources.configuration.screenWidthDp
        return when {
            widthDp >= 1000 -> 8
            widthDp >= 700 -> 6
            else -> 4
        }
    }

    private fun reload() {
        generation++
        page = 1
        hasMore = true
        loading = false
        items.clear()
        adapter.notifyDataSetChanged()
        headerSub.text = subtitle()
        loadNextPage()
    }

    private fun loadNextPage() {
        if (loading || !hasMore) return
        loading = true
        val current = generation
        val requestPage = page
        if (items.isEmpty()) {
            stateView.text = "正在加载…"
            stateView.visibility = View.VISIBLE
        }
        BiliApi.fetchPgcSeasons(seasonType, requestPage, order) { seasons, hasNext, error ->
            if (current != generation || isFinishing || isDestroyed) return@fetchPgcSeasons
            loading = false
            if (error != null) {
                if (items.isEmpty()) {
                    stateView.text = "加载失败：$error\n点这里重试"
                    stateView.visibility = View.VISIBLE
                    stateView.setOnClickListener { reload() }
                }
                return@fetchPgcSeasons
            }
            val list = seasons.orEmpty()
            if (requestPage == 1) items.clear()
            items.addAll(list)
            hasMore = hasNext && list.isNotEmpty()
            page = requestPage + 1
            adapter.notifyDataSetChanged()
            if (items.isEmpty()) {
                stateView.text = "这个分区暂时还没有内容"
                stateView.visibility = View.VISIBLE
            } else {
                stateView.visibility = View.GONE
                stateView.setOnClickListener(null)
            }
        }
    }

    private inner class SeasonAdapter : BaseAdapter() {
        override fun getCount(): Int = items.size
        override fun getItem(position: Int): Any = items[position]
        override fun getItemId(position: Int): Long = items[position].seasonId
        override fun hasStableIds(): Boolean = true

        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
            val item = items[position]
            val column = convertView as? LinearLayout ?: LinearLayout(this@PgcListActivity).apply {
                orientation = LinearLayout.VERTICAL
                isClickable = true
            }
            column.removeAllViews()

            val coverBox = FrameLayout(this@PgcListActivity).apply {
                background = Ds.card(
                    this@PgcListActivity, Ds.colors.surfaceRaised, null, Ds.Radius.hairline, 0
                )
                clipToOutline = true
            }
            val cover = ImageView(this@PgcListActivity).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
            }
            coverBox.addView(cover, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT
            ))
            if (item.badge.isNotBlank()) {
                coverBox.addView(TextView(this@PgcListActivity).apply {
                    text = item.badge
                    textSize = 9f
                    typeface = Ds.body(true)
                    setTextColor(android.graphics.Color.WHITE)
                    setPadding(dp(3), 0, dp(3), dp(1))
                    background = Ds.card(
                        this@PgcListActivity, 0xCCFB7299.toInt(), null, Ds.Radius.chip, 0
                    )
                }, FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                    Gravity.TOP or Gravity.START
                ).apply {
                    leftMargin = dp(4)
                    topMargin = dp(4)
                })
            }
            if (item.score.isNotBlank()) {
                coverBox.addView(TextView(this@PgcListActivity).apply {
                    text = item.score
                    textSize = 9f
                    typeface = Ds.body(true)
                    setTextColor(android.graphics.Color.WHITE)
                    setPadding(dp(3), 0, dp(3), dp(1))
                    background = Ds.card(
                        this@PgcListActivity, 0xB3000000.toInt(), null, Ds.Radius.chip, 0
                    )
                }, FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                    Gravity.BOTTOM or Gravity.END
                ).apply {
                    rightMargin = dp(4)
                    bottomMargin = dp(4)
                })
            }
            val coverHeight = coverHeight()
            column.addView(coverBox, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, coverHeight
            ))
            // 分区接口的封面常带 @480w_640h 这类后缀（可能偏小）。这里主动换成 3:4 的
            // 480×640 高清图，四列布局下每张卡片都能清晰显示且不变形。
            CoverLoader.load(cover, hiresCover(item.cover), thumbEdge = coverHeight.coerceAtLeast(dp(420)))

            column.addView(TextView(this@PgcListActivity).apply {
                text = item.title
                textSize = 11.5f
                typeface = Ds.body(true)
                setTextColor(Ds.colors.text)
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
                includeFontPadding = false
                setLineSpacing(dp(1).toFloat(), 1f)
                setPadding(0, dp(5), 0, 0)
            })
            if (item.indexShow.isNotBlank()) {
                column.addView(TextView(this@PgcListActivity).apply {
                    text = item.indexShow
                    textSize = 10f
                    typeface = Ds.body()
                    setTextColor(Ds.colors.muted)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    includeFontPadding = false
                    setPadding(0, dp(2), 0, 0)
                })
            }

            column.setOnClickListener {
                PgcDetailActivity.open(this@PgcListActivity, item.seasonId)
            }
            return column
        }
    }

    /** 把任意封面地址统一成 3:4 的 480×640 高清图，避免拿到接口里的低清缩略图。 */
    private fun hiresCover(raw: String): String {
        val base = raw.substringBefore('@')
        if (base.isBlank()) return raw
        return base + "@480w_640h.webp"
    }

    /** 一列实际可用宽度（已扣掉左右内边距与列间距），按 3:4 竖版海报算封面高度。 */
    private fun coverHeight(): Int {
        val cols = columns()
        val width = resources.displayMetrics.widthPixels
        val content = width - dp(24) - dp(7) * (cols - 1)
        val cardWidth = (content / cols).coerceAtLeast(dp(60))
        return cardWidth * 4 / 3
    }

    private fun finishWithAnim() {
        finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(R.anim.slide_in_left_soft, R.anim.slide_out_right)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density + 0.5f).toInt()
}
