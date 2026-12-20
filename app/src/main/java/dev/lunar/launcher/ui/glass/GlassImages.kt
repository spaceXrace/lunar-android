package dev.lunar.launcher.ui.glass

import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import dev.lunar.launcher.ui.motion.smoothstep
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt

internal data class ShadowBitmap(val image: ImageBitmap, val padPx: Int)

/** Cached pre-rendered light textures used by the glass and tile lighting layers. */
internal object GlassImages {
    private val lock = Any()
    private var spotlight: ImageBitmap? = null
    private var coolSpotlight: ImageBitmap? = null
    private val shines = object : LinkedHashMap<Long, ImageBitmap>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, ImageBitmap>?): Boolean =
            size > 8
    }

    private data class ShadowKey(
        val wQuarters: Int,
        val hQuarters: Int,
        val cornerHalves: Int,
        val blurHalves: Int,
    )

    private val shadowCache = object : LinkedHashMap<ShadowKey, ShadowBitmap>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<ShadowKey, ShadowBitmap>?): Boolean =
            size > 32
    }

    /** Soft cursor spotlight matching the tile shader's spot + core falloff. */
    fun spotlight(): ImageBitmap {
        synchronized(lock) {
            spotlight?.let { return it }
            return buildSpotlight(
                red = 255,
                green = 252,
                blue = 247,
                wideWeight = 0.36f,
                coreWeight = 0.14f,
                peakAlpha = 0.42f,
            ).also { spotlight = it }
        }
    }

    /** Cool pearl-blue spotlight matching Lunar 3.3's `HOVER_GLOW_FRAGMENT`. */
    fun coolSpotlight(): ImageBitmap {
        synchronized(lock) {
            coolSpotlight?.let { return it }
            return buildSpotlight(
                red = 212,
                green = 236,
                blue = 255,
                wideWeight = 0.48f,
                coreWeight = 0.19f,
                peakAlpha = 0.56f,
            ).also { coolSpotlight = it }
        }
    }

    private fun buildSpotlight(
        red: Int,
        green: Int,
        blue: Int,
        wideWeight: Float,
        coreWeight: Float,
        peakAlpha: Float,
    ): ImageBitmap {
        val size = 128
        val pixels = IntArray(size * size)
        val cx = (size - 1) * 0.5f
        val cy = (size - 1) * 0.5f
        for (y in 0 until size) {
            for (x in 0 until size) {
                val dx = (x - cx) / cx
                val dy = (y - cy) / cy
                val r2 = dx * dx + dy * dy
                if (r2 >= 1f) continue
                val alpha = (wideWeight * exp(-(r2 * 2.4f).toDouble()).toFloat() +
                    coreWeight * exp(-(r2 * 14f).toDouble()).toFloat())
                    .times((1f - r2).coerceAtLeast(0f).pow(0.35f))
                    .coerceIn(0f, peakAlpha)
                val a = (alpha * 255f + 0.5f).toInt()
                if (a <= 0) continue
                // Bitmap.setPixels expects straight (non-premultiplied) ARGB colors.
                pixels[y * size + x] = (a shl 24) or (red shl 16) or (green shl 8) or blue
            }
        }
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        bitmap.setPixels(pixels, 0, size, 0, 0, size, size)
        return bitmap.asImageBitmap()
    }

    /**
     * Exact Lunar `SHINE_FRAGMENT` rendered once per pixel size:
     * crisp 2 px top lip + soft 14 dp downward glow with triangular horizontal falloff.
     */
    fun shine(widthPx: Int, heightPx: Int): ImageBitmap {
        val w = max(widthPx, 1)
        val h = max(heightPx, 1)
        val key = (w.toLong() shl 32) or h.toLong()
        synchronized(lock) {
            shines[key]?.let { return it }
            val pixels = IntArray(w * h)
            val designH = 28f
            for (y in 0 until h) {
                val ry = (y + 0.5f) / h * designH
                val lip = 1f - smoothstep(0.5f, 2.0f, ry)
                val down = max(0f, 1f - ry / designH)
                for (x in 0 until w) {
                    val fall = 1f - kotlin.math.abs(((x + 0.5f) / w * 2f - 1f))
                    val a = (fall * (0.9f * lip + 0.2f * fall * down)).coerceIn(0f, 1f)
                    val ai = (a * 255f + 0.5f).toInt()
                    if (ai <= 0) continue
                    // Bitmap.setPixels expects straight (non-premultiplied) ARGB colors.
                    pixels[y * w + x] = (ai shl 24) or (255 shl 16) or (255 shl 8) or 255
                }
            }
            val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            bitmap.setPixels(pixels, 0, w, 0, 0, w, h)
            return bitmap.asImageBitmap().also { shines[key] = it }
        }
    }

    /**
     * Silky real Gaussian shadow rendered once per quantized size at 0.5x scale and cached
     * in a small synchronized LRU. Zero banding and zero per-frame allocation.
     */
    internal fun softShadow(
        widthPx: Int,
        heightPx: Int,
        cornerRadiusPx: Float,
        blurRadiusPx: Float,
    ): ShadowBitmap {
        // Quantize first and use the exact same bucket values for both the cache key
        // and rendering so a hit always returns identical geometry.
        val wQuarters = (max(widthPx, 1) / 4).coerceAtLeast(1)
        val hQuarters = (max(heightPx, 1) / 4).coerceAtLeast(1)
        val cornerHalves = (max(cornerRadiusPx, 0f) / 2f).roundToInt()
        val blurHalves = (max(blurRadiusPx, 0f) / 2f).roundToInt()
        val key = ShadowKey(
            wQuarters = wQuarters,
            hQuarters = hQuarters,
            cornerHalves = cornerHalves,
            blurHalves = blurHalves,
        )
        val w = wQuarters * 4
        val h = hQuarters * 4
        val corner = (cornerHalves * 2).toFloat()
        val blur = (blurHalves * 2).toFloat()
        synchronized(lock) {
            shadowCache[key]?.let { return it }
            val pad = ceil(blur * 1.5f).toInt().coerceAtLeast(1)
            val scale = 0.5f
            val bitmapW = ((w + pad * 2) * scale).roundToInt().coerceAtLeast(1)
            val bitmapH = ((h + pad * 2) * scale).roundToInt().coerceAtLeast(1)
            val bitmap = Bitmap.createBitmap(bitmapW, bitmapH, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = android.graphics.Color.BLACK
                maskFilter = BlurMaskFilter(
                    (blur * 0.5f).coerceAtLeast(1f),
                    BlurMaskFilter.Blur.NORMAL,
                )
            }
            val left = pad * scale
            val top = pad * scale
            val right = (w + pad) * scale
            val bottom = (h + pad) * scale
            val radius = corner * scale
            canvas.drawRoundRect(RectF(left, top, right, bottom), radius, radius, paint)
            return ShadowBitmap(bitmap.asImageBitmap(), padPx = pad).also {
                shadowCache[key] = it
            }
        }
    }

    /**
     * Pre-renders the shared spotlight textures and the standard dock/drawer tile shadow
     * off the main thread so the first frame of the All Apps tray never stalls in drawWithCache.
     */
    fun preload(density: Float) {
        val safeDensity = if (density > 0f) density else 2f
        spotlight()
        coolSpotlight()
        val tileW = (124f * safeDensity).roundToInt()
        val tileH = (74.4f * safeDensity).roundToInt()
        val tileCorner = 17f * safeDensity
        val tileBlur = 14f * safeDensity
        softShadow(tileW, tileH, tileCorner, tileBlur)
        // Standard AppTile 5:3 medium height (76dp) used on Home dock/rows.
        softShadow((126f * safeDensity).roundToInt(), (76f * safeDensity).roundToInt(), tileCorner, tileBlur)
    }
}
