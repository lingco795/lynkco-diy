package com.lynkco.diy.data

import android.content.Context
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.Collections
import java.util.concurrent.TimeUnit

/**
 * 高德公开栅格瓦片（无需 Key，GCJ-02 坐标系）：
 * - `scl=2&style=7`：矢量底图（含路网、**不含注记**），卡片上不会出现任何地点名/POI 名称
 * - 内存 LruCache + 磁盘缓存（cacheDir/tiles/no-label/z/x_y.png），车辆不常移动时第二次秒开
 * - 失败记录到 failed，避免对同一瓦片反复重试
 * 仅个人自用，界面需标注「© 高德地图」。
 */
object AmapTiles {
    private val client = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .build()
    private val mem = LruCache<String, ImageBitmap>(64)
    private val failed: MutableSet<String> = Collections.synchronizedSet(mutableSetOf())

    // 带 no-label 前缀：与旧的含注记瓦片缓存隔离，避免命中旧缓存后仍显示地点名
    fun key(z: Int, x: Int, y: Int): String = "no-label/$z/$x/$y"

    suspend fun load(ctx: Context, z: Int, x: Int, y: Int): ImageBitmap? = withContext(Dispatchers.IO) {
        val k = key(z, x, y)
        mem.get(k)?.let { return@withContext it }
        if (k in failed) return@withContext null
        val dir = File(ctx.cacheDir, "tiles/no-label/$z")
        if (!dir.exists() && !dir.mkdirs()) return@withContext null
        val file = File(dir, "${x}_$y.png")

        val cached = if (file.exists() && file.length() > 200) {
            runCatching { file.readBytes() }.getOrNull()
        } else null
        val bytes: ByteArray = cached ?: runCatching {
            val sub = 1 + ((x + y) and 3)
            val url = "https://wprd0$sub.is.autonavi.com/appmaptile?x=$x&y=$y&z=$z&lang=zh_cn&size=1&scl=2&style=7"
            val req = Request.Builder().url(url).header("User-Agent", "LynkCoDIY/0.5 (Android)").build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("HTTP ${resp.code}")
                val b = resp.body?.bytes() ?: error("empty body")
                if (b.size < 200) error("tile too small: ${b.size}")
                runCatching { file.writeBytes(b) }
                b
            }
        }.getOrElse {
            failed.add(k)
            return@withContext null
        }

        val bmp = runCatching {
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
        }.getOrNull()
        if (bmp == null) {
            failed.add(k)
            return@withContext null
        }
        mem.put(k, bmp)
        bmp
    }
}
