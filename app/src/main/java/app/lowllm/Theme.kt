package app.lowllm

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable

object Palette {
    // Исходная палитра проекта
    val BG = Color.rgb(39, 41, 52)           // #272934
    val FG = Color.rgb(244, 224, 235)        // #F4E0EB
    val DIM = Color.rgb(190, 151, 174)       // #BE97AE
    val PINK = Color.rgb(255, 105, 180)      // #FF69B4
    val HOT = Color.rgb(255, 64, 145)        // #FF4091
    val SOFT = Color.rgb(255, 170, 205)      // #FFAACD
    val ERR = Color.rgb(255, 115, 145)       // #FF7391

    // Производные тёмные поверхности в тон #272934
    val DRAWER_BG = Color.rgb(31, 33, 43)    // #1F212B
    val SURFACE = Color.rgb(48, 51, 65)      // #303341
    val SURFACE_ALT = Color.rgb(59, 62, 79)  // #3B3E4F
    val BORDER = Color.rgb(74, 69, 92)       // #4A455C
    val DIVIDER = Color.rgb(61, 58, 76)      // #3D3A4C
    val SCRIM = Color.argb(170, 18, 19, 26)
    val PINK_SOFT_BG = Color.argb(42, 255, 105, 180)
    val RIPPLE = Color.argb(45, 255, 170, 205)
}

fun Context.dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
fun Context.dpF(v: Float): Float = v * resources.displayMetrics.density

fun roundedBg(
    fill: Int,
    radiusPx: Float,
    strokeColor: Int = 0,
    strokePx: Int = 0
): GradientDrawable = GradientDrawable().apply {
    shape = GradientDrawable.RECTANGLE
    cornerRadius = radiusPx
    setColor(fill)
    if (strokePx > 0 && strokeColor != 0) setStroke(strokePx, strokeColor)
}

fun topRoundedBg(fill: Int, radiusPx: Float): GradientDrawable = GradientDrawable().apply {
    shape = GradientDrawable.RECTANGLE
    cornerRadii = floatArrayOf(radiusPx, radiusPx, radiusPx, radiusPx, 0f, 0f, 0f, 0f)
    setColor(fill)
}

fun rippleBg(
    fill: Int,
    radiusPx: Float,
    strokeColor: Int = 0,
    strokePx: Int = 0
): RippleDrawable {
    val content = roundedBg(fill, radiusPx, strokeColor, strokePx)
    val mask = roundedBg(Color.WHITE, radiusPx)
    return RippleDrawable(ColorStateList.valueOf(Palette.RIPPLE), content, mask)
}

fun circleRipple(fill: Int, strokeColor: Int = 0, strokePx: Int = 0): RippleDrawable {
    val content = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(fill)
        if (strokePx > 0 && strokeColor != 0) setStroke(strokePx, strokeColor)
    }
    val mask = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(Color.WHITE)
    }
    return RippleDrawable(ColorStateList.valueOf(Palette.RIPPLE), content, mask)
}
