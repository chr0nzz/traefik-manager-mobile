package dev.chr0nzz.traefikmanager.data.api

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.os.SystemClock
import coil3.Image
import coil3.annotation.ExperimentalCoilApi
import coil3.asImage
import coil3.svg.Svg
import coil3.svg.SvgImage

class BudgetCanvas(
    bitmap: Bitmap,
    private val maxOps: Int = SvgBudget.MAX_OPS,
    private val maxDepth: Int = SvgBudget.MAX_DEPTH,
    private val maxMillis: Long = SvgBudget.MAX_MILLIS,
) : Canvas(bitmap) {

    private val started = SystemClock.uptimeMillis()
    var ops = 0
        private set

    private fun spend() {
        if (++ops > maxOps) throw SvgRefused("render budget")
        if (saveCount > maxDepth) throw SvgRefused("render depth")
        if (SystemClock.uptimeMillis() - started > maxMillis) throw SvgRefused("render time")
    }

    override fun save(): Int {
        spend()
        return super.save()
    }

    override fun saveLayer(bounds: RectF?, paint: Paint?): Int {
        spend()
        return super.saveLayer(bounds, paint)
    }

    @Suppress("OVERRIDE_DEPRECATION")
    override fun saveLayer(bounds: RectF?, paint: Paint?, saveFlags: Int): Int {
        spend()
        @Suppress("DEPRECATION")
        return super.saveLayer(bounds, paint, saveFlags)
    }

    override fun saveLayerAlpha(bounds: RectF?, alpha: Int): Int {
        spend()
        return super.saveLayerAlpha(bounds, alpha)
    }

    @Suppress("OVERRIDE_DEPRECATION")
    override fun saveLayerAlpha(bounds: RectF?, alpha: Int, saveFlags: Int): Int {
        spend()
        @Suppress("DEPRECATION")
        return super.saveLayerAlpha(bounds, alpha, saveFlags)
    }

    override fun clipPath(path: Path): Boolean {
        spend()
        return super.clipPath(path)
    }
}

@OptIn(ExperimentalCoilApi::class)
class SvgBudget(private val inner: Svg) : Svg by inner {

    override fun asImage(width: Int, height: Int): Image {
        val image = inner.asImage(width, height) as SvgImage
        val bitmap = Bitmap.createBitmap(width.coerceAtLeast(1), height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        image.svg.renderToCanvas(BudgetCanvas(bitmap), image.renderOptions)
        return bitmap.asImage()
    }

    companion object {
        const val MAX_OPS = 100_000
        const val MAX_DEPTH = 256
        const val MAX_MILLIS = 4_000L
    }
}
