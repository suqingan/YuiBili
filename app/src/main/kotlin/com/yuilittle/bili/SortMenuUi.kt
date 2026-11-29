package com.yuilittle.bili

import android.app.Activity
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.TextView

/**
 * 分区列表页顶部的排序切换器。
 *
 * 形态：一颗显示「当前排序 ▾」的胶囊，放在「刷新」左侧；点一下在正下方展开选单，
 * 选完立即回调并收起。选单宽度固定，右边缘与胶囊对齐，靠近屏幕右侧也不会被裁掉。
 */
internal class SortMenuUi(
    private val activity: Activity,
    labels: List<String>,
    initialIndex: Int,
    private val onSelect: (Int) -> Unit
) {

    private val items = labels.toList()
    private var selected = initialIndex.coerceIn(0, (items.size - 1).coerceAtLeast(0))
    private var popup: PopupWindow? = null

    private val c = Ds.colors

    val view: TextView = TextView(activity).apply {
        text = label()
        textSize = 12.5f
        typeface = Ds.body(true)
        setTextColor(c.text)
        gravity = Gravity.CENTER
        background = Ds.pill(activity, c.surfaceRaised, c.lineSoft, Ds.hairline(activity))
        setPadding(activity.dp(11), activity.dp(6), activity.dp(9), activity.dp(6))
        isClickable = true
        Ds.bindPressFeedback(this, 0.94f)
        setOnClickListener { toggle() }
    }

    private fun label(): String = (items.getOrNull(selected) ?: "排序") + " ▾"

    fun currentIndex(): Int = selected

    private fun toggle() {
        if (popup?.isShowing == true) {
            popup?.dismiss()
            popup = null
            return
        }
        if (items.isEmpty()) return

        val panel = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = Ds.card(
                activity, c.surfaceRaised, c.lineSoft, Ds.Radius.card, Ds.hairline(activity)
            )
            setPadding(activity.dp(6), activity.dp(6), activity.dp(6), activity.dp(6))
        }
        items.forEachIndexed { index, title ->
            val isCurrent = index == selected
            panel.addView(TextView(activity).apply {
                text = title
                textSize = 13.5f
                typeface = Ds.body(isCurrent)
                setTextColor(if (isCurrent) c.accent else c.text)
                gravity = Gravity.CENTER_VERTICAL
                includeFontPadding = false
                setPadding(activity.dp(12), activity.dp(9), activity.dp(12), activity.dp(9))
                background = if (isCurrent) Ds.pill(activity, c.accentSoft, null, 0) else null
                isClickable = true
                Ds.bindPressFeedback(this, 0.96f)
                setOnClickListener {
                    popup?.dismiss()
                    popup = null
                    if (index != selected) {
                        selected = index
                        view.text = label()
                        onSelect(index)
                    }
                }
            }, LinearLayout.LayoutParams(activity.dp(132), LinearLayout.LayoutParams.WRAP_CONTENT))
        }

        val width = activity.dp(144)
        val pop = PopupWindow(panel, width, LinearLayout.LayoutParams.WRAP_CONTENT, true).apply {
            isOutsideTouchable = true
            isFocusable = true
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            elevation = activity.dp(10).toFloat()
        }
        pop.setOnDismissListener { if (popup === pop) popup = null }
        popup = pop
        // 右边缘对齐胶囊右边缘：胶囊贴近右边时选单向左展开。
        pop.showAsDropDown(view, view.width - width, activity.dp(6))
        panel.alpha = 0f
        panel.translationY = -activity.dp(5).toFloat()
        panel.animate().alpha(1f).translationY(0f).setDuration(140L).start()
    }

    fun dismiss() {
        popup?.dismiss()
        popup = null
    }
}
