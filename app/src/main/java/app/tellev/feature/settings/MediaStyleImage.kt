package app.tellev.feature.settings

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

/**
 * Style thumbnail storage: the picked photo is decoded down-sampled, fitted inside
 * [MAX_EDGE] px and re-encoded as a JPEG data URL so it survives inside settings.json
 * without a sidecar file (the plugin keeps an ST upload path instead; tellev presets
 * are plain serializable state).
 */
internal object MediaStyleImage {
    /** Longest stored edge in px; style thumbnails are list-size previews, not assets. */
    const val MAX_EDGE = 512

    /** Reject picks that would still serialize beyond this after compression. */
    const val MAX_DATA_URL_CHARS = 400_000

    /** Down-scale to ≤[MAX_EDGE] and re-encode as a `data:image/jpeg;base64,…` URL, or null on failure/too large. */
    suspend fun decodeToDataUrl(context: Context, uri: Uri): String? = withContext(Dispatchers.IO) {
        runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null
            var sample = 1
            while (bounds.outWidth / (sample * 2) >= MAX_EDGE || bounds.outHeight / (sample * 2) >= MAX_EDGE) {
                sample *= 2
            }
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            val decoded = context.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, opts)
            } ?: return@runCatching null
            val scaled = fitInside(decoded, MAX_EDGE)
            val bytes = ByteArrayOutputStream().use { out ->
                scaled.compress(Bitmap.CompressFormat.JPEG, 80, out)
                out.toByteArray()
            }
            if (scaled !== decoded) decoded.recycle()
            val url = "data:image/jpeg;base64," + Base64.encodeToString(bytes, Base64.NO_WRAP)
            if (url.length > MAX_DATA_URL_CHARS) null else url
        }.getOrNull()
    }

    private fun fitInside(bitmap: Bitmap, maxEdge: Int): Bitmap {
        val longest = maxOf(bitmap.width, bitmap.height)
        if (longest <= maxEdge) return bitmap
        val scale = maxEdge.toFloat() / longest
        val out = Bitmap.createScaledBitmap(bitmap, (bitmap.width * scale).toInt().coerceAtLeast(1), (bitmap.height * scale).toInt().coerceAtLeast(1), true)
        bitmap.recycle()
        return out
    }
}
