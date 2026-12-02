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
 * 「我的追番 / 我的追剧」。
 *
 * 数据来自 B 站账号的 bangumi 收藏（x/space/bangumi/follow/list）：
 * type=1 对应番剧/国创的追番，type=2 对应影视的追剧。顶部可在两者间切换，
 * 封面沿用 3:4 海报，点击进入 [PgcDetailActivity]。
 */
class BangumiFollowActivity : Activity() {

    companion object {
        private const val EXTRA_TYPE = "bangumi_follow_type"

        fun open(context: Context, type: Int) {
            val intent = Intent(context, BangumiFollowActivity::class.java)
                .putExtra(EXTRA_TYPE, if (type == 2) 2 else 1)
            context.startActivity(intent)
            if (context is Activity) {
                @Suppress("DEPRECATION")
                context.overridePendingTransition(R.anim.slide_in_right, R.anim.slide_out_left_soft)
            }
        }
    }

    private var type = 1
    private lateinit var gridView: GridView
    private lateinit var adapter: FollowAdapter
    private lateinit var stateView: TextView
    private lateinit var tabBangumi: TextView
    private lateinit var tabCinema: TextView
    private lateinit var subtitleView: TextView

    private val items = ArrayList<BangumiFollow>()
    private var page = 1
    private var loading = false
    private var hasMore = true
    private var generation = 0

    private var firstResume = true

    override fun onResume() {
        super.onResume()
        // 从详情页追番/取消追番回来时同步最新状态
        if (firstResume) {
            firstResume = false
        } else {
            reload()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Theme.init(this)
        Theme.applySystemBars(this)
        PlayerSettingsStore.applyHomeOrientation(this)

        type = if (intent.getIntExtra(EXTRA_TYPE, 1) == 2) 2 else 1

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(COLOR_BACKGROUND)
        }
        root.addView(buildHeader(), LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ))

        adapter = FollowAdapter()
        gridView = GridView(this).apply {
            numColumns = columns()
            horizontalSpacing = dp(10)
            verticalSpacing = dp(14)
            stretchMode = GridView.STRETCH_COLUMN_WIDTH
            setSelector(android.R.color.transparent)
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            clipToPadding = false
            setPadding(dp(16), dp(6), dp(16), dp(28))
            adapter = this@BangumiFollowActivity.adapter
            setOnScrollListener(object : AbsListView.OnScrollListener {
                override fun onScrollStateChanged(view: AbsListView?, state: Int) = Unit
                override fun onScroll(
                    view: AbsListView?, firstVisibleItem: Int,
                    visibleItemCount: Int, totalItemCount: Int
                ) {
                    if (totalItemCount == 0) return
                    if (firstVisibleItem + visibleItemCount >= totalItemCount - 3) loadNextPage()
                }
            })
        }
        stateView = TextView(this).apply {
            textSize = 13.5f
            gravity = Gravity.CENTER
            setTextColor(COLOR_MUTED)
            setLineSpacing(dp(4).toFloat(), 1f)
            setPadding(dp(30), dp(56), dp(30), dp(40))
            visibility = View.GONE
        }
        val contentHost = FrameLayout(this)
        contentHost.addView(gridView, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT
        ))
        contentHost.addView(stateView, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.CENTER
        ))
        root.addView(contentHost, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
        ))

        setContentView(root)
        syncTabs()
        reload()
    }

    private fun buildHeader(): View {
        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(4), 0, dp(3))
        }
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(6), dp(6), dp(16), dp(2))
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
            text = "追番追剧"
            textSize = 18f
            typeface = Ds.display(bold = true)
            setTextColor(COLOR_INK)
        })
        subtitleView = TextView(this).apply {
            textSize = 11.5f
            typeface = Ds.body()
            setTextColor(COLOR_MUTED)
            setPadding(0, dp(2), 0, 0)
        }
        titleBox.addView(subtitleView)
        bar.addView(titleBox, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        wrap.addView(bar, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ))

        val tabs = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(16), dp(4), dp(16), dp(6))
        }
        tabBangumi = tabPill("我的追番")
        tabCinema = tabPill("我的追剧")
        tabBangumi.setOnClickListener { switchType(1) }
        tabCinema.setOnClickListener { switchType(2) }
        tabs.addView(tabBangumi, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ))
        tabs.addView(tabCinema, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { leftMargin = dp(8) })
        wrap.addView(tabs, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ))
        return wrap
    }

    private fun tabPill(label: String): TextView = TextView(this).apply {
        text = label
        textSize = 13f
        typeface = Ds.body(true)
        gravity = Gravity.CENTER
        isClickable = true
        isFocusable = true
        setPadding(dp(16), dp(7), dp(16), dp(7))
        Ds.bindPressFeedback(this, 0.95f)
    }

    private fun switchType(next: Int) {
        if (type == next) return
        type = next
        syncTabs()
        reload()
    }

    private fun syncTabs() {
        applyTab(tabBangumi, active = type == 1)
        applyTab(tabCinema, active = type == 2)
        subtitleView.text = if (type == 1) "番剧 · 国创的追番记录" else "电影 · 电视剧 · 纪录片的追剧记录"
    }

    private fun applyTab(tab: TextView, active: Boolean) {
        if (active) {
            tab.setTextColor(COLOR_ON_ROSE)
            tab.background = Ds.pill(this, COLOR_ROSE)
        } else {
            tab.setTextColor(Ds.colors.muted)
            tab.background = Ds.pill(this, Ds.colors.surfaceRaised, Ds.colors.lineSoft, Ds.hairline(this))
        }
    }

    private fun columns(): Int {
        val widthDp = resources.configuration.screenWidthDp
        return when {
            widthDp >= 900 -> 6
            widthDp >= 600 -> 5
            else -> 3
        }
    }

    private fun reload() {
        generation++
        page = 1
        hasMore = true
        loading = false
        items.clear()
        adapter.notifyDataSetChanged()
        loadNextPage()
    }

    private fun loadNextPage() {
        if (loading || !hasMore) return
        if (!BiliSessionStore.isLoggedIn()) {
            showState("登录后可同步账号里的${if (type == 1) "追番" else "追剧"}记录")
            return
        }
        loading = true
        val current = generation
        val requestPage = page
        if (items.isEmpty()) showState("正在同步…")
        BiliApi.fetchBangumiFollows(type, requestPage) { list, hasNext, error ->
            if (current != generation || isFinishing || isDestroyed) return@fetchBangumiFollows
            loading = false
            if (error != null) {
                if (items.isEmpty()) {
                    showState("同步失败：$error\n点这里重试")
                }
                return@fetchBangumiFollows
            }
            val data = list.orEmpty()
            if (requestPage == 1) items.clear()
            items.addAll(data)
            hasMore = hasNext && data.isNotEmpty()
            page = requestPage + 1
            adapter.notifyDataSetChanged()
            if (items.isEmpty()) {
                showState(if (type == 1) "还没有追番，去番剧页点「追番」试试" else "还没有追剧，去影视页点「追剧」试试")
            } else {
                stateView.visibility = View.GONE
                stateView.setOnClickListener(null)
            }
        }
    }

    private fun showState(text: String) {
        stateView.text = text
        stateView.visibility = View.VISIBLE
        stateView.setOnClickListener { reload() }
    }

    private inner class FollowAdapter : BaseAdapter() {
        override fun getCount(): Int = items.size
        override fun getItem(position: Int): Any = items[position]
        override fun getItemId(position: Int): Long = items[position].seasonId
        override fun hasStableIds(): Boolean = true

        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
            val item = items[position]
            val column = convertView as? LinearLayout ?: LinearLayout(this@BangumiFollowActivity).apply {
                orientation = LinearLayout.VERTICAL
                isClickable = true
            }
            column.removeAllViews()

            val coverBox = FrameLayout(this@BangumiFollowActivity).apply {
                background = Ds.card(
                    this@BangumiFollowActivity, Ds.colors.surfaceRaised, null, Ds.Radius.control, 0
                )
                clipToOutline = true
            }
            val cover = ImageView(this@BangumiFollowActivity).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
            }
            coverBox.addView(cover, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT
            ))
            // 已看进度角标
            if (item.progress.isNotBlank()) {
                coverBox.addView(TextView(this@BangumiFollowActivity).apply {
                    text = item.progress
                    textSize = 9f
                    typeface = Ds.body(true)
                    setTextColor(android.graphics.Color.WHITE)
                    setPadding(dp(6), dp(2), dp(6), dp(2))
                    background = Ds.card(
                        this@BangumiFollowActivity, 0xCC000000.toInt(), null, Ds.Radius.chip, 0
                    )
                }, FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                    Gravity.BOTTOM or Gravity.START
                ).apply {
                    leftMargin = dp(6)
                    bottomMargin = dp(6)
                })
            }
            val coverHeight = coverHeight()
            column.addView(coverBox, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, coverHeight
            ))
            CoverLoader.load(
                cover,
                if (item.cover.isBlank()) item.cover
                else item.cover.substringBefore('@') + "@480w_640h.webp",
                thumbEdge = coverHeight.coerceAtLeast(dp(360))
            )

            column.addView(TextView(this@BangumiFollowActivity).apply {
                text = item.title
                textSize = 12.5f
                typeface = Ds.body(true)
                setTextColor(COLOR_INK)
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
                includeFontPadding = false
                setLineSpacing(dp(2).toFloat(), 1f)
                setPadding(0, dp(6), 0, 0)
            })
            if (item.statusText.isNotBlank()) {
                column.addView(TextView(this@BangumiFollowActivity).apply {
                    text = item.statusText
                    textSize = 10.5f
                    typeface = Ds.body()
                    setTextColor(Ds.colors.subtle)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    includeFontPadding = false
                    setPadding(0, dp(3), 0, 0)
                })
            }

            column.setOnClickListener {
                PgcDetailActivity.open(this@BangumiFollowActivity, item.seasonId)
            }
            return column
        }
    }

    private fun coverHeight(): Int {
        val cols = columns()
        val width = resources.displayMetrics.widthPixels
        val content = width - dp(32) - dp(10) * (cols - 1)
        val cardWidth = (content / cols).coerceAtLeast(dp(72))
        return cardWidth * 4 / 3
    }

    private fun finishWithAnim() {
        finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(R.anim.slide_in_left_soft, R.anim.slide_out_right)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density + 0.5f).toInt()
}
