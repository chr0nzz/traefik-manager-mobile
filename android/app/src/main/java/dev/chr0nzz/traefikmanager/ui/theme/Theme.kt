package dev.chr0nzz.traefikmanager.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import com.materialkolor.PaletteStyle
import com.materialkolor.ktx.harmonize
import com.materialkolor.rememberDynamicColorScheme
import dev.chr0nzz.traefikmanager.data.model.ServerAccent

val TmSeedColor = TmDarkPalette.blue

private val OnBrandDark = Color(0xFF04141D)
private val OnErrorDark = Color(0xFF3B0A0A)

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun TmTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = false,
    serverAccent: ServerAccent? = null,
    content: @Composable () -> Unit,
) {
    val palette = if (darkTheme) TmDarkPalette else TmLightPalette

    val accent = serverAccent?.let { AccentShade.parse(if (darkTheme) it.dark else it.light) }

    val brandScheme = rememberDynamicColorScheme(
        seedColor = accent?.let(::opaque) ?: TmSeedColor,
        isDark = darkTheme,
        neutral = TmDarkPalette.card,
        neutralVariant = TmDarkPalette.border,
        style = PaletteStyle.TonalSpot,
        modifyColorScheme = { it.branded(palette, darkTheme, accent) },
    )

    val useWallpaper = dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    val colorScheme: ColorScheme = if (useWallpaper) {
        val context = LocalContext.current
        if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
    } else {
        brandScheme
    }

    CompositionLocalProvider(
        LocalTmPalette provides palette.alignedWith(colorScheme, wallpaper = useWallpaper),
    ) {
        MaterialExpressiveTheme(
            colorScheme = colorScheme,
            motionScheme = MotionScheme.expressive(),
            typography = TmTypography,
            shapes = TmShapes,
            content = content,
        )
    }
}

private const val CONTAINER_DARK = 0.25
private const val CONTAINER_LIGHT = 0.2

private fun opaque(rgb: Int): Color = Color(0xFF000000.toInt() or rgb)

private fun Color.rgb(): Int = toArgb() and 0xFFFFFF

internal fun ColorScheme.branded(palette: TmPalette, dark: Boolean, accent: Int?): ColorScheme = copy(
    primary = palette.blue,
    onPrimary = if (dark) OnBrandDark else Color.White,
    error = palette.red,
    onError = if (dark) OnErrorDark else Color.White,
    background = palette.bg,
    onBackground = palette.text,
    surface = palette.bg,
    onSurface = palette.text,
    outlineVariant = palette.border,
).let { if (accent == null) it else it.accented(accent, dark) }

private fun ColorScheme.accented(accent: Int, dark: Boolean): ColorScheme {
    val card = surfaceContainer.rgb()
    val shade = AccentShade.readable(accent, background.rgb(), card, dark)
    val container = opaque(AccentShade.mix(card, shade, if (dark) CONTAINER_DARK else CONTAINER_LIGHT))
    val inverse = inverseSurface.rgb()
    return copy(
        primary = opaque(shade),
        surfaceTint = opaque(shade),
        inversePrimary = opaque(AccentShade.readable(accent, inverse, inverse, !dark)),
        primaryContainer = container,
        onPrimaryContainer = onSurface,
        secondary = opaque(shade),
        onSecondary = onPrimary,
        secondaryContainer = container,
        onSecondaryContainer = onSurface,
        tertiary = opaque(shade),
        onTertiary = onPrimary,
        tertiaryContainer = container,
        onTertiaryContainer = onSurface,
    )
}

internal fun TmPalette.alignedWith(scheme: ColorScheme, wallpaper: Boolean): TmPalette = copy(
    bg = scheme.background,
    card = scheme.surfaceContainer,
    border = scheme.outlineVariant,
    text = scheme.onSurface,
    muted = scheme.onSurfaceVariant,
    accent = scheme.primary,
    blue = if (wallpaper) scheme.primary else blue,
    red = scheme.error,
    green = if (wallpaper) green.harmonize(scheme.primary) else green,
    yellow = if (wallpaper) yellow.harmonize(scheme.primary) else yellow,
    orange = if (wallpaper) orange.harmonize(scheme.primary) else orange,
    purple = if (wallpaper) purple.harmonize(scheme.primary) else purple,
    teal = if (wallpaper) teal.harmonize(scheme.primary) else teal,
    secondaryContainer = scheme.secondaryContainer,
    onSecondaryContainer = scheme.onSecondaryContainer,
)
