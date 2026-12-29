package dev.chr0nzz.traefikmanager.ui.components

import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import dev.chr0nzz.traefikmanager.ui.theme.LocalTmPalette

@Suppress("DEPRECATION")
@Composable
fun FormRefusal(text: String, refusals: Int, style: TextStyle, modifier: Modifier = Modifier) {
    val view = LocalView.current
    val requester = remember { BringIntoViewRequester() }
    LaunchedEffect(refusals) {
        if (refusals == 0) return@LaunchedEffect
        withFrameNanos {}
        view.announceForAccessibility(text)
        requester.bringIntoView()
    }
    Text(
        text = text,
        style = style,
        color = LocalTmPalette.current.red,
        modifier = modifier.bringIntoViewRequester(requester),
    )
}
