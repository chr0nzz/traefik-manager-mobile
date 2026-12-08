package dev.chr0nzz.traefikmanager.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.em
import coil3.compose.AsyncImage
import dev.chr0nzz.traefikmanager.data.model.RouteIcons
import dev.chr0nzz.traefikmanager.ui.theme.LocalTmPalette

class IconChain(private val urls: List<String>) {
    var index = 0
        private set

    val current: String? get() = urls.getOrNull(index)

    fun failed(url: String): Boolean {
        if (url == current) index++
        return current == null
    }
}

@Composable
fun Monogram(name: String, fontSize: TextUnit, modifier: Modifier = Modifier) {
    Text(
        text = RouteIcons.monogram(name),
        modifier = modifier,
        maxLines = 1,
        style = TextStyle(
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Bold,
            fontSize = fontSize,
            letterSpacing = (-0.02).em,
            color = LocalTmPalette.current.muted.copy(alpha = 0.7f),
        ),
    )
}

@Composable
fun AppIcon(
    urls: List<String>,
    name: String,
    monoSize: TextUnit,
    modifier: Modifier = Modifier,
    imageModifier: Modifier = Modifier,
) {
    val chain = remember(urls) { IconChain(urls) }
    var current by remember(urls) { mutableStateOf(chain.current) }
    var loaded by remember(urls) { mutableStateOf(false) }
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        if (!loaded) Monogram(name, monoSize)
        val url = current
        if (url != null) {
            AsyncImage(
                model = url,
                contentDescription = null,
                contentScale = ContentScale.Fit,
                onSuccess = { loaded = true },
                onError = {
                    chain.failed(url)
                    current = chain.current
                },
                modifier = imageModifier,
            )
        }
    }
}
