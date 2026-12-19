package app.lowllm

import android.graphics.*
import android.graphics.drawable.Drawable
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

class VectorIcon(
    private val tint: Int,
    private val painter: (Canvas, Paint) -> Unit
) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = tint
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    override fun draw(canvas: Canvas) {
        val b = bounds
        if (b.isEmpty) return
        val s = min(b.width(), b.height()) / 24f
        canvas.save()
        canvas.translate(b.left + (b.width() - 24f * s) / 2f, b.top + (b.height() - 24f * s) / 2f)
        canvas.scale(s, s)
        paint.color = tint
        painter(canvas, paint)
        canvas.restore()
    }

    override fun setAlpha(alpha: Int) { paint.alpha = alpha; invalidateSelf() }
    override fun setColorFilter(cf: ColorFilter?) { paint.colorFilter = cf; invalidateSelf() }
    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}

object Icons {
    private fun Paint.stroke(w: Float = 1.8f): Paint = apply {
        style = Paint.Style.STROKE
        strokeWidth = w
    }

    private fun Paint.fill(): Paint = apply {
        style = Paint.Style.FILL
    }

    /** Фирменная 10-лучевая звёздочка в стиле Claude, но в розовом акценте */
    fun sparkle(color: Int = Palette.PINK): Drawable = VectorIcon(color) { c, p ->
        p.stroke(2.15f)
        val cx = 12f
        val cy = 12f
        val rays = 10
        for (i in 0 until rays) {
            val angle = Math.toRadians(i * 36.0 - 90.0 + if (i % 2 == 0) 0.0 else 4.0)
            val inner = 2.6f
            val outer = if (i % 2 == 0) 10.2f else 8.8f
            c.drawLine(
                cx + (cos(angle) * inner).toFloat(),
                cy + (sin(angle) * inner).toFloat(),
                cx + (cos(angle) * outer).toFloat(),
                cy + (sin(angle) * outer).toFloat(),
                p
            )
        }
        p.fill()
        c.drawCircle(cx, cy, 2.2f, p)
    }

    fun menu(color: Int = Palette.FG): Drawable = VectorIcon(color) { c, p ->
        p.stroke(1.9f)
        c.drawLine(4f, 7.5f, 20f, 7.5f, p)
        c.drawLine(4f, 12.5f, 16.5f, 12.5f, p)
        c.drawLine(4f, 17.5f, 12f, 17.5f, p)
    }

    fun ghost(color: Int = Palette.FG): Drawable = VectorIcon(color) { c, p ->
        p.stroke(1.7f)
        val path = Path().apply {
            moveTo(5f, 19f)
            lineTo(5f, 11f)
            arcTo(RectF(5f, 4f, 19f, 18f), 180f, 180f, false)
            lineTo(19f, 19f)
            lineTo(16.5f, 17.2f)
            lineTo(14.3f, 19f)
            lineTo(12f, 17.2f)
            lineTo(9.7f, 19f)
            lineTo(7.5f, 17.2f)
            close()
        }
        c.drawPath(path, p)
        p.fill()
        c.drawCircle(9.5f, 10.5f, 1.15f, p)
        c.drawCircle(14.5f, 10.5f, 1.15f, p)
    }

    fun newChatBubble(color: Int = Palette.FG): Drawable = VectorIcon(color) { c, p ->
        p.fill()
        val rect = RectF(4f, 4.5f, 20f, 17.5f)
        c.drawRoundRect(rect, 4.5f, 4.5f, p)
        val tail = Path().apply {
            moveTo(8f, 17f)
            lineTo(6.5f, 20.5f)
            lineTo(12f, 17.3f)
            close()
        }
        c.drawPath(tail, p)
        p.color = Palette.BG
        p.stroke(2.1f)
        c.drawLine(12f, 8f, 12f, 14f, p)
        c.drawLine(9f, 11f, 15f, 11f, p)
    }

    fun dotsVertical(color: Int = Palette.FG): Drawable = VectorIcon(color) { c, p ->
        p.fill()
        c.drawCircle(12f, 6f, 1.5f, p)
        c.drawCircle(12f, 12f, 1.5f, p)
        c.drawCircle(12f, 18f, 1.5f, p)
    }

    fun plus(color: Int = Palette.FG): Drawable = VectorIcon(color) { c, p ->
        p.stroke(2.1f)
        c.drawLine(12f, 5.5f, 12f, 18.5f, p)
        c.drawLine(5.5f, 12f, 18.5f, 12f, p)
    }

    fun close(color: Int = Palette.FG): Drawable = VectorIcon(color) { c, p ->
        p.stroke(2.0f)
        c.drawLine(6.5f, 6.5f, 17.5f, 17.5f, p)
        c.drawLine(17.5f, 6.5f, 6.5f, 17.5f, p)
    }

    fun check(color: Int = Palette.PINK): Drawable = VectorIcon(color) { c, p ->
        p.stroke(2.2f)
        val path = Path().apply {
            moveTo(5.5f, 12.5f)
            lineTo(10f, 17f)
            lineTo(18.5f, 7.5f)
        }
        c.drawPath(path, p)
    }

    fun chevronRight(color: Int = Palette.DIM): Drawable = VectorIcon(color) { c, p ->
        p.stroke(1.9f)
        val path = Path().apply {
            moveTo(9.5f, 6.5f)
            lineTo(15f, 12f)
            lineTo(9.5f, 17.5f)
        }
        c.drawPath(path, p)
    }

    fun sendArrow(color: Int = Palette.BG): Drawable = VectorIcon(color) { c, p ->
        p.stroke(2.3f)
        c.drawLine(12f, 18f, 12f, 6.5f, p)
        val head = Path().apply {
            moveTo(7f, 11.2f)
            lineTo(12f, 6.2f)
            lineTo(17f, 11.2f)
        }
        c.drawPath(head, p)
    }

    fun stopSquare(color: Int = Palette.FG): Drawable = VectorIcon(color) { c, p ->
        p.stroke(2.0f)
        c.drawRoundRect(RectF(7f, 7f, 17f, 17f), 2.2f, 2.2f, p)
    }

    fun chats(color: Int = Palette.FG): Drawable = VectorIcon(color) { c, p ->
        p.stroke(1.7f)
        c.drawCircle(10.5f, 11f, 6f, p)
        val tail = Path().apply {
            moveTo(15f, 14.5f)
            lineTo(19f, 18.5f)
            lineTo(13.2f, 16.7f)
        }
        c.drawPath(tail, p)
    }

    fun projects(color: Int = Palette.FG): Drawable = VectorIcon(color) { c, p ->
        p.stroke(1.7f)
        c.drawLine(8.5f, 5.5f, 15.5f, 5.5f, p)
        c.drawLine(6.8f, 8.5f, 17.2f, 8.5f, p)
        val box = Path().apply {
            moveTo(5.5f, 11.5f)
            lineTo(18.5f, 11.5f)
            lineTo(17.2f, 18.8f)
            lineTo(6.8f, 18.8f)
            close()
        }
        c.drawPath(box, p)
    }

    fun models(color: Int = Palette.FG): Drawable = VectorIcon(color) { c, p ->
        p.stroke(1.7f)
        c.drawRoundRect(RectF(5.5f, 5.5f, 18.5f, 18.5f), 3f, 3f, p)
        c.drawRect(RectF(9.5f, 9.5f, 14.5f, 14.5f), p)
        c.drawLine(9f, 3f, 9f, 5.5f, p)
        c.drawLine(15f, 3f, 15f, 5.5f, p)
        c.drawLine(9f, 18.5f, 9f, 21f, p)
        c.drawLine(15f, 18.5f, 15f, 21f, p)
    }

    fun sliders(color: Int = Palette.FG): Drawable = VectorIcon(color) { c, p ->
        p.stroke(1.7f)
        c.drawLine(7f, 4.5f, 7f, 19.5f, p)
        c.drawLine(12f, 4.5f, 12f, 19.5f, p)
        c.drawLine(17f, 4.5f, 17f, 19.5f, p)
        p.fill()
        c.drawCircle(7f, 9f, 2.1f, p)
        c.drawCircle(12f, 15f, 2.1f, p)
        c.drawCircle(17f, 10.5f, 2.1f, p)
    }

    fun search(color: Int = Palette.DIM): Drawable = VectorIcon(color) { c, p ->
        p.stroke(1.8f)
        c.drawCircle(10.8f, 10.8f, 6.2f, p)
        c.drawLine(15.5f, 15.5f, 19.8f, 19.8f, p)
    }

    fun copy(color: Int = Palette.DIM): Drawable = VectorIcon(color) { c, p ->
        p.stroke(1.6f)
        c.drawRoundRect(RectF(8.5f, 8.5f, 18.5f, 18.5f), 2.2f, 2.2f, p)
        val back = Path().apply {
            moveTo(6f, 15f)
            lineTo(5.5f, 15f)
            lineTo(5.5f, 5.5f)
            lineTo(15f, 5.5f)
            lineTo(15f, 6f)
        }
        c.drawPath(back, p)
    }

    fun share(color: Int = Palette.DIM): Drawable = VectorIcon(color) { c, p ->
        p.stroke(1.7f)
        val path = Path().apply {
            moveTo(5.5f, 17.5f)
            quadTo(6.5f, 11f, 14f, 11f)
            lineTo(18f, 11f)
        }
        c.drawPath(path, p)
        val arrow = Path().apply {
            moveTo(14.5f, 7.5f)
            lineTo(18.5f, 11f)
            lineTo(14.5f, 14.5f)
        }
        c.drawPath(arrow, p)
    }

    fun refresh(color: Int = Palette.DIM): Drawable = VectorIcon(color) { c, p ->
        p.stroke(1.7f)
        c.drawArc(RectF(5.5f, 5.5f, 18.5f, 18.5f), 35f, 295f, false, p)
        val head = Path().apply {
            moveTo(16f, 4.8f)
            lineTo(18.8f, 7.8f)
            lineTo(14.8f, 8.6f)
        }
        c.drawPath(head, p)
    }

    fun thumbUp(color: Int = Palette.DIM): Drawable = VectorIcon(color) { c, p ->
        p.stroke(1.6f)
        val path = Path().apply {
            moveTo(6.5f, 11f)
            lineTo(10f, 11f)
            lineTo(12.2f, 5.8f)
            quadTo(14.2f, 5.8f, 14f, 8.5f)
            lineTo(13.5f, 10.5f)
            lineTo(17.5f, 10.5f)
            quadTo(19f, 10.5f, 18.6f, 12.5f)
            lineTo(17.6f, 17.2f)
            quadTo(17.3f, 18.5f, 15.8f, 18.5f)
            lineTo(6.5f, 18.5f)
            close()
        }
        c.drawPath(path, p)
    }

    fun thumbDown(color: Int = Palette.DIM): Drawable = VectorIcon(color) { c, p ->
        c.save()
        c.rotate(180f, 12f, 12f)
        p.stroke(1.6f)
        val path = Path().apply {
            moveTo(6.5f, 11f)
            lineTo(10f, 11f)
            lineTo(12.2f, 5.8f)
            quadTo(14.2f, 5.8f, 14f, 8.5f)
            lineTo(13.5f, 10.5f)
            lineTo(17.5f, 10.5f)
            quadTo(19f, 10.5f, 18.6f, 12.5f)
            lineTo(17.6f, 17.2f)
            quadTo(17.3f, 18.5f, 15.8f, 18.5f)
            lineTo(6.5f, 18.5f)
            close()
        }
        c.drawPath(path, p)
        c.restore()
    }

    fun edit(color: Int = Palette.FG): Drawable = VectorIcon(color) { c, p ->
        p.stroke(1.7f)
        val path = Path().apply {
            moveTo(5.5f, 18.5f)
            lineTo(7.2f, 14f)
            lineTo(16.2f, 5f)
            lineTo(19f, 7.8f)
            lineTo(10f, 16.8f)
            close()
        }
        c.drawPath(path, p)
    }

    fun pin(color: Int = Palette.FG): Drawable = VectorIcon(color) { c, p ->
        p.stroke(1.7f)
        c.drawLine(14.5f, 5.5f, 18.5f, 9.5f, p)
        c.drawLine(15.5f, 6.5f, 10.5f, 11.5f, p)
        c.drawLine(17.5f, 8.5f, 12.5f, 13.5f, p)
        c.drawLine(9f, 10f, 14f, 15f, p)
        c.drawLine(11.5f, 12.5f, 5.5f, 18.5f, p)
    }

    fun trash(color: Int = Palette.ERR): Drawable = VectorIcon(color) { c, p ->
        p.stroke(1.7f)
        c.drawLine(5.5f, 7f, 18.5f, 7f, p)
        c.drawLine(9.5f, 4.8f, 14.5f, 4.8f, p)
        c.drawRoundRect(RectF(7f, 7f, 17f, 19f), 1.8f, 1.8f, p)
        c.drawLine(10.2f, 10.5f, 10.2f, 15.8f, p)
        c.drawLine(13.8f, 10.5f, 13.8f, 15.8f, p)
    }

    fun archive(color: Int = Palette.FG): Drawable = VectorIcon(color) { c, p ->
        p.stroke(1.7f)
        c.drawRoundRect(RectF(4.5f, 5.5f, 19.5f, 9.2f), 1.5f, 1.5f, p)
        c.drawRoundRect(RectF(6f, 9.2f, 18f, 18.5f), 1.5f, 1.5f, p)
        c.drawLine(10f, 13f, 14f, 13f, p)
    }

    fun user(color: Int = Palette.FG): Drawable = VectorIcon(color) { c, p ->
        p.stroke(1.7f)
        c.drawCircle(12f, 8.5f, 3.3f, p)
        c.drawArc(RectF(6f, 14f, 18f, 22f), 190f, 160f, false, p)
    }

    fun info(color: Int = Palette.FG): Drawable = VectorIcon(color) { c, p ->
        p.stroke(1.7f)
        c.drawCircle(12f, 12f, 8.2f, p)
        c.drawLine(12f, 11.2f, 12f, 16f, p)
        p.fill()
        c.drawCircle(12f, 8.2f, 1.1f, p)
    }

    fun clock(color: Int = Palette.FG): Drawable = VectorIcon(color) { c, p ->
        p.stroke(1.7f)
        c.drawCircle(12f, 12f, 8f, p)
        c.drawLine(12f, 7.8f, 12f, 12.2f, p)
        c.drawLine(12f, 12.2f, 15.2f, 14f, p)
    }

    fun font(color: Int = Palette.FG): Drawable = VectorIcon(color) { c, p ->
        p.stroke(1.7f)
        c.drawLine(5.5f, 17.5f, 9.2f, 6.8f, p)
        c.drawLine(12.8f, 17.5f, 9.2f, 6.8f, p)
        c.drawLine(6.8f, 14f, 11.6f, 14f, p)
        c.drawCircle(16.6f, 15.2f, 2.4f, p)
        c.drawLine(19f, 12.8f, 19f, 17.6f, p)
    }

    fun haptic(color: Int = Palette.FG): Drawable = VectorIcon(color) { c, p ->
        p.stroke(1.7f)
        c.drawRoundRect(RectF(8.5f, 5f, 15.5f, 19f), 2f, 2f, p)
        c.drawLine(5.2f, 8.5f, 5.2f, 15.5f, p)
        c.drawLine(18.8f, 8.5f, 18.8f, 15.5f, p)
    }

    fun screen(color: Int = Palette.FG): Drawable = VectorIcon(color) { c, p ->
        p.stroke(1.7f)
        c.drawCircle(12f, 12f, 4.2f, p)
        for (i in 0 until 8) {
            val a = Math.toRadians(i * 45.0)
            c.drawLine(
                12f + (cos(a) * 6.8f).toFloat(),
                12f + (sin(a) * 6.8f).toFloat(),
                12f + (cos(a) * 8.8f).toFloat(),
                12f + (sin(a) * 8.8f).toFloat(),
                p
            )
        }
    }

    fun dotsHorizontal(color: Int = Palette.FG): Drawable = VectorIcon(color) { c, p ->
        p.fill()
        c.drawCircle(6.5f, 12f, 1.5f, p)
        c.drawCircle(12f, 12f, 1.5f, p)
        c.drawCircle(17.5f, 12f, 1.5f, p)
    }
}
