package com.yuilittle.bili

import android.content.Context
import android.os.Handler
import android.os.Looper
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * CDN 线路测速：取一个公开热门视频作为样本，按各候选节点请求同一段媒体数据，
 * 计算实际下载速度（MB/s），供设置页「CDN 设置」展示并辅助选择。
 */
internal object CdnSpeedTest {
    private const val SAMPLE_BYTES = 1L * 1024 * 1024
    private const val MAX_TEST_MILLIS = 4500L
    private const val MIN_VALID_BYTES = 64L * 1024L

    private val main = Handler(Looper.getMainLooper())
    private val lock = Any()

    @Volatile
    private var running = false

    fun isRunning(): Boolean = running

    /**
     * 依次测量全部线路；结果逐条通过 [onSpeed] 回到主线程，全部完成后回调 [onDone]（null 表示成功）。
     */
    fun measureAll(
        context: Context,
        onSpeed: (CdnPrefs.Mode, Float) -> Unit,
        onDone: (String?) -> Unit
    ) {
        synchronized(lock) {
            if (running) return
            running = true
        }
        val app = context.applicationContext
        CdnPrefs.clearSpeeds(app)
        Thread({
            var error: String? = null
            try {
                val sample = fetchSample()
                if (sample == null) {
                    error = "无法获取测速样本，请检查网络后重试"
                } else {
                    val (base, backups) = sample
                    for (mode in CdnPrefs.Mode.entries) {
                        val url = CdnPrefs.buildTestUrl(mode, base, backups) ?: continue
                        val speed = measureOne(url)
                        if (speed != null && speed > 0f) {
                            CdnPrefs.saveSpeed(app, mode, speed)
                            main.post { onSpeed(mode, speed) }
                        }
                    }
                }
            } catch (t: Throwable) {
                error = t.message?.takeIf { it.isNotBlank() } ?: "测速失败，请稍后重试"
            } finally {
                running = false
                main.post { onDone(error) }
            }
        }, "YuiBiliCdnSpeedTest").start()
    }

    /** 取热门榜第一个视频的无水印原始取流地址（强制按接口返回的原始 host 解析）。 */
    private fun fetchSample(): Pair<String, List<String>>? {
        var bvid = ""
        var cid = 0L
        try {
            val request = BiliHttp.request("https://api.bilibili.com/x/web-interface/popular?ps=1&pn=1").build()
            BiliHttp.client.newCall(request).execute().use { response ->
                val root = BiliHttp.json(response)
                val item = root.optJSONObject("data")?.optJSONArray("list")?.optJSONObject(0)
                if (item != null) {
                    bvid = item.optString("bvid")
                    cid = item.optLong("cid", 0L)
                }
            }
        } catch (_: Exception) {
            return null
        }
        if (bvid.isBlank() || cid <= 0L) return null

        val latch = CountDownLatch(1)
        var stream: BiliPlayUrl.DashStream? = null
        CdnPrefs.bypassSelection = true
        try {
            BiliPlayUrl.fetchPlayUrlDetailed(
                bvid = bvid,
                cid = cid,
                targetQuality = BiliPlayUrl.QUALITY_480,
                allowProgressiveFallback = false,
                forDownload = false,
                bypassCache = true
            ) { result, _, _ ->
                stream = result
                latch.countDown()
            }
            latch.await(15, TimeUnit.SECONDS)
        } catch (_: Exception) {
            return null
        } finally {
            CdnPrefs.bypassSelection = false
        }
        val track = stream?.videoTracks?.maxByOrNull { it.bandwidth }
            ?: stream?.durlSegments?.firstOrNull()?.let {
                val urls = it.urls
                if (urls.isNotEmpty()) BiliPlayUrl.DashVideoTrack(
                    id = 0, url = urls.first(), backups = urls.drop(1), bandwidth = 0,
                    mimeType = "video/mp4", codecs = "", width = 0, height = 0,
                    frameRate = "", initializationRange = null, indexRange = null
                ) else null
            }
            ?: return null
        return track.url to track.backups
    }

    /** 对单个地址做一次限速采样，返回 MB/s；失败返回 null。 */
    private fun measureOne(url: String): Float? {
        val parsed = url.toHttpUrlOrNull() ?: return null
        return try {
            val headers = MediaTransportPolicy.buildCdnHeaders(
                parsed, BiliPlayUrl.cdnCookieHeader(), "bytes=0-${SAMPLE_BYTES - 1}"
            )
            val builder = Request.Builder().url(parsed).get()
            headers.forEach { (name, value) -> builder.header(name, value) }
            val client = BiliHttp.mediaClient.newBuilder()
                .connectTimeout(4, TimeUnit.SECONDS)
                .readTimeout(5, TimeUnit.SECONDS)
                .callTimeout(9, TimeUnit.SECONDS)
                .build()
            val startNs = System.nanoTime()
            client.newCall(builder.build()).execute().use { response ->
                if (!response.isSuccessful) return null
                val body = response.body ?: return null
                val input = body.byteStream()
                val buffer = ByteArray(16 * 1024)
                var total = 0L
                while (total < SAMPLE_BYTES) {
                    val read = input.read(buffer)
                    if (read <= 0) break
                    total += read
                    if ((System.nanoTime() - startNs) / 1_000_000L > MAX_TEST_MILLIS) break
                }
                val elapsedMs = (System.nanoTime() - startNs) / 1_000_000.0
                if (total < MIN_VALID_BYTES || elapsedMs <= 0.0) return null
                (total / 1048576.0 / (elapsedMs / 1000.0)).toFloat()
            }
        } catch (_: Exception) {
            null
        }
    }
}
