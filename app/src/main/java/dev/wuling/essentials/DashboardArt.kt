package dev.wuling.essentials

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.view.View

/** Local vector artwork: no network images, model claims, or vehicle telemetry. */
internal enum class Glyph { VEHICLE, KEY, LOCK, UNLOCK, SCREEN, CLOUD, POWER, USER, SETTINGS, CHEVRON }

internal class DashboardPalette(night: Boolean) {
    val background = Color.parseColor(if (night) "#10151F" else "#F4F6FA")
    val surface = Color.parseColor(if (night) "#1B2330" else "#FFFFFF")
    val ink = Color.parseColor(if (night) "#EDF2FC" else "#172338")
    val muted = Color.parseColor(if (night) "#AAB7CC" else "#58677D")
    val accent = Color.parseColor(if (night) "#AEC4FF" else "#3156D3")
    val onAccent = Color.parseColor(if (night) "#102250" else "#FFFFFF")
    val tint = Color.parseColor(if (night) "#263755" else "#EAF0FF")
    val border = Color.parseColor(if (night) "#354257" else "#DFE5EE")
    val disabledInk = Color.parseColor(if (night) "#8491A5" else "#7C8798")
    val disabledSurface = Color.parseColor(if (night) "#252D3B" else "#EEF1F6")
    val danger = Color.parseColor(if (night) "#FFB4AB" else "#AA2923")
    val ok = Color.parseColor(if (night) "#4ADE80" else "#0F766E")
    val okTint = Color.parseColor(if (night) "#1A332D" else "#E6F4F1")
    val warn = Color.parseColor(if (night) "#FBBF24" else "#B45309")
    val warnTint = Color.parseColor(if (night) "#382A14" else "#FEF3C7")
    val ripple = Color.parseColor(if (night) "#26FFFFFF" else "#183156D3")
}

/** One stroke family, with native enabled/disabled drawable-state support. */
internal class GlyphDrawable(
    private val glyph: Glyph,
    private val ink: Int,
    private val disabledInk: Int,
    private val pixels: Int
) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.7f
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = ink
    }
    private val path = Path().apply {
        when (glyph) {
            Glyph.VEHICLE -> {
                moveTo(3f, 15f); lineTo(3f, 11f); lineTo(5f, 10f)
                lineTo(7f, 6f); lineTo(17f, 6f); lineTo(19f, 10f)
                lineTo(21f, 11f); lineTo(21f, 17f); lineTo(3f, 17f); close()
                moveTo(5f, 10f); lineTo(19f, 10f)
                moveTo(5f, 17f); lineTo(5f, 20f)
                moveTo(19f, 17f); lineTo(19f, 20f)
                moveTo(6f, 13f); lineTo(8f, 13f)
                moveTo(16f, 13f); lineTo(18f, 13f)
            }
            Glyph.KEY -> {
                addCircle(8f, 8f, 4.5f, Path.Direction.CW)
                moveTo(11.5f, 11.5f); lineTo(20f, 20f); lineTo(22f, 18f)
                moveTo(16f, 16f); lineTo(18f, 14f)
            }
            Glyph.LOCK, Glyph.UNLOCK -> {
                addRoundRect(5f, 10f, 19f, 21f, 2f, 2f, Path.Direction.CW)
                moveTo(8f, 10f); lineTo(8f, 7f)
                cubicTo(8f, 1.5f, 16f, 1.5f, 16f, 7f)
                if (glyph == Glyph.LOCK) lineTo(16f, 10f)
                moveTo(12f, 15f); lineTo(12f, 17f)
            }
            Glyph.SCREEN -> {
                addRoundRect(3f, 4f, 21f, 16f, 2f, 2f, Path.Direction.CW)
                moveTo(12f, 16f); lineTo(12f, 20f)
                moveTo(8f, 20f); lineTo(16f, 20f)
                moveTo(7f, 10f); lineTo(10f, 10f); lineTo(10f, 13f)
                moveTo(17f, 10f); lineTo(14f, 10f); lineTo(14f, 7f)
            }
            Glyph.CLOUD -> {
                moveTo(7f, 18f); cubicTo(0f, 18f, 1f, 9f, 7f, 9f)
                cubicTo(8f, 1f, 19f, 2f, 19f, 11f)
                cubicTo(25f, 12f, 23f, 18f, 18f, 18f)
                lineTo(7f, 18f); close()
            }
            Glyph.POWER -> {
                moveTo(12f, 2.5f); lineTo(12f, 11f)
                moveTo(7f, 5.5f); cubicTo(-2f, 12f, 5f, 24f, 14f, 21f)
                cubicTo(23f, 19f, 24f, 10f, 17f, 5.5f)
            }
            Glyph.USER -> {
                addCircle(12f, 7f, 4f, Path.Direction.CW)
                moveTo(4f, 21f); lineTo(4f, 19f)
                cubicTo(4f, 11f, 20f, 11f, 20f, 19f); lineTo(20f, 21f)
            }
            Glyph.SETTINGS -> {
                moveTo(4f, 6f); lineTo(20f, 6f)
                moveTo(4f, 12f); lineTo(20f, 12f)
                moveTo(4f, 18f); lineTo(20f, 18f)
                addCircle(9f, 6f, 2f, Path.Direction.CW)
                addCircle(16f, 12f, 2f, Path.Direction.CW)
                addCircle(8f, 18f, 2f, Path.Direction.CW)
            }
            Glyph.CHEVRON -> { moveTo(9f, 5f); lineTo(16f, 12f); lineTo(9f, 19f) }
        }
    }
    override fun draw(canvas: Canvas) {
        val save = canvas.save()
        canvas.translate(bounds.left.toFloat(), bounds.top.toFloat())
        canvas.scale(bounds.width() / 24f, bounds.height() / 24f)
        canvas.drawPath(path, paint)
        canvas.restoreToCount(save)
    }
    override fun isStateful() = true
    override fun onStateChange(state: IntArray): Boolean {
        val color = if (state.contains(android.R.attr.state_enabled)) ink else disabledInk
        if (paint.color == color) return false
        paint.color = color
        invalidateSelf()
        return true
    }
    override fun getIntrinsicWidth() = pixels
    override fun getIntrinsicHeight() = pixels
    override fun setAlpha(alpha: Int) { paint.alpha = alpha; invalidateSelf() }
    override fun setColorFilter(filter: ColorFilter?) { paint.colorFilter = filter; invalidateSelf() }
    @Deprecated("Android drawable opacity contract")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}

/** Decorative generic hatchback, deliberately not a claim about the selected model. */
internal class VehicleArtwork(context: Context, private val palette: DashboardPalette) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val body = Path().apply {
        moveTo(24f, 65f); lineTo(31f, 46f); quadTo(33f, 41f, 44f, 39f)
        lineTo(75f, 34f); lineTo(104f, 13f); quadTo(109f, 9f, 122f, 9f)
        lineTo(177f, 9f); quadTo(191f, 10f, 201f, 22f)
        lineTo(218f, 42f); lineTo(235f, 47f); quadTo(242f, 50f, 242f, 61f)
        lineTo(240f, 75f); lineTo(26f, 75f); close()
    }
    private val glass = Path().apply {
        moveTo(89f, 35f); lineTo(110f, 19f); quadTo(114f, 16f, 124f, 16f)
        lineTo(174f, 16f); quadTo(185f, 17f, 192f, 26f)
        lineTo(202f, 38f); lineTo(89f, 38f); close()
    }
    private val details = Path().apply {
        moveTo(144f, 17f); lineTo(144f, 62f)
        moveTo(209f, 43f); lineTo(205f, 62f)
        moveTo(154f, 45f); lineTo(165f, 45f)
        moveTo(103f, 45f); lineTo(114f, 45f)
        moveTo(35f, 52f); lineTo(48f, 52f)
        moveTo(226f, 52f); lineTo(238f, 52f)
    }
    private val shadow = RectF(23f, 79f, 244f, 89f)
    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }
    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val scale = minOf(width / 270f, height / 100f)
        val save = canvas.save()
        canvas.translate((width - 270f * scale) / 2f, (height - 100f * scale) / 2f)
        canvas.scale(scale, scale)
        paint.style = Paint.Style.FILL
        paint.color = palette.border
        canvas.drawOval(shadow, paint)
        paint.color = palette.surface
        canvas.drawPath(body, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 1.5f
        paint.color = palette.muted
        canvas.drawPath(body, paint)
        paint.style = Paint.Style.FILL
        paint.color = palette.tint
        canvas.drawPath(glass, paint)
        paint.style = Paint.Style.STROKE
        paint.color = palette.muted
        paint.strokeWidth = 1.3f
        canvas.drawPath(glass, paint)
        canvas.drawPath(details, paint)
        for (x in WHEELS) {
            paint.style = Paint.Style.FILL
            paint.color = palette.ink
            canvas.drawCircle(x, 73f, 15f, paint)
            paint.color = palette.surface
            canvas.drawCircle(x, 73f, 8f, paint)
            paint.color = palette.muted
            canvas.drawCircle(x, 73f, 3f, paint)
        }
        canvas.restoreToCount(save)
    }
    companion object { private val WHEELS = floatArrayOf(69f, 200f) }
}
