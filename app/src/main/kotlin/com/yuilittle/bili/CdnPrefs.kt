package com.yuilittle.bili

import android.content.Context
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * CDN 线路偏好：允许在设置里自选 B 站视频 CDN 节点，并保存各线路的测速结果。
 *
 * - 默认（自动）：完全使用接口返回的候选顺序，不做任何改写；
 * - 基础URL / 备用URL：沿用接口给的主域名 / 第一个备用域名；
 * - 具体线路（ali / alib / cos / hw ...）：把媒体地址的域名替换为对应 upos 节点。
 * 只改写地址的 host，路径与签名参数保持不变。
 */
internal object CdnPrefs {
    enum class Mode(val key: String, val label: String, val host: String?) {
        AUTO("auto", "默认（自动选择）", null),
        BASE("base", "基础URL", "@base"),
        BACKUP("backup", "备用URL", "@backup"),
        ALI("ali", "ali（阿里云）", "upos-sz-mirrorali.bilivideo.com"),
        ALIB("alib", "alib（阿里云）", "upos-sz-mirroralib.bilivideo.com"),
        ALIO1("alio1", "alio1（阿里云）", "upos-sz-mirroralio1.bilivideo.com"),
        COS("cos", "cos（腾讯云）", "upos-sz-mirrorcos.bilivideo.com"),
        COSB("cosb", "cosb（腾讯云）", "upos-sz-mirrorcosb.bilivideo.com"),
        COSO1("coso1", "coso1（腾讯云）", "upos-sz-mirrorcoso1.bilivideo.com"),
        HW("hw", "hw（华为云，融合CDN）", "upos-sz-mirrorhw.bilivideo.com");

        companion object {
            fun fromKey(raw: String?): Mode = entries.firstOrNull { it.key == raw } ?: AUTO
        }
    }

    private const val PREFS = "yuibili_cdn"
    private const val KEY_MODE = "mode"

    /** 测速时强制按接口原始地址解析，避免被当前已选线路干扰。 */
    @Volatile
    var bypassSelection: Boolean = false

    private fun prefs(context: Context? = null) =
        (context ?: AppCtx.ctx)?.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun mode(context: Context? = null): Mode {
        val raw = prefs(context)?.getString(KEY_MODE, null) ?: return Mode.AUTO
        return Mode.fromKey(raw)
    }

    /** 解析取流时实际生效的线路（测速期间强制自动）。 */
    fun current(): Mode = if (bypassSelection) Mode.AUTO else mode()

    fun setMode(context: Context, mode: Mode) {
        prefs(context)?.edit()?.putString(KEY_MODE, mode.key)?.apply()
    }

    fun speed(context: Context, mode: Mode): Float =
        prefs(context)?.getFloat("speed_${mode.key}", -1f) ?: -1f

    fun saveSpeed(context: Context, mode: Mode, mbps: Float) {
        prefs(context)?.edit()
            ?.putFloat("speed_${mode.key}", mbps)
            ?.putLong("speed_at_${mode.key}", System.currentTimeMillis())
            ?.apply()
    }

    fun clearSpeeds(context: Context) {
        val p = prefs(context) ?: return
        val editor = p.edit()
        Mode.entries.forEach { editor.remove("speed_${it.key}").remove("speed_at_${it.key}") }
        editor.apply()
    }

    /** 对一组媒体候选地址按当前线路改写（首地址 + 备用地址）。 */
    fun rewritePair(
        baseUrl: String,
        backups: List<String>,
        mode: Mode = current()
    ): Pair<String, List<String>> {
        if (mode == Mode.AUTO) return baseUrl to backups
        val baseHost = mediaHost(baseUrl)
        val backupHost = backups.firstNotNullOfOrNull { mediaHost(it) }
        val targetHost = when (mode) {
            Mode.BASE -> baseHost
            Mode.BACKUP -> backupHost ?: baseHost
            else -> mode.host
        } ?: return baseUrl to backups
        val first = rewriteHost(baseUrl, targetHost)
        val rest = ArrayList<String>(backups.size)
        for (backup in backups) {
            val rewritten = rewriteHost(backup, targetHost)
            if (rewritten != first && rewritten !in rest) rest += rewritten
        }
        return first to rest
    }

    /** 按指定线路计算测速用的请求地址。 */
    fun buildTestUrl(mode: Mode, baseUrl: String, backups: List<String>): String? {
        if (mode == Mode.AUTO) return baseUrl
        val baseHost = mediaHost(baseUrl)
        val backupHost = backups.firstNotNullOfOrNull { mediaHost(it) }
        val targetHost = when (mode) {
            Mode.BASE -> baseHost
            Mode.BACKUP -> backupHost ?: baseHost
            else -> mode.host
        } ?: return null
        return rewriteHost(baseUrl, targetHost)
    }

    private fun rewriteHost(url: String, host: String): String {
        val parsed = url.toHttpUrlOrNull() ?: return url
        if (!isMediaHost(parsed.host)) return url
        if (parsed.host.equals(host, ignoreCase = true)) return url
        return parsed.newBuilder().host(host).build().toString()
    }

    private fun mediaHost(url: String): String? =
        url.toHttpUrlOrNull()?.host?.takeIf { isMediaHost(it) }

    private fun isMediaHost(host: String): Boolean {
        val h = host.trim().lowercase()
        return h.endsWith("bilivideo.com") ||
            h.endsWith("bilivideo.cn") ||
            h.endsWith("akamaized.net") ||
            h.endsWith("biliapi.net") ||
            h.endsWith("bilibili.com")
    }
}
