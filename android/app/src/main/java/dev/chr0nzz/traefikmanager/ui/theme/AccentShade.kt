package dev.chr0nzz.traefikmanager.ui.theme

import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

object AccentShade {

    private const val READABLE = 4.5
    private const val STEPS = 50
    private const val TINT = 0.14
    private const val WHITE = 0xFFFFFF
    private const val BLACK = 0x000000

    fun parse(hex: String): Int = hex.removePrefix("#").toInt(16)

    fun readable(accent: Int, bg: Int, card: Int, dark: Boolean): Int {
        val towards = if (dark) WHITE else BLACK
        for (step in 0..STEPS) {
            val shade = mix(accent, towards, step / STEPS.toDouble())
            if (worst(shade, bg, card) >= READABLE) return shade
        }
        return towards
    }

    fun worst(color: Int, bg: Int, card: Int): Double =
        min(ratio(color, bg), min(ratio(color, card), ratio(color, mix(card, color, TINT))))

    fun mix(from: Int, to: Int, part: Double): Int = channels(from)
        .zip(channels(to)) { a, b -> floor(a + (b - a) * part + 0.5).toInt() }
        .fold(0) { sum, channel -> (sum shl 8) or channel }

    private fun channels(color: Int): List<Int> = listOf(16, 8, 0).map { (color shr it) and 0xFF }

    private fun light(color: Int): Double = channels(color)
        .map { it / 255.0 }
        .map { if (it <= 0.04045) it / 12.92 else ((it + 0.055) / 1.055).pow(2.4) }
        .let { (r, g, b) -> r * 0.2126 + g * 0.7152 + b * 0.0722 }

    private fun ratio(a: Int, b: Int): Double {
        val x = light(a)
        val y = light(b)
        return (max(x, y) + 0.05) / (min(x, y) + 0.05)
    }
}
