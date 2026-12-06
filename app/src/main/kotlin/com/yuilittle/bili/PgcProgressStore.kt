package com.yuilittle.bili

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * 番剧 / 影视的本机续播记录：某季上次看到第几集、看到第几秒。
 *
 * 之前从「我的追番 / 我的追剧」或分区点进详情页时，永远从第一集开始，
 * 与官方客户端「继续观看」的行为不一致。这个存储用来记住每季的进度，
 * 进入详情页时直接定位到上次的分集与位置；服务端进度（若接口返回）优先级更高。
 */
internal object PgcProgressStore {

    private const val PREFS = "yuibili_pgc_progress"
    private const val KEY = "items"
    private const val MAX = 80

    data class Record(
        val seasonId: Long,
        val epId: Long,
        val positionMs: Long,
        val durationMs: Long,
        val updatedAt: Long
    )

    fun save(context: Context, seasonId: Long, epId: Long, positionMs: Long, durationMs: Long) {
        if (seasonId <= 0L || epId <= 0L) return
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val array = runCatching { JSONArray(prefs.getString(KEY, "[]").orEmpty()) }.getOrElse { JSONArray() }
        val kept = JSONArray()
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            if (obj.optLong("seasonId") == seasonId) continue
            kept.put(obj)
        }
        val head = JSONArray().put(JSONObject().apply {
            put("seasonId", seasonId)
            put("epId", epId)
            put("positionMs", positionMs.coerceAtLeast(0L))
            put("durationMs", durationMs.coerceAtLeast(0L))
            put("updatedAt", System.currentTimeMillis())
        })
        for (i in 0 until minOf(kept.length(), MAX - 1)) head.put(kept.get(i))
        prefs.edit().putString(KEY, head.toString()).apply()
    }

    fun find(context: Context, seasonId: Long): Record? {
        if (seasonId <= 0L) return null
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val array = runCatching { JSONArray(prefs.getString(KEY, "[]").orEmpty()) }.getOrElse { return null }
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            if (obj.optLong("seasonId") != seasonId) continue
            val epId = obj.optLong("epId")
            if (epId <= 0L) return null
            return Record(
                seasonId = seasonId,
                epId = epId,
                positionMs = obj.optLong("positionMs").coerceAtLeast(0L),
                durationMs = obj.optLong("durationMs").coerceAtLeast(0L),
                updatedAt = obj.optLong("updatedAt").coerceAtLeast(0L)
            )
        }
        return null
    }
}
