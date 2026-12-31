package dev.chr0nzz.traefikmanager

import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.compose.runtime.saveable.SaveableStateRegistry
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import dev.chr0nzz.traefikmanager.ui.theme.TmTheme
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.robolectric.Robolectric
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowLooper

class HostActivity : ComponentActivity()

data class ShownSwitch(val name: String, val on: Boolean, val enabled: Boolean, val height: Float)

class ScreenHost(saved: Map<String, List<Any?>> = emptyMap(), content: @Composable () -> Unit) {

    private val registry = SaveableStateRegistry(saved) { true }

    private val clock = BroadcastFrameClock()
    private val recomposer = Recomposer(Dispatchers.Main.immediate + clock)
    private val job = CoroutineScope(Dispatchers.Main.immediate + clock).launch(start = CoroutineStart.UNDISPATCHED) {
        recomposer.runRecomposeAndApplyChanges()
    }

    private val activity = Robolectric.buildActivity(HostActivity::class.java).also { controller ->
        controller.get().setTheme(android.R.style.Theme_Material_NoActionBar)
        controller.setup()
        controller.get().setContent(parent = recomposer) { CompositionLocalProvider(LocalSaveableStateRegistry provides registry) { TmTheme(darkTheme = true) { content() } } }
    }.get()

    private fun compose(view: View): List<RootForTest> = when (view) {
        is RootForTest -> listOf(view)
        is ViewGroup -> (0 until view.childCount).flatMap { compose(view.getChildAt(it)) }
        else -> emptyList()
    }

    private fun roots(): List<RootForTest> {
        val dialog = ShadowDialog.getLatestDialog()?.takeIf { it.isShowing }?.window?.decorView
        return compose(dialog ?: activity.window.decorView)
    }

    private fun nodes(): List<SemanticsNode> {
        fun all(node: SemanticsNode): List<SemanticsNode> = listOf(node) + node.children.flatMap(::all)
        return roots().flatMap { all(it.semanticsOwner.unmergedRootSemanticsNode) }
    }

    private fun SemanticsNode.says(text: String): Boolean =
        config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == text } ||
            config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().any { it == text }

    fun shows(text: String): Boolean = nodes().any { it.says(text) }

    fun inView(text: String): Boolean = nodes().any { it.says(text) && it.size.height > 0 && it.boundsInRoot.height >= it.size.height - 1 }

    fun scroll(by: Float) {
        nodes().filter { it.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange) != null }
            .forEach { it.config.getOrNull(SemanticsActions.ScrollBy)?.action?.invoke(0f, by) }
        settle(400)
    }

    fun typed(): List<String> = nodes().mapNotNull { it.config.getOrNull(SemanticsProperties.EditableText)?.text }

    fun editable(): Boolean = nodes().any { it.config.getOrNull(SemanticsProperties.IsEditable) == true }

    fun texts(): List<String> = nodes().flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty() }.map { it.text }

    private fun SemanticsNode.layout(): TextLayoutResult {
        val found = mutableListOf<TextLayoutResult>()
        config[SemanticsActions.GetTextLayoutResult].action?.invoke(found)
        return found.single()
    }

    private fun number(text: String): SemanticsNode? = nodes().firstOrNull { it.says(text) }

    fun baselineOf(text: String): Float? = number(text)?.let { it.positionInRoot.y + it.layout().firstBaseline }

    fun linesOf(text: String): Int = number(text)?.layout()?.lineCount ?: 0

    fun fits(text: String): Boolean = number(text)?.let { it.positionInRoot.x >= 0 && it.size.width >= it.layout().size.width } ?: false

    fun baselineInField(line: Int): Float {
        val field = nodes().first { it.config.getOrNull(SemanticsProperties.EditableText) != null }
        val scrolled = field.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange)?.value?.invoke() ?: 0f
        val laid = field.layout()
        val start = laid.layoutInput.text.text.split('\n').take(line).sumOf { it.length + 1 }
        return field.positionInRoot.y + laid.getLineBaseline(laid.getLineForOffset(start)) - scrolled
    }

    private fun turn() {
        Snapshot.sendApplyNotifications()
        clock.sendFrame(System.nanoTime())
        ShadowLooper.idleMainLooper(16, TimeUnit.MILLISECONDS)
        roots().forEach { it.measureAndLayoutForTest() }
    }

    fun await(what: String, done: () -> Boolean) {
        val end = System.currentTimeMillis() + 15_000
        while (System.currentTimeMillis() < end) {
            turn()
            if (runCatching(done).getOrDefault(false)) return
            Thread.sleep(5)
        }
        throw AssertionError("waited for: $what\nshown: ${runCatching { texts() }.getOrNull()}")
    }

    private fun clickable(node: SemanticsNode?): SemanticsNode? = when {
        node == null -> null
        node.config.getOrNull(SemanticsActions.OnClick) != null ->
            node.takeIf { it.config.getOrNull(SemanticsProperties.Disabled) == null }
        else -> clickable(node.parent)
    }

    fun canTap(text: String): Boolean = nodes().any { it.says(text) && clickable(it) != null }

    fun tap(text: String, last: Boolean = false) {
        await("something to tap: $text") { canTap(text) }
        val found = nodes().filter { it.says(text) }.mapNotNull(::clickable)
        val node = if (last) found.last() else found.first()
        node.config[SemanticsActions.OnClick].action?.invoke()
        turn()
    }

    fun toggles(): Int = nodes().count { it.config.getOrNull(SemanticsProperties.ToggleableState) != null }

    fun switches(): List<ShownSwitch> {
        fun all(node: SemanticsNode): List<SemanticsNode> = listOf(node) + node.children.flatMap(::all)
        return roots().flatMap { root -> all(root.semanticsOwner.rootSemanticsNode).map { it to root.density.density } }
            .filter { (node, _) -> node.config.getOrNull(SemanticsProperties.Role) == Role.Switch }
            .map { (node, density) ->
                val said = node.config.getOrNull(SemanticsProperties.ContentDescription)
                    ?: node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }
                ShownSwitch(
                    said.joinToString(", "),
                    node.config.getOrNull(SemanticsProperties.ToggleableState) == ToggleableState.On,
                    node.config.getOrNull(SemanticsProperties.Disabled) == null,
                    node.touchBoundsInRoot.height / density,
                )
            }
    }

    fun type(text: String) {
        await("a text field") { nodes().any { it.config.getOrNull(SemanticsActions.SetText) != null } }
        nodes().first { it.config.getOrNull(SemanticsActions.SetText) != null }
            .config[SemanticsActions.SetText].action?.invoke(AnnotatedString(text))
        turn()
    }

    fun settle(millis: Long = 600) {
        val end = System.currentTimeMillis() + millis
        while (System.currentTimeMillis() < end) {
            turn()
            Thread.sleep(5)
        }
    }

    fun save(): Map<String, List<Any?>> = registry.performSave()

    fun close() {
        job.cancel()
        recomposer.cancel()
        ShadowDialog.getShownDialogs().forEach { it.dismiss() }
        activity.finish()
    }
}
