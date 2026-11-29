package com.yuilittle.bili

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView

/**
 * 手机端「收藏」根页面：单列收藏夹列表。
 * 点击某个收藏夹会打开 [ProfileSubActivity] 的收藏模式并直接进入该夹，
 * 夹内列表沿用原有的收藏页实现（支持批量管理、搜索等）。
 */
internal class MobileFavoritesPageView(
    private val activity: Activity
) : FrameLayout(activity) {

    private lateinit var listView: ListView
    private lateinit var stateView: TextView
    private lateinit var countLabel: TextView
    private lateinit var adapter: FolderAdapter

    private val folders = ArrayList<FavoriteFolder>()
    private var loading = false
    private var gen = 0

    init {
        setBackgroundColor(COLOR_BACKGROUND)
        buildUi()
    }

    fun onPageActivated() {
        if (folders.isEmpty() && !loading) refresh()
    }

    fun refresh() {
        val current = ++gen
        loading = true
        stateView.visibility = View.VISIBLE
        stateView.text = "正在加载收藏夹…"
        stateView.setOnClickListener(null)

        if (!BiliSessionStore.isLoggedIn()) {
            loading = false
            folders.clear()
            adapter.notifyDataSetChanged()
            countLabel.text = ""
            stateView.text = "登录后可查看收藏夹"
            return
        }

        BiliApi.fetchFavoriteFolders { list, error ->
            if (current != gen || activity.isFinishing || activity.isDestroyed) return@fetchFavoriteFolders
            loading = false
            folders.clear()
            if (error != null) {
                adapter.notifyDataSetChanged()
                countLabel.text = ""
                stateView.text = "加载失败：$error\n点这里重试"
                stateView.setOnClickListener { refresh() }
                stateView.visibility = View.VISIBLE
                return@fetchFavoriteFolders
            }
            folders.addAll(list)
            adapter.notifyDataSetChanged()
            countLabel.text = if (folders.isEmpty()) "" else "${folders.size} 个收藏夹"
            if (folders.isEmpty()) {
                stateView.text = "还没有收藏夹\n在视频详情页点收藏即可创建"
                stateView.visibility = View.VISIBLE
            } else {
                stateView.visibility = View.GONE
            }
        }
    }

    private fun openFolder(folder: FavoriteFolder) {
        activity.startActivity(
            Intent(activity, ProfileSubActivity::class.java)
                .putExtra(ProfileSubActivity.EXTRA_MODE, ProfileSubActivity.MODE_FAVORITES)
                .putExtra(ProfileSubActivity.EXTRA_FAV_MEDIA_ID, folder.id)
        )
        @Suppress("DEPRECATION")
        activity.overridePendingTransition(R.anim.slide_in_right, R.anim.slide_out_left_soft)
    }

    private fun buildUi() {
        val c = Ds.colors
        val column = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), 0)
        }

        val header = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2), 0, dp(2), dp(10))
        }
        val titleStack = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        titleStack.addView(TextView(activity).apply {
            text = "我的收藏"
            textSize = 19f
            typeface = Ds.display(bold = true)
            setTextColor(c.text)
        })
        countLabel = TextView(activity).apply {
            text = ""
            textSize = 11.5f
            typeface = Ds.body()
            setTextColor(c.muted)
            setPadding(0, dp(2), 0, 0)
        }
        titleStack.addView(countLabel)
        header.addView(titleStack, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        header.addView(TextView(activity).apply {
            text = "刷新"
            textSize = 12.5f
            typeface = Ds.body(true)
            setTextColor(c.muted)
            background = Ds.pill(activity, c.surfaceRaised, c.lineSoft, Ds.hairline(activity))
            setPadding(dp(12), dp(6), dp(12), dp(6))
            Ds.bindPressFeedback(this, 0.94f)
            setOnClickListener { refresh() }
        })
        column.addView(header, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ))

        adapter = FolderAdapter()
        listView = ListView(activity).apply {
            divider = android.graphics.drawable.ColorDrawable(Color.TRANSPARENT)
            dividerHeight = dp(8)
            setSelector(android.R.color.transparent)
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            setPadding(0, dp(2), 0, dp(28))
            clipToPadding = false
            adapter = this@MobileFavoritesPageView.adapter
        }
        column.addView(listView, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
        ))
        addView(column, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

        stateView = TextView(activity).apply {
            textSize = 13.5f
            gravity = Gravity.CENTER
            setTextColor(c.muted)
            setLineSpacing(dp(4).toFloat(), 1f)
            setPadding(dp(28), dp(40), dp(28), dp(40))
            visibility = View.GONE
        }
        addView(stateView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
    }

    private inner class FolderAdapter : BaseAdapter() {
        override fun getCount(): Int = folders.size
        override fun getItem(position: Int): Any = folders[position]
        override fun getItemId(position: Int): Long = folders[position].id
        override fun hasStableIds(): Boolean = true

        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
            val folder = folders[position]
            val row = convertView as? LinearLayout ?: LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                isClickable = true
                setPadding(dp(10), dp(9), dp(10), dp(9))
            }
            row.removeAllViews()
            row.background = Ds.card(activity, COLOR_CARD, Ds.colors.lineSoft, Ds.Radius.card)

            val coverBox = FrameLayout(activity).apply {
                background = Ds.card(activity, COLOR_ROSE_SOFT, null, Ds.Radius.control, 0)
                clipToOutline = true
            }
            if (folder.cover.isNotBlank()) {
                val cover = ImageView(activity).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
                CoverLoader.load(cover, folder.cover, thumbEdge = dp(200))
                coverBox.addView(cover, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
            } else {
                coverBox.addView(TextView(activity).apply {
                    text = folder.name.take(1)
                    textSize = 20f
                    typeface = Ds.display(bold = true)
                    gravity = Gravity.CENTER
                    setTextColor(COLOR_ROSE)
                }, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
            }
            row.addView(coverBox, LinearLayout.LayoutParams(dp(96), dp(60)).apply {
                rightMargin = dp(12)
            })

            val textCol = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
            textCol.addView(TextView(activity).apply {
                text = folder.name
                textSize = 14.5f
                typeface = Ds.body(true)
                setTextColor(Ds.colors.text)
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
            })
            textCol.addView(TextView(activity).apply {
                text = buildString {
                    append("${folder.count} 个视频")
                    if (!folder.isPublic) append(" · 私密")
                }
                textSize = 11.5f
                typeface = Ds.body()
                setTextColor(Ds.colors.muted)
                setPadding(0, dp(5), 0, 0)
            })
            row.addView(textCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(
                Ds.chevronRightIcon(activity, Ds.colors.subtle, 1.7f),
                LinearLayout.LayoutParams(dp(14), dp(14))
            )

            row.setOnClickListener { openFolder(folder) }
            return row
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density + 0.5f).toInt()
}
