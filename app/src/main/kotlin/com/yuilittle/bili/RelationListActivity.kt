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
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView

/**
 * 「我的 → 关注 / 粉丝」列表页。
 *
 * - 顶部两个胶囊切换 关注 / 粉丝，分别请求 x/relation/followings 与 x/relation/followers；
 * - 列表项展示头像、昵称、签名与认证信息；
 * - 点击整行或头像跳转到该用户的空间页（[SpaceActivity.open]）；
 * - 滚到底部自动加载下一页，接口 `total` 决定是否还有更多。
 */
class RelationListActivity : Activity() {

    companion object {
        const val TAB_FOLLOWING = 0
        const val TAB_FOLLOWER = 1

        private const val EXTRA_TAB = "relation_tab"
        private const val EXTRA_MID = "relation_mid"
        private const val PAGE_SIZE = 20

        fun open(context: Context, tab: Int, mid: Long = 0L) {
            val intent = Intent(context, RelationListActivity::class.java)
                .putExtra(EXTRA_TAB, tab)
                .putExtra(EXTRA_MID, mid)
            context.startActivity(intent)
            if (context is Activity) {
                @Suppress("DEPRECATION")
                context.overridePendingTransition(R.anim.slide_in_right, R.anim.slide_out_left_soft)
            }
        }
    }

    private var tab = TAB_FOLLOWING
    private var mid = 0L

    private lateinit var titleView: TextView
    private lateinit var countView: TextView
    private lateinit var tabFollowing: TextView
    private lateinit var tabFollower: TextView
    private lateinit var listView: ListView
    private lateinit var adapter: RelationAdapter
    private lateinit var stateView: TextView

    private val items = ArrayList<RelationUser>()
    private var page = 1
    private var loading = false
    private var hasMore = true
    private var generation = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Theme.init(this)
        Theme.applySystemBars(this)
        PlayerSettingsStore.applyHomeOrientation(this)

        tab = intent.getIntExtra(EXTRA_TAB, TAB_FOLLOWING)
        mid = intent.getLongExtra(EXTRA_MID, 0L)
        if (mid <= 0L) mid = BiliSessionStore.cachedProfile()?.uid ?: 0L

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(COLOR_BACKGROUND)
        }

        // ── 顶栏：返回 + 标题 ──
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
            setPadding(dp(4), 0, 0, 0)
        }
        titleView = TextView(this).apply {
            text = "关注"
            textSize = 18f
            typeface = Ds.display(bold = true)
            setTextColor(COLOR_INK)
        }
        countView = TextView(this).apply {
            textSize = 11.5f
            typeface = Ds.body()
            setTextColor(COLOR_MUTED)
            setPadding(0, dp(2), 0, 0)
        }
        titleBox.addView(titleView)
        titleBox.addView(countView)
        bar.addView(titleBox, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(bar, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ))

        // ── 关注 / 粉丝 切换 ──
        val switchRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(4), dp(16), dp(8))
        }
        tabFollowing = buildTabChip("关注") { switchTab(TAB_FOLLOWING) }
        tabFollower = buildTabChip("粉丝") { switchTab(TAB_FOLLOWER) }
        switchRow.addView(tabFollowing, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, dp(32)
        ).apply { rightMargin = dp(8) })
        switchRow.addView(tabFollower, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, dp(32)
        ))
        root.addView(switchRow)

        adapter = RelationAdapter()
        listView = ListView(this).apply {
            divider = null
            dividerHeight = 0
            setSelector(android.R.color.transparent)
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            clipToPadding = false
            setPadding(dp(8), 0, dp(8), dp(24))
            adapter = this@RelationListActivity.adapter
            setOnScrollListener(object : AbsListView.OnScrollListener {
                override fun onScrollStateChanged(view: AbsListView?, state: Int) = Unit
                override fun onScroll(
                    view: AbsListView?, firstVisibleItem: Int,
                    visibleItemCount: Int, totalItemCount: Int
                ) {
                    if (totalItemCount == 0) return
                    if (firstVisibleItem + visibleItemCount >= totalItemCount - 2) loadNextPage()
                }
            })
        }
        root.addView(listView, LinearLayout.LayoutParams(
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
        applyTabStyles()
        reload()
    }

    private fun buildTabChip(label: String, onClick: () -> Unit): TextView =
        TextView(this).apply {
            text = label
            textSize = 13f
            gravity = Gravity.CENTER
            includeFontPadding = false
            setPadding(dp(16), 0, dp(16), 0)
            isClickable = true
            isFocusable = true
            Ds.bindPressFeedback(this, 0.94f)
            setOnClickListener { onClick() }
        }

    private fun applyTabStyles() {
        val followingSelected = tab == TAB_FOLLOWING
        style(tabFollowing, followingSelected)
        style(tabFollower, !followingSelected)
        titleView.text = if (followingSelected) "我的关注" else "我的粉丝"
    }

    private fun style(view: TextView, selected: Boolean) {
        val c = Ds.colors
        view.background = if (selected) {
            Ds.pill(this, c.accentSoft, null, 0)
        } else {
            Ds.pill(this, c.surfaceRaised, c.lineSoft, Ds.hairline(this))
        }
        view.setTextColor(if (selected) c.accent else c.muted)
        view.typeface = Ds.body(selected)
    }

    private fun switchTab(next: Int) {
        if (tab == next) return
        tab = next
        applyTabStyles()
        reload()
    }

    private fun reload() {
        generation++
        page = 1
        hasMore = true
        loading = false
        items.clear()
        adapter.notifyDataSetChanged()
        countView.text = ""
        if (mid <= 0L) {
            showState("未获取到账号信息\n请返回重新登录后再试")
            return
        }
        if (!BiliSessionStore.isLoggedIn()) {
            showState("登录后可查看关注与粉丝列表")
            return
        }
        stateView.visibility = View.GONE
        loadNextPage()
    }

    private fun loadNextPage() {
        if (loading || !hasMore) return
        loading = true
        val current = generation
        val requestPage = page
        val followers = tab == TAB_FOLLOWER
        if (items.isEmpty()) {
            stateView.visibility = View.VISIBLE
            stateView.text = "正在加载…"
        }
        BiliApi.fetchRelationUsers(mid, followers, requestPage) { users, more, error ->
            if (current != generation || isFinishing || isDestroyed) return@fetchRelationUsers
            loading = false
            if (error != null) {
                if (items.isEmpty()) {
                    showState("加载失败：$error\n点这里重试")
                    stateView.setOnClickListener { reload() }
                }
                return@fetchRelationUsers
            }
            val list = users.orEmpty()
            hasMore = more && list.isNotEmpty()
            if (requestPage == 1) items.clear()
            items.addAll(list)
            page = requestPage + 1
            adapter.notifyDataSetChanged()
            countView.text = if (items.isEmpty()) "" else "共 ${items.size} 位${if (followers) "粉丝" else "关注"}"
            if (items.isEmpty()) {
                showState(
                    if (followers) "还没有粉丝\n多发点作品吧" else "还没有关注任何人"
                )
            } else {
                stateView.visibility = View.GONE
                stateView.setOnClickListener(null)
            }
        }
    }

    private fun showState(text: String) {
        stateView.text = text
        stateView.visibility = View.VISIBLE
        countView.text = ""
    }

    private fun openSpace(user: RelationUser) {
        SpaceActivity.open(this, user.mid, user.name, user.face)
    }

    private inner class RelationAdapter : BaseAdapter() {
        override fun getCount(): Int = items.size
        override fun getItem(position: Int): Any = items[position]
        override fun getItemId(position: Int): Long = items[position].mid
        override fun hasStableIds(): Boolean = true

        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
            val user = items[position]
            val row = convertView as? LinearLayout ?: LinearLayout(this@RelationListActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(10), dp(10), dp(10), dp(10))
                isClickable = true
            }
            row.tag = user.mid
            row.removeAllViews()

            val avatarBox = FrameLayout(this@RelationListActivity).apply {
                background = Ds.circle(Ds.colors.surfaceRaised)
                clipToOutline = true
            }
            val avatar = ImageView(this@RelationListActivity).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
            }
            avatarBox.addView(avatar, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT
            ))
            if (user.face.isNotBlank()) {
                CoverLoader.load(avatar, user.face, thumbEdge = dp(96), cropThumb = false)
            }
            avatarBox.isClickable = true
            avatarBox.setOnClickListener { openSpace(user) }
            row.addView(avatarBox, LinearLayout.LayoutParams(dp(44), dp(44)).apply {
                rightMargin = dp(12)
            })

            val textCol = LinearLayout(this@RelationListActivity).apply {
                orientation = LinearLayout.VERTICAL
            }
            val nameRow = LinearLayout(this@RelationListActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            nameRow.addView(TextView(this@RelationListActivity).apply {
                text = user.name
                textSize = 14.5f
                typeface = Ds.body(true)
                setTextColor(COLOR_INK)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ))
            if (user.verifiedLabel.isNotBlank()) {
                nameRow.addView(TextView(this@RelationListActivity).apply {
                    text = user.verifiedLabel
                    textSize = 10f
                    typeface = Ds.body()
                    setTextColor(Ds.colors.cold)
                    background = Ds.card(
                        this@RelationListActivity,
                        fill = 0x1A4B7EC9,
                        border = null,
                        radiusDp = Ds.Radius.chip,
                        borderPx = 0
                    )
                    setPadding(dp(6), dp(1), dp(6), dp(1))
                }, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { leftMargin = dp(6) })
            }
            textCol.addView(nameRow)
            textCol.addView(TextView(this@RelationListActivity).apply {
                text = user.sign.ifBlank { "这个用户很神秘，什么都没写" }
                textSize = 11.5f
                typeface = Ds.body()
                setTextColor(COLOR_MUTED)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(0, dp(3), 0, 0)
            })
            row.addView(textCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

            row.addView(
                Ds.chevronRightIcon(this@RelationListActivity, Ds.colors.subtle, 1.6f),
                LinearLayout.LayoutParams(dp(14), dp(14)).apply { leftMargin = dp(8) }
            )
            row.setOnClickListener { openSpace(user) }
            return row
        }
    }

    private fun finishWithAnim() {
        finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(R.anim.slide_in_left_soft, R.anim.slide_out_right)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density + 0.5f).toInt()
}
