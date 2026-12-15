package com.yuilittle.bili

import android.app.Activity
import android.app.Application
import android.content.Context
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.TextView
import java.util.WeakHashMap

/** 进程级 Application Context 持有者，供不依赖界面 Context 的存储/解析逻辑读取配置。 */
internal object AppCtx {
    @Volatile
    var ctx: Context? = null
}

/**
 * 字体自适应：
 * 不同系统字体（厂商定制字体、用户更换的第三方字体）以及系统字体大小设置，
 * 会让字符的实际行高与默认字体不一致；此前大量文字控件使用固定高度 + 关闭字体留白，
 * 在非默认字体下字符会被裁掉一半。
 *
 * 这里做两件事：
 * 1. 统一打开 [TextView.includeFontPadding]，让控件按当前字体的真实度量留出上下空间；
 * 2. 把「固定高度」的文字控件改为 wrap_content + 原高度作为 minHeight：
 *    字体正常时外观不变，字体变大/行高变高时控件会跟着长高，而不是把文字截断。
 */
internal object FontAdapt {
    private val watched = WeakHashMap<View, Boolean>()

    fun attach(activity: Activity) {
        val decor = activity.window?.decorView ?: return
        if (watched.containsKey(decor)) return
        watched[decor] = true
        decor.viewTreeObserver.addOnGlobalLayoutListener(
            object : ViewTreeObserver.OnGlobalLayoutListener {
                override fun onGlobalLayout() {
                    adapt(decor)
                }
            }
        )
        adapt(decor)
    }

    fun adapt(root: View) {
        adaptNode(root)
    }

    private fun adaptNode(view: View) {
        if (view is TextView) {
            if (!view.includeFontPadding) view.includeFontPadding = true
            val lp = view.layoutParams
            if (lp != null && lp.height > 0 && lp.height != ViewGroup.LayoutParams.MATCH_PARENT && view.text.isNotEmpty()) {
                val fixed = lp.height
                lp.height = ViewGroup.LayoutParams.WRAP_CONTENT
                if (view.minHeight < fixed) view.minHeight = fixed
                view.layoutParams = lp
            }
        }
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) adaptNode(view.getChildAt(index))
        }
    }
}

class YuiBiliApp : Application() {
    override fun onCreate() {
        super.onCreate()
        AppCtx.ctx = this
        runCatching { BiliSessionStore.init(this) }
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {}
            override fun onActivityStarted(activity: Activity) {}
            override fun onActivityResumed(activity: Activity) {
                runCatching { FontAdapt.attach(activity) }
            }
            override fun onActivityPaused(activity: Activity) {}
            override fun onActivityStopped(activity: Activity) {}
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
            override fun onActivityDestroyed(activity: Activity) {}
        })
    }
}
