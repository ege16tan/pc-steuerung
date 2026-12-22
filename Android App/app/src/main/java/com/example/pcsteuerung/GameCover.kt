package com.example.pcsteuerung

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL

/** Zielbreite beim Dekodieren: 600x900-Cover landen als 300x450 im Speicher. */
private const val COVER_MAX_WIDTH = 300

/**
 * Kleiner In-Memory-Bildcache fuer Cover und Kopfbilder. Bewusst kein
 * zusaetzliches Image-Loading-Paket: [BitmapFactory] + [LruCache] reichen.
 */
object GameImageCache {
    private val cache = object : LruCache<String, Bitmap>(16 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    fun peek(url: String): Bitmap? = cache.get(url)

    /** Erste URL, die ein Bild liefert, gewinnt (z. B. Cover, sonst Header). */
    suspend fun load(urls: List<String>): Bitmap? {
        for (url in urls) {
            if (url.isBlank()) continue
            cache.get(url)?.let { return it }
            val bitmap = withContext(Dispatchers.IO) { fetch(url) } ?: continue
            cache.put(url, bitmap)
            return bitmap
        }
        return null
    }

    private fun fetch(url: String): Bitmap? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 8000
                readTimeout = 10000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android) PCSteuerung")
            }
            if (conn.responseCode !in 200..299) return null
            val bytes = conn.inputStream.use { it.readBytes() }
            decode(bytes)
        } catch (_: Exception) {
            null
        } finally {
            conn?.disconnect()
        }
    }

    private fun decode(bytes: ByteArray): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        var sample = 1
        while (bounds.outWidth > 0 && bounds.outWidth / (sample * 2) >= COVER_MAX_WIDTH) sample *= 2
        val options = BitmapFactory.Options().apply { inSampleSize = sample }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
    }
}

/**
 * Zeigt das erste ladbare Bild aus [urls]; bis dahin (oder ohne Treffer) den
 * [placeholder]. Die URLs werden ueber den Speicher-Cache wiederverwendet.
 */
@Composable
fun GameCoverImage(
    urls: List<String>,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Crop,
    placeholder: @Composable () -> Unit = {},
) {
    var bitmap by remember(urls) {
        mutableStateOf(urls.firstNotNullOfOrNull { GameImageCache.peek(it) })
    }
    LaunchedEffect(urls) {
        if (bitmap == null && urls.isNotEmpty()) bitmap = GameImageCache.load(urls)
    }
    val current = bitmap
    if (current != null) {
        Image(
            bitmap = current.asImageBitmap(),
            contentDescription = contentDescription,
            modifier = modifier,
            contentScale = contentScale,
        )
    } else {
        Box(modifier = modifier, contentAlignment = Alignment.Center) { placeholder() }
    }
}
