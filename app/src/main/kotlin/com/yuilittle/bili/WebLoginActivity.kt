package com.yuilittle.bili

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

/**
 * 网页登录：在应用内打开 B 站官方登录页，登录完成后从 WebView 的 CookieManager
 * 读取 SESSDATA 等会话 cookie，写回 [BiliSessionStore]，与扫码登录共用同一份登录态。
 *
 * 相比扫码登录的好处：账号密码、短信、第三方授权等网页端支持的方式在这里都能用。
 */
class WebLoginActivity : Activity() {

    private lateinit var webView: WebView
    private lateinit var progressBar: View
    private lateinit var statusText: TextView
    private lateinit var modeChip: TextView

    private var desktopUa = false
    private var finished = false

    private val mainHandler = Handler(Looper.getMainLooper())

    private val cookieCheck = object : Runnable {
        override fun run() {
            if (finished || isFinishing || isDestroyed) return
            val cookie = currentCookie()
            if (hasSession(cookie)) {
                completeLogin(cookie)
                return
            }
            mainHandler.postDelayed(this, 900L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Theme.init(this)
        Ds.applySystemBars(this)
        PlayerSettingsStore.applyHomeOrientation(this)
        window.setBackgroundDrawable(ColorDrawable(Ds.colors.bg))

        setContentView(buildUi())
        applyWebSettings()
        webView.loadUrl(LOGIN_URL)
        mainHandler.postDelayed(cookieCheck, 1200L)
    }

    private fun buildUi(): View {
        val c = Ds.colors
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(c.bg)
        }

        // ── 顶栏：返回 + 标题 + 手机/桌面版切换 ──
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(6), dp(12), dp(6))
        }
        topBar.addView(Ds.backIcon(this, c.text) { finish() },
            LinearLayout.LayoutParams(dp(40), dp(40)))
        topBar.addView(TextView(this).apply {
            text = "网页登录"
            textSize = 16f
            typeface = Ds.display(bold = true)
            setTextColor(c.text)
            includeFontPadding = false
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
            leftMargin = dp(4)
        })

        modeChip = TextView(this).apply {
            text = "手机版"
            textSize = 11.5f
            typeface = Ds.body(true)
            gravity = Gravity.CENTER
            setTextColor(c.muted)
            background = Ds.pill(this@WebLoginActivity, c.surfaceRaised, c.line)
            setPadding(dp(12), dp(6), dp(12), dp(6))
            isClickable = true
            isFocusable = true
            Ds.bindPressFeedback(this, 0.95f)
            setOnClickListener {
                desktopUa = !desktopUa
                modeChip.text = if (desktopUa) "桌面版" else "手机版"
                applyWebSettings()
                webView.loadUrl(LOGIN_URL)
                statusText.text = "已切换到${if (desktopUa) "桌面版" else "手机版"}登录页"
            }
        }
        topBar.addView(modeChip, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        root.addView(topBar, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        // ── 说明条：明确告知会自动同步，不需要手动复制 cookie ──
        statusText = TextView(this).apply {
            text = "在下面完成登录后会自动同步，无需手动复制 Cookie"
            textSize = 11.5f
            setTextColor(c.muted)
            includeFontPadding = false
            setBackgroundColor(c.surfaceRaised)
            setPadding(dp(14), dp(8), dp(14), dp(8))
        }
        root.addView(statusText, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        progressBar = View(this).apply {
            setBackgroundColor(c.accent)
            visibility = View.GONE
        }
        root.addView(progressBar, LinearLayout.LayoutParams(0, dp(2)))

        // ── WebView ──
        val host = FrameLayout(this)
        webView = WebView(this).apply {
            setBackgroundColor(c.bg)
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(
                    view: WebView,
                    request: WebResourceRequest
                ): Boolean {
                    val scheme = request.url.scheme?.lowercase().orEmpty()
                    // 只放行 http/https，其余（intent/file/javascript 等）一律拦截
                    return scheme != "http" && scheme != "https"
                }

                override fun onPageFinished(view: WebView, url: String?) {
                    super.onPageFinished(view, url)
                    progressBar.visibility = View.GONE
                    // 登录跳转结束立刻查一次，减少等待感
                    mainHandler.postDelayed({
                        if (finished) return@postDelayed
                        val cookie = currentCookie()
                        if (hasSession(cookie)) completeLogin(cookie)
                    }, 350L)
                }

                override fun onReceivedError(
                    view: WebView,
                    request: WebResourceRequest,
                    error: android.webkit.WebResourceError
                ) {
                    if (request.isForMainFrame) {
                        progressBar.visibility = View.GONE
                    }
                }
            }
            webChromeClient = object : WebChromeClient() {
                override fun onProgressChanged(view: WebView, newProgress: Int) {
                    if (newProgress >= 100) {
                        progressBar.visibility = View.GONE
                    } else {
                        progressBar.visibility = View.VISIBLE
                        val total = root.width.coerceAtLeast(1)
                        progressBar.layoutParams = LinearLayout.LayoutParams(
                            (total * newProgress / 100).coerceAtLeast(0), dp(2))
                    }
                }
            }
        }
        host.addView(webView, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        root.addView(host, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        return root
    }

    private fun applyWebSettings() {
        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            loadWithOverviewMode = true
            useWideViewPort = true
            setSupportZoom(true)
            builtInZoomControls = true
            displayZoomControls = false
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            allowFileAccess = false
            allowContentAccess = false
            @Suppress("DEPRECATION")
            allowFileAccessFromFileURLs = false
            @Suppress("DEPRECATION")
            allowUniversalAccessFromFileURLs = false
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) safeBrowsingEnabled = true
            userAgentString = if (desktopUa) DESKTOP_UA else MOBILE_UA
        }
        // 登录依赖第三方 cookie（passport → www 的跳转），必须显式打开
        runCatching {
            val manager = CookieManager.getInstance()
            manager.setAcceptCookie(true)
            manager.setAcceptThirdPartyCookies(webView, true)
        }
    }

    /** 读取 www.bilibili.com 下可见的会话 cookie（SESSDATA 为 Domain=.bilibili.com）。 */
    private fun currentCookie(): String = runCatching {
        CookieManager.getInstance().getCookie(COOKIE_URL).orEmpty()
    }.getOrDefault("")

    private fun hasSession(rawCookie: String): Boolean = rawCookie.split(';').any { part ->
        val trimmed = part.trim()
        trimmed.startsWith("SESSDATA=") && trimmed.substringAfter('=', "").isNotBlank()
    }

    private fun completeLogin(cookie: String) {
        if (finished) return
        finished = true
        mainHandler.removeCallbacks(cookieCheck)
        statusText.text = "登录成功，正在同步账号信息…"
        // 确认 URL 域下的 cookie 已落盘，避免 WebView 尚未 flush 导致漏字段
        runCatching { CookieManager.getInstance().flush() }
        val ok = BiliSessionStore.saveCookie(this, cookie)
        if (ok) {
            Toast.makeText(this, "登录成功，已同步到 YuiBiliX", Toast.LENGTH_SHORT).show()
            setResult(RESULT_OK)
            finish()
        } else {
            finished = false
            statusText.text = "登录态读取失败，请重试或改用扫码登录"
        }
    }

    override fun onDestroy() {
        mainHandler.removeCallbacksAndMessages(null)
        if (::webView.isInitialized) {
            (webView.parent as? ViewGroup)?.removeView(webView)
            webView.stopLoading()
            webView.webChromeClient = null
            webView.webViewClient = WebViewClient()
            webView.removeAllViews()
            webView.destroy()
        }
        super.onDestroy()
    }

    @Suppress("DEPRECATION")
    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (::webView.isInitialized && webView.canGoBack()) webView.goBack() else finish()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density + 0.5f).toInt()

    companion object {
        private const val LOGIN_URL = "https://passport.bilibili.com/login"
        private const val COOKIE_URL = "https://www.bilibili.com"

        private const val MOBILE_UA =
            "Mozilla/5.0 (Linux; Android 12) AppleWebKit/537.36 (KHTML, like Gecko) " +
                "Chrome/120.0 Mobile Safari/537.36"

        private const val DESKTOP_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/125.0.0.0 Safari/537.36"

        fun open(context: Context) {
            context.startActivity(android.content.Intent(context, WebLoginActivity::class.java))
        }
    }
}
