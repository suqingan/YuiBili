package com.yuilittle.bili

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Color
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
import android.widget.Toast

/**
 * 手机端「稍后再看」根页面：单列视频列表。
 * 数据来自 B 站账号的稍后再看（x/v2/history/toview），支持下拉刷新按钮、长按移出与清空。
 * 平板端仍走左侧 Rail + [TabletHistoryPageView] 同款风格，不需要这个页面。
 */
internal class WatchLaterPageView(
    private val activity: Activity
) : FrameLayout(activity) {

    private lateinit var listView: ListView
    private lateinit var stateView: TextView
    private lateinit var countLabel: TextView
    private lateinit var clearButton: TextView
    private lateinit var adapter: VideoRowAdapter

    private val items = ArrayList<VideoItem>()
    private var loading = false
    private var gen = 0

    init {
        setBackgroundColor(COLOR_BACKGROUND)
        buildUi()
    }

    /** 页面首次可见时加载；已有数据时不重复请求。 */
    fun onPageActivated() {
        if (items.isEmpty() && !loading) refresh()
    }

    fun refresh() {
        val current = ++gen
        loading = true
        stateView.visibility = View.VISIBLE
        stateView.text = "正在加载稍后再看…"
        setClearVisible(false)

        if (!BiliSessionStore.isLoggedIn()) {
            loading = false
            items.clear()
            adapter.notifyDataSetChanged()
            countLabel.text = ""
            stateView.text = "登录后可同步 B 站账号的「稍后再看」"
            return
        }

        BiliApi.fetchWatchLater { videos, error ->
            if (current != gen || activity.isFinishing || activity.isDestroyed) return@fetchWatchLater
            loading = false
            items.clear()
            if (error != null) {
                adapter.notifyDataSetChanged()
                stateView.text = "加载失败：$error\n点这里重试"
                stateView.setOnClickListener { refresh() }
                stateView.visibility = View.VISIBLE
                countLabel.text = ""
                return@fetchWatchLater
            }
            items.addAll(videos)
            adapter.notifyDataSetChanged()
            countLabel.text = if (items.isEmpty()) "" else "${items.size} 个视频"
            setClearVisible(items.isNotEmpty())
            if (items.isEmpty()) {
                stateView.text = "还没有稍后再看的视频\n在视频详情页点「稍后再看」即可收藏到这里"
                stateView.visibility = View.VISIBLE
            } else {
                stateView.visibility = View.GONE
                stateView.setOnClickListener(null)
            }
        }
    }

    private fun setClearVisible(visible: Boolean) {
        clearButton.visibility = if (visible) View.VISIBLE else View.GONE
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
            text = "稍后再看"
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

        clearButton = TextView(activity).apply {
            text = "清空"
            textSize = 12.5f
            typeface = Ds.body(true)
            setTextColor(c.muted)
            background = Ds.pill(activity, c.surface, c.lineSoft, Ds.hairline(activity))
            setPadding(dp(12), dp(6), dp(12), dp(6))
            visibility = View.GONE
            Ds.bindPressFeedback(this, 0.94f)
            setOnClickListener { confirmClear() }
        }
        header.addView(clearButton, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { rightMargin = dp(6) })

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

        adapter = VideoRowAdapter()
        listView = ListView(activity).apply {
            divider = null
            dividerHeight = 0
            setSelector(android.R.color.transparent)
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            setPadding(0, dp(2), 0, dp(28))
            clipToPadding = false
            adapter = this@WatchLaterPageView.adapter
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

    private fun confirmClear() {
        AlertDialog.Builder(activity)
            .setTitle("清空稍后再看")
            .setMessage("将清空 B 站账号下「稍后再看」的全部视频，不可恢复。")
            .setNegativeButton("取消", null)
            .setPositiveButton("清空") { _, _ ->
                BiliApi.clearWatchLater { ok, error ->
                    if (activity.isFinishing || activity.isDestroyed) return@clearWatchLater
                    if (ok) {
                        Toast.makeText(activity, "已清空稍后再看", Toast.LENGTH_SHORT).show()
                        refresh()
                    } else {
                        Toast.makeText(activity, error ?: "清空失败", Toast.LENGTH_SHORT).show()
                    }
                }
            }
            .show()
    }

    private fun removeItem(item: VideoItem) {
        BiliApi.removeWatchLater(item.aid) { ok, error ->
            if (activity.isFinishing || activity.isDestroyed) return@removeWatchLater
            if (!ok) {
                Toast.makeText(activity, error ?: "移出失败", Toast.LENGTH_SHORT).show()
                return@removeWatchLater
            }
            val index = items.indexOfFirst { it.aid == item.aid }
            if (index >= 0) {
                items.removeAt(index)
                adapter.notifyDataSetChanged()
                countLabel.text = if (items.isEmpty()) "" else "${items.size} 个视频"
                if (items.isEmpty()) {
                    setClearVisible(false)
                    stateView.text = "还没有稍后再看的视频\n在视频详情页点「稍后再看」即可收藏到这里"
                    stateView.visibility = View.VISIBLE
                }
            }
            Toast.makeText(activity, "已从稍后再看移除", Toast.LENGTH_SHORT).show()
        }
    }

    private fun showItemActions(item: VideoItem) {
        val options = arrayOf("立即播放", "从稍后再看移除")
        AlertDialog.Builder(activity)
            .setTitle(item.title)
            .setItems(options) { _, which ->
                when (which) {
                    0 -> VideoDetailActivity.open(
                        activity, item.bvid, item.aid, item.cid,
                        historyResumeMs(item.watchProgressSec, item.duration)
                    )
                    else -> removeItem(item)
                }
            }
            .show()
    }

    private inner class VideoRowAdapter : BaseAdapter() {
        override fun getCount(): Int = items.size
        override fun getItem(position: Int): Any = items[position]
        override fun getItemId(position: Int): Long = items[position].aid
        override fun hasStableIds(): Boolean = true

        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
            val item = items[position]
            val row = convertView as? LinearLayout ?: LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(7), 0, dp(7))
                isClickable = true
                isLongClickable = true
            }
            row.tag = item.aid
            row.removeAllViews()

            val coverBox = FrameLayout(activity).apply {
                background = Ds.card(activity, Ds.colors.surfaceRaised, null, Ds.Radius.control, 0)
                clipToOutline = true
            }
            val cover = ImageView(activity).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
            }
            coverBox.addView(cover, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
            val durationBadge = TextView(activity).apply {
                text = formatDuration(item.duration)
                textSize = 10f
                typeface = Ds.body(true)
                setTextColor(Color.WHITE)
                setPadding(dp(5), dp(1), dp(5), dp(1))
                background = Ds.card(activity, 0xB3000000.toInt(), null, Ds.Radius.chip, 0)
                visibility = if (item.duration > 0) View.VISIBLE else View.GONE
            }
            coverBox.addView(durationBadge, LayoutParams(
                LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.END
            ).apply {
                rightMargin = dp(5)
                bottomMargin = dp(5)
            })
            CoverLoader.load(cover, item.cover, thumbEdge = dp(240))
            row.addView(coverBox, LinearLayout.LayoutParams(dp(122), dp(69)).apply {
                rightMargin = dp(12)
            })

            val textCol = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
            textCol.addView(TextView(activity).apply {
                text = item.title
                textSize = 13.5f
                typeface = Ds.body(true)
                setTextColor(Ds.colors.text)
                maxLines = 2
                ellipsize = android.text.TextUtils.TruncateAt.END
                setLineSpacing(dp(2).toFloat(), 1f)
            })
            textCol.addView(TextView(activity).apply {
                text = buildString {
                    append(item.owner)
                    if (item.watchProgressSec > 0L && item.duration > 0) {
                        append(" · 看到 ").append(formatDuration(item.watchProgressSec.toInt()))
                    }
                }
                textSize = 11.5f
                typeface = Ds.body()
                setTextColor(Ds.colors.muted)
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                setPadding(0, dp(6), 0, 0)
            })
            row.addView(textCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

            row.setOnClickListener {
                VideoDetailActivity.open(
                    activity, item.bvid, item.aid, item.cid,
                    historyResumeMs(item.watchProgressSec, item.duration)
                )
            }
            row.setOnLongClickListener {
                showItemActions(item)
                true
            }
            return row
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density + 0.5f).toInt()
}
