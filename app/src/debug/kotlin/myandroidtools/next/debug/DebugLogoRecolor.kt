package myandroidtools.next.debug

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.util.LruCache
import myandroidtools.next.core.ui.theme.ThemeHelper

/**
 * Перекрашивает плоский фон круглого логотипа без затрагивания цвета знака
 * (#FFFFFF в светлой теме, #14181C в тёмной) и с сохранением сглаживания краёв.
 */
object DebugLogoRecolor {

    private val sourceCache = mutableMapOf<Int, SourceLogo>()
    private val recoloredCache = LruCache<Long, Bitmap>(8)

    private class SourceLogo(
        val width: Int,
        val height: Int,
        val pixels: IntArray,
        val alpha: IntArray,
        val glyphWeight: FloatArray,
        val glyphR: Int,
        val glyphG: Int,
        val glyphB: Int
    )

    fun getRecoloredBitmap(context: Context, isDark: Boolean, logoBgColor: Int): Bitmap? {
        val resId = ThemeHelper.getAppLogoRes(isDark)
        val cacheKey = (resId.toLong() shl 32) or (logoBgColor.toLong() and 0xFFFFFFFFL)
        recoloredCache.get(cacheKey)?.let { return it }

        val src = sourceCache.getOrPut(resId) {
            decodeSource(context, resId, isDark) ?: return null
        }

        val newR = Color.red(logoBgColor)
        val newG = Color.green(logoBgColor)
        val newB = Color.blue(logoBgColor)

        val outPixels = IntArray(src.pixels.size)
        for (i in outPixels.indices) {
            val a = src.alpha[i]
            if (a == 0) {
                outPixels[i] = 0
            } else {
                val t = src.glyphWeight[i]
                val r = (newR + (src.glyphR - newR) * t).toInt().coerceIn(0, 255)
                val g = (newG + (src.glyphG - newG) * t).toInt().coerceIn(0, 255)
                val b = (newB + (src.glyphB - newB) * t).toInt().coerceIn(0, 255)
                outPixels[i] = (a shl 24) or (r shl 16) or (g shl 8) or b
            }
        }

        val bmp = Bitmap.createBitmap(outPixels, src.width, src.height, Bitmap.Config.ARGB_8888)
        recoloredCache.put(cacheKey, bmp)
        return bmp
    }

    private fun decodeSource(context: Context, resId: Int, isDark: Boolean): SourceLogo? {
        val opts = BitmapFactory.Options().apply { inScaled = false }
        val raw = BitmapFactory.decodeResource(context.resources, resId, opts) ?: return null
        val w = raw.width
        val h = raw.height
        val pixels = IntArray(w * h)
        raw.getPixels(pixels, 0, w, 0, 0, w, h)
        raw.recycle()

        // Семплим чистый пиксель плоского круга на (w/4, h/4), где нет ни края, ни знака.
        val sampleColor = pixels[(h / 4) * w + (w / 4)]
        val bgR = Color.red(sampleColor).toFloat()
        val bgG = Color.green(sampleColor).toFloat()
        val bgB = Color.blue(sampleColor).toFloat()

        // Цвет знака: белый в светлой теме, #14181C в тёмной.
        val glyphR = if (isDark) 0x14 else 0xFF
        val glyphG = if (isDark) 0x18 else 0xFF
        val glyphB = if (isDark) 0x1C else 0xFF

        val dR = glyphR - bgR
        val dG = glyphG - bgG
        val dB = glyphB - bgB
        val denom = dR * dR + dG * dG + dB * dB

        val alpha = IntArray(pixels.size)
        val weight = FloatArray(pixels.size)
        for (i in pixels.indices) {
            val c = pixels[i]
            val a = Color.alpha(c)
            alpha[i] = a
            if (a > 0 && denom > 1f) {
                val pR = Color.red(c) - bgR
                val pG = Color.green(c) - bgG
                val pB = Color.blue(c) - bgB
                val t = ((pR * dR + pG * dG + pB * dB) / denom).coerceIn(0f, 1f)
                weight[i] = t
            }
        }

        return SourceLogo(w, h, pixels, alpha, weight, glyphR, glyphG, glyphB)
    }
}
