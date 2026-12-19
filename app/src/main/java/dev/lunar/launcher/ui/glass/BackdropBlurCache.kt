package dev.lunar.launcher.ui.glass

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.Shader
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import dev.lunar.launcher.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.Locale

/** Cached bitmaps derived from one wallpaper, wrapped once as Compose [ImageBitmap]s. */
class BackdropSet(
    /** Crisp 1280x720 picture drawn behind the home screen. */
    val wallpaper: ImageBitmap,
    /** Subtly blurred, saturated and brightened copy for the liquid-glass controls. */
    val glass: ImageBitmap,
    /** Deeply blurred and darkened copy for lower-row scroll veils and modal overlays. */
    val veil: ImageBitmap,
    /** True when the wallpaper was rendered procedurally or fell back to an ambient plate. */
    val isAmbient: Boolean,
)

/**
 * Builds and caches wallpaper backdrops. Real blurs are produced once on small
 * 320x180 copies with a fast pure-Kotlin separable blur, then upscaled smoothly —
 * works on API 29/30 without RenderEffect or RenderScript.
 *
 * Bundled wallpapers are `default_0`..`default_4`; procedural dark gradients are
 * available as `ambient_dark`, `ambient_midnight`, and `ambient_ocean`.
 */
class BackdropBlurCache(
    context: Context,
    private val maxEntries: Int = 2,
) {
    private val appContext = context.applicationContext
    private val cache = LinkedHashMap<String, BackdropSet>()
    private val inFlight = HashMap<String, Deferred<BackdropSet>>()
    private val cacheLock = Any()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** Returns an already-generated entry without touching disk or blurring. */
    fun peek(wallpaperId: String): BackdropSet? {
        val key = normalizeId(wallpaperId)
        return synchronized(cacheLock) { cache[key] }
    }

    /**
     * Generates (or returns cached) backdrops strictly on [Dispatchers.Default].
     * Safe to call from composition via `produceState`.
     */
    suspend fun get(wallpaperId: String): BackdropSet {
        val key = normalizeId(wallpaperId)
        synchronized(cacheLock) { cache[key] }?.let { return it }
        val deferred = synchronized(cacheLock) {
            cache[key]?.let { return it }
            val existing = inFlight[key]
            if (existing != null && existing.isActive) {
                existing
            } else {
                val created = scope.async(Dispatchers.Default) {
                    val context = currentCoroutineContext()
                    val generated = generate(key)
                    context.ensureActive()
                    synchronized(cacheLock) {
                        if (context.isActive) {
                            cache[key] = generated
                            while (cache.size > maxEntries) {
                                val oldest = cache.keys.firstOrNull() ?: break
                                cache.remove(oldest)
                            }
                        }
                    }
                    if (!context.isActive) {
                        throw CancellationException("Backdrop generation cancelled")
                    }
                    generated
                }
                inFlight[key] = created
                created
            }
        }
        return try {
            deferred.await()
        } finally {
            synchronized(cacheLock) {
                if (inFlight[key] === deferred) inFlight.remove(key)
            }
        }
    }

    /** Warms a cached wallpaper off the main thread; never blocks the caller. */
    fun preload(wallpaperId: String) {
        scope.launch(Dispatchers.Default) {
            runCatching { get(wallpaperId) }
        }
    }

    fun clear() {
        val pending: List<Deferred<BackdropSet>>
        synchronized(cacheLock) {
            pending = inFlight.values.toList()
            inFlight.clear()
            cache.clear()
        }
        for (deferred in pending) {
            deferred.cancel()
        }
    }

    fun cleanup() {
        clear()
        scope.cancel()
    }

    private fun normalizeId(wallpaperId: String): String =
        wallpaperId.trim().lowercase(Locale.US).ifEmpty { AMBIENT_DARK }

    private suspend fun generate(wallpaperId: String): BackdropSet {
        val wallpaper = decodeWallpaper(wallpaperId)
        val width = wallpaper.width
        val height = wallpaper.height
        val isAmbient = wallpaperId == AMBIENT_DARK ||
            wallpaperId == AMBIENT_MIDNIGHT ||
            wallpaperId == AMBIENT_OCEAN ||
            wallpaperResId(wallpaperId) == 0

        var small: Bitmap? = null
        var glassSmall: Bitmap? = null
        var veilSmall: Bitmap? = null
        var glass: Bitmap? = null
        var veil: Bitmap? = null
        try {
            currentCoroutineContext().ensureActive()
            small = Bitmap.createScaledBitmap(wallpaper, BLUR_WIDTH, BLUR_HEIGHT, true)
            currentCoroutineContext().ensureActive()
            glassSmall = blurBitmap(small, GLASS_BLUR_RADIUS, GLASS_BLUR_PASSES)
            currentCoroutineContext().ensureActive()
            veilSmall = blurBitmap(small, VEIL_BLUR_RADIUS, VEIL_BLUR_PASSES)
            currentCoroutineContext().ensureActive()
            glass = upscaleWithMatrix(glassSmall, width, height, glassColorMatrix())
            currentCoroutineContext().ensureActive()
            veil = upscaleWithMatrix(veilSmall, width, height, veilColorMatrix())
            currentCoroutineContext().ensureActive()

            return BackdropSet(
                wallpaper = wallpaper.asImageBitmap(),
                glass = glass.asImageBitmap(),
                veil = veil.asImageBitmap(),
                isAmbient = isAmbient,
            )
        } catch (t: Throwable) {
            wallpaper.recycle()
            glass?.recycle()
            veil?.recycle()
            throw t
        } finally {
            if (small != null && small !== wallpaper) small.recycle()
            glassSmall?.recycle()
            veilSmall?.recycle()
        }
    }

    // -----------------------------------------------------------------------
    // Wallpaper decoding / procedural ambience
    // -----------------------------------------------------------------------

    private fun decodeWallpaper(wallpaperId: String): Bitmap {
        return when (wallpaperId) {
            AMBIENT_DARK, AMBIENT_MIDNIGHT, AMBIENT_OCEAN -> {
                renderAmbient(wallpaperId, WALLPAPER_WIDTH, WALLPAPER_HEIGHT)
            }

            else -> {
                val resId = wallpaperResId(wallpaperId)
                if (resId != 0) {
                    decodeResourceScaled(resId, WALLPAPER_WIDTH, WALLPAPER_HEIGHT)
                        ?: renderAmbient(AMBIENT_DARK, WALLPAPER_WIDTH, WALLPAPER_HEIGHT)
                } else {
                    renderAmbient(AMBIENT_DARK, WALLPAPER_WIDTH, WALLPAPER_HEIGHT)
                }
            }
        }
    }

    private fun wallpaperResId(wallpaperId: String): Int = when (wallpaperId) {
        "default_0", "default-0", "wallpaper_0" -> R.drawable.wallpaper_0
        "default_1", "default-1", "wallpaper_1" -> R.drawable.wallpaper_1
        "default_2", "default-2", "wallpaper_2" -> R.drawable.wallpaper_2
        "default_3", "default-3", "wallpaper_3" -> R.drawable.wallpaper_3
        "default_4", "default-4", "wallpaper_4" -> R.drawable.wallpaper_4
        else -> 0
    }

    private fun decodeResourceScaled(resId: Int, targetW: Int, targetH: Int): Bitmap? {
        // ImageDecoder scales during decode, avoiding a full 1920x1080 allocation.
        try {
            val source = ImageDecoder.createSource(appContext.resources, resId)
            return ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val srcW = info.size.width
                val srcH = info.size.height
                if (srcW > 0 && srcH > 0 && (srcW != targetW || srcH != targetH)) {
                    decoder.setTargetSize(targetW, targetH)
                }
            }
        } catch (_: Throwable) {
            // Fall through to BitmapFactory for unusual drawables.
        }

        return try {
            val res = appContext.resources
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeResource(res, resId, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            var sample = 1
            while (
                bounds.outWidth / (sample * 2) >= targetW &&
                bounds.outHeight / (sample * 2) >= targetH
            ) {
                sample *= 2
            }
            val opts = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
                inScaled = false
            }
            val decoded = BitmapFactory.decodeResource(res, resId, opts) ?: return null
            if (decoded.width == targetW && decoded.height == targetH) {
                decoded
            } else {
                val scaled = Bitmap.createScaledBitmap(decoded, targetW, targetH, true)
                if (scaled !== decoded) decoded.recycle()
                scaled
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun renderAmbient(id: String, width: Int, height: Int): Bitmap {
        val palette = ambientPalette(id)
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(palette.base)

        for (glow in palette.glows) {
            val radiusX = glow.rx * width
            val radiusY = glow.ry * height
            if (radiusX <= 0f || radiusY <= 0f) continue
            val shader = RadialGradient(
                0f,
                0f,
                radiusX,
                intArrayOf(
                    withAlpha(glow.rgb, glow.alpha),
                    withAlpha(glow.rgb, 0f),
                ),
                floatArrayOf(0f, 0.7f),
                Shader.TileMode.CLAMP,
            )
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                this.shader = shader
            }
            canvas.save()
            canvas.translate(glow.cx * width, glow.cy * height)
            canvas.scale(1f, radiusY / radiusX)
            canvas.drawCircle(0f, 0f, radiusX, paint)
            canvas.restore()
        }
        return bitmap
    }

    private fun ambientPalette(id: String): AmbientPalette = when (id) {
        AMBIENT_MIDNIGHT -> AmbientPalette(
            base = 0xFF070B16.toInt(),
            glows = listOf(
                AmbientGlow(0.15f, 0.15f, 0.58f, 0.56f, 0x3456E6, 0.48f),
                AmbientGlow(0.82f, 0.26f, 0.52f, 0.58f, 0x8040E0, 0.40f),
                AmbientGlow(0.50f, 1.02f, 0.72f, 0.52f, 0x166EA8, 0.30f),
            ),
        )

        AMBIENT_OCEAN -> AmbientPalette(
            base = 0xFF05121A.toInt(),
            glows = listOf(
                AmbientGlow(0.20f, 0.16f, 0.60f, 0.58f, 0x188CDC, 0.46f),
                AmbientGlow(0.86f, 0.28f, 0.54f, 0.58f, 0x14B2B4, 0.36f),
                AmbientGlow(0.52f, 1.02f, 0.72f, 0.50f, 0x2054B4, 0.32f),
            ),
        )

        // ambient_dark matches Lunar's #0A0F1E blue / purple / teal glow.
        else -> AmbientPalette(
            base = 0xFF0A0F1E.toInt(),
            glows = listOf(
                AmbientGlow(0.18f, 0.18f, 0.60f, 0.55f, 0x4678FF, 0.45f),
                AmbientGlow(0.85f, 0.30f, 0.55f, 0.60f, 0xAA50E6, 0.38f),
                AmbientGlow(0.55f, 1.00f, 0.70f, 0.50f, 0x1EAABE, 0.34f),
            ),
        )
    }

    private fun withAlpha(rgb: Int, alpha: Float): Int {
        val a = (alpha.coerceIn(0f, 1f) * 255f + 0.5f).toInt()
        return (a shl 24) or (rgb and 0x00FFFFFF)
    }

    // -----------------------------------------------------------------------
    // Fast pure-Kotlin blur (separable box blur, 2 passes on 320x180)
    // -----------------------------------------------------------------------

    private fun blurBitmap(source: Bitmap, radius: Int, passes: Int): Bitmap {
        val width = source.width
        val height = source.height
        val pixels = IntArray(width * height)
        source.getPixels(pixels, 0, width, 0, 0, width, height)

        val r = IntArray(pixels.size)
        val g = IntArray(pixels.size)
        val b = IntArray(pixels.size)
        for (i in pixels.indices) {
            val p = pixels[i]
            r[i] = (p shr 16) and 0xFF
            g[i] = (p shr 8) and 0xFF
            b[i] = p and 0xFF
        }

        val temp = IntArray(pixels.size)
        repeat(passes.coerceAtLeast(1)) {
            boxBlurHorizontal(r, temp, width, height, radius)
            boxBlurVertical(temp, r, width, height, radius)
            boxBlurHorizontal(g, temp, width, height, radius)
            boxBlurVertical(temp, g, width, height, radius)
            boxBlurHorizontal(b, temp, width, height, radius)
            boxBlurVertical(temp, b, width, height, radius)
        }

        val outPixels = IntArray(pixels.size)
        for (i in pixels.indices) {
            outPixels[i] = (0xFF shl 24) or (r[i] shl 16) or (g[i] shl 8) or b[i]
        }
        val out = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        out.setPixels(outPixels, 0, width, 0, 0, width, height)
        return out
    }

    private fun boxBlurHorizontal(
        src: IntArray,
        dst: IntArray,
        width: Int,
        height: Int,
        radius: Int,
    ) {
        val diameter = radius * 2 + 1
        val half = radius
        val lastX = width - 1
        for (y in 0 until height) {
            val row = y * width
            var sum = 0
            for (i in -half..half) {
                val x = i.coerceIn(0, lastX)
                sum += src[row + x]
            }
            for (x in 0 until width) {
                dst[row + x] = (sum + half) / diameter
                val outX = (x - half).coerceIn(0, lastX)
                val inX = (x + half + 1).coerceIn(0, lastX)
                sum += src[row + inX] - src[row + outX]
            }
        }
    }

    private fun boxBlurVertical(
        src: IntArray,
        dst: IntArray,
        width: Int,
        height: Int,
        radius: Int,
    ) {
        val diameter = radius * 2 + 1
        val half = radius
        val lastY = height - 1
        for (x in 0 until width) {
            var sum = 0
            for (i in -half..half) {
                val y = i.coerceIn(0, lastY)
                sum += src[y * width + x]
            }
            for (y in 0 until height) {
                dst[y * width + x] = (sum + half) / diameter
                val outY = (y - half).coerceIn(0, lastY)
                val inY = (y + half + 1).coerceIn(0, lastY)
                sum += src[inY * width + x] - src[outY * width + x]
            }
        }
    }

    private fun upscaleWithMatrix(
        source: Bitmap,
        width: Int,
        height: Int,
        matrix: ColorMatrix,
    ): Bitmap {
        val out = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG).apply {
            colorFilter = ColorMatrixColorFilter(matrix)
        }
        canvas.drawBitmap(source, null, Rect(0, 0, width, height), paint)
        return out
    }

    private fun glassColorMatrix(): ColorMatrix {
        val saturation = ColorMatrix().apply { setSaturation(1.45f) }
        val brightness = ColorMatrix().apply { setScale(1.08f, 1.08f, 1.08f, 1f) }
        saturation.postConcat(brightness)
        return saturation
    }

    private fun veilColorMatrix(): ColorMatrix {
        val saturation = ColorMatrix().apply { setSaturation(1.15f) }
        val darken = ColorMatrix().apply { setScale(0.62f, 0.62f, 0.62f, 1f) }
        saturation.postConcat(darken)
        return saturation
    }

    private data class AmbientGlow(
        val cx: Float,
        val cy: Float,
        val rx: Float,
        val ry: Float,
        val rgb: Int,
        val alpha: Float,
    )

    private data class AmbientPalette(
        val base: Int,
        val glows: List<AmbientGlow>,
    )

    companion object {
        const val AMBIENT_DARK = "ambient_dark"
        const val AMBIENT_MIDNIGHT = "ambient_midnight"
        const val AMBIENT_OCEAN = "ambient_ocean"

        const val WALLPAPER_WIDTH = 1280
        const val WALLPAPER_HEIGHT = 720

        private const val BLUR_WIDTH = 320
        private const val BLUR_HEIGHT = 180
        private const val GLASS_BLUR_RADIUS = 4
        private const val GLASS_BLUR_PASSES = 2
        private const val VEIL_BLUR_RADIUS = 10
        private const val VEIL_BLUR_PASSES = 2
    }
}
