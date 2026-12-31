package dev.chr0nzz.traefikmanager

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import com.materialkolor.PaletteStyle
import com.materialkolor.dynamicColorScheme
import dev.chr0nzz.traefikmanager.ui.theme.AccentShade
import dev.chr0nzz.traefikmanager.ui.theme.TmDarkPalette
import dev.chr0nzz.traefikmanager.ui.theme.TmLightPalette
import dev.chr0nzz.traefikmanager.ui.theme.TmSeedColor
import dev.chr0nzz.traefikmanager.ui.theme.alignedWith
import dev.chr0nzz.traefikmanager.ui.theme.branded
import java.io.File
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AccentShadeTest {

    @Serializable
    private data class Row(
        val name: String,
        val mode: String,
        val accent: String,
        val bg: String,
        val card: String,
        val shade: String,
    )

    private val rows: List<Row> =
        Json.decodeFromString(File("../../ios/TraefikManagerTests/accent-shades.json").readText())

    private fun hex(color: Int): String = "#%06x".format(color)

    private fun Color.rgb(): Int = toArgb() and 0xFFFFFF

    private fun scheme(dark: Boolean, accent: Int?): ColorScheme = dynamicColorScheme(
        seedColor = accent?.let { Color(0xFF000000.toInt() or it) } ?: TmSeedColor,
        isDark = dark,
        neutral = TmDarkPalette.card,
        neutralVariant = TmDarkPalette.border,
        style = PaletteStyle.TonalSpot,
        modifyColorScheme = { it.branded(if (dark) TmDarkPalette else TmLightPalette, dark, accent) },
    )

    @Test
    fun `every shade is the one of the web`() {
        assertTrue(rows.size > 60)
        rows.forEach { row ->
            val shade = AccentShade.readable(
                AccentShade.parse(row.accent),
                AccentShade.parse(row.bg),
                AccentShade.parse(row.card),
                row.mode == "dark",
            )
            assertEquals("${row.name} ${row.mode} ${row.accent}", row.shade, hex(shade))
        }
    }

    @Test
    fun `every accent is readable on the finished colours of the app`() {
        rows.forEach { row ->
            val dark = row.mode == "dark"
            val scheme = scheme(dark, AccentShade.parse(row.accent))
            val bg = scheme.background.rgb()
            val card = scheme.surfaceContainer.rgb()
            assertTrue(row.toString(), AccentShade.worst(scheme.primary.rgb(), bg, card) >= 4.5)
            assertTrue(row.toString(), contrast(scheme.onPrimary, scheme.primary) >= 4.5)
            assertTrue(row.toString(), contrast(scheme.onSecondaryContainer, scheme.secondaryContainer) >= 4.5)
        }
    }

    private fun contrast(a: Color, b: Color): Double {
        val x = a.luminance()
        val y = b.luminance()
        return (maxOf(x, y) + 0.05) / (minOf(x, y) + 0.05)
    }

    @Test
    fun `without an accent the colours stay the ones of today`() {
        listOf(true to TmDarkPalette, false to TmLightPalette).forEach { (dark, palette) ->
            val scheme = scheme(dark, null)
            assertEquals(palette.blue, scheme.primary)
            val aligned = palette.alignedWith(scheme, wallpaper = false)
            assertEquals(palette.blue, aligned.accent)
            assertEquals(palette.blue, aligned.blue)
        }
    }

    @Test
    fun `an accent leaves blue and the surfaces alone`() {
        listOf(true to TmDarkPalette, false to TmLightPalette).forEach { (dark, palette) ->
            val aligned = palette.alignedWith(scheme(dark, 0xE0987A), wallpaper = false)
            val plain = palette.alignedWith(scheme(dark, null), wallpaper = false)
            assertEquals(palette.blue, aligned.blue)
            assertNotEquals(palette.blue, aligned.accent)
            assertEquals(
                plain,
                aligned.copy(
                    accent = plain.accent,
                    secondaryContainer = plain.secondaryContainer,
                    onSecondaryContainer = plain.onSecondaryContainer,
                ),
            )
        }
    }

    @Test
    fun `wallpaper colours win over blue and accent`() {
        val wallpaper = dynamicColorScheme(seedColor = Color.Green, isDark = true)
        val aligned = TmDarkPalette.alignedWith(wallpaper, wallpaper = true)
        assertEquals(wallpaper.primary, aligned.accent)
        assertEquals(wallpaper.primary, aligned.blue)
    }
}
