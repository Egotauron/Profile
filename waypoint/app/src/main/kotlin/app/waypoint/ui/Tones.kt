package app.waypoint.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cbrt
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.sin

/**
 * A colour as lightness, colourfulness and hue (OKLCH), where equal steps look equal: the same
 * [lightness] is as readable in yellow as in blue, which is what lets any accent make a whole
 * readable scheme (checked over every hue in ColoursTest).
 */
internal data class Tone(val lightness: Double, val chroma: Double, val hue: Double) {
    /** On screen; colourfulness gives way where the screen can't show it at this lightness. */
    fun color(): Color {
        var c = chroma
        if (!shown(lightness, c)) {
            var low = 0.0
            var high = c
            repeat(18) {
                val mid = (low + high) / 2
                if (shown(lightness, mid)) low = mid else high = mid
            }
            c = low
        }
        val (r, g, b) = linear(lightness, c).map { x -> x.coerceIn(0.0, 1.0).let { if (it <= 0.0031308) 12.92 * it else 1.055 * it.pow(1 / 2.4) - 0.055 }.toFloat() }
        return Color(r, g, b)
    }

    private fun shown(l: Double, c: Double) = linear(l, c).all { it in -0.0001..1.0001 }

    private fun linear(l: Double, c: Double): List<Double> {
        val a = c * cos(hue)
        val b = c * sin(hue)
        val x = (l + 0.3963377774 * a + 0.2158037573 * b).pow(3)
        val y = (l - 0.1055613458 * a - 0.0638541728 * b).pow(3)
        val z = (l - 0.0894841775 * a - 1.291485548 * b).pow(3)
        return listOf(
            4.0767416621 * x - 3.3077115913 * y + 0.2309699292 * z,
            -1.2684380046 * x + 2.6097574011 * y - 0.3413193965 * z,
            -0.0041960863 * x - 0.7034186147 * y + 1.707614701 * z,
        )
    }

    /** The same hue at [l], at most as colourful as [most]. */
    fun at(l: Double, most: Double): Color = Tone(l, minOf(chroma, most), hue).color()

    companion object {
        fun of(color: Color): Tone {
            fun lin(v: Float): Double = v.toDouble().let { if (it <= 0.04045) it / 12.92 else ((it + 0.055) / 1.055).pow(2.4) }
            val r = lin(color.red)
            val g = lin(color.green)
            val b = lin(color.blue)
            val l = cbrt(0.4122214708 * r + 0.5363325363 * g + 0.0514459929 * b)
            val m = cbrt(0.2119034982 * r + 0.6806995451 * g + 0.1073969566 * b)
            val s = cbrt(0.0883024619 * r + 0.2817188376 * g + 0.6299787005 * b)
            val a = 1.9779984951 * l - 2.428592205 * m + 0.4505937099 * s
            val b2 = 0.0259040371 * l + 0.7827717662 * m - 0.808675766 * s
            val chroma = hypot(a, b2)
            return Tone(0.2104542553 * l + 0.793617785 * m - 0.0040720468 * s, if (chroma < 0.002) 0.0 else chroma, (atan2(b2, a) + 2 * PI) % (2 * PI))
        }
    }
}

internal fun contrast(a: Color, b: Color): Float {
    val x = a.luminance()
    val y = b.luminance()
    return (maxOf(x, y) + 0.05f) / (minOf(x, y) + 0.05f)
}

/** Black or white, whichever reads on [background]; white when it's good enough for large text. */
internal fun readableOn(background: Color): Color {
    val ink = Color(0xFF17181A)
    return if (contrast(Color.White, background) >= 3.2f) Color.White else ink
}
