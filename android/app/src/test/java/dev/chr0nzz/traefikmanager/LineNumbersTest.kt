package dev.chr0nzz.traefikmanager

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import dev.chr0nzz.traefikmanager.ui.components.YamlEditor
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LineNumbersTest {

    private val hosts = mutableListOf<ScreenHost>()

    @After
    fun tearDown() = hosts.forEach { it.close() }

    private fun editor(state: TextFieldState, fontScale: Float = 1f): ScreenHost = ScreenHost {
        CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
            Box(Modifier.size(360.dp, 400.dp)) { YamlEditor(state) }
        }
    }.also { hosts += it; it.settle(100) }

    private fun yaml(lines: Int) = (1..lines).joinToString("\n") { "key$it: value$it" }

    private fun ScreenHost.beside(vararg lines: Int) = lines.forEach { line ->
        val number = requireNotNull(baselineOf("$line")) { "no number $line" }
        assertEquals("line $line", baselineInField(line - 1), number, 1.5f)
    }

    @Test
    fun `every number stays beside its line`() {
        editor(TextFieldState(yaml(60))).beside(1, 2, 20, 40, 60)
    }

    @Test
    fun `numbers stay beside their lines with a large font`() {
        val screen = editor(TextFieldState(yaml(120)), fontScale = 2f)
        screen.beside(1, 20, 99, 100, 120)
        assertEquals(1, screen.linesOf("120"))
        assertTrue(screen.fits("120"))
    }

    @Test
    fun `numbers stay beside their lines after scrolling and typing`() {
        val state = TextFieldState(yaml(60))
        val screen = editor(state)
        screen.scroll(500f)
        screen.beside(20, 40, 60)
        state.setTextAndPlaceCursorAtEnd("first: line\n\n" + yaml(90))
        screen.settle(200)
        screen.beside(1, 3, 50, 92)
        state.setTextAndPlaceCursorAtEnd(yaml(3))
        screen.settle(200)
        screen.beside(1, 2, 3)
        assertEquals(null, screen.baselineOf("4"))
    }

    @Test
    fun `a long line and characters from another font do not move the numbers`() {
        val lines = (1..40).map { if (it % 5 == 0) "rule$it: " + "PathPrefix(`/very/long/path`) || ".repeat(12) else if (it % 3 == 0) "name$it: 中文 नमस्ते 😀" else "key$it: v" }
        editor(TextFieldState(lines.joinToString("\n"))).beside(1, 3, 5, 6, 15, 30, 40)
    }
}
