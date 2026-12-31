package dev.chr0nzz.traefikmanager.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import kotlin.reflect.KProperty

data class Placed<T>(val place: String?, val value: T)

class ServerBound<T>(
    private val place: String?,
    private val empty: T,
    private val held: MutableState<Placed<T>>,
) {
    operator fun getValue(owner: Any?, property: KProperty<*>): T =
        held.value.takeIf { place != null && it.place == place }?.value ?: empty

    operator fun setValue(owner: Any?, property: KProperty<*>, value: T) {
        held.value = Placed(place, value)
    }
}

@Suppress("UNCHECKED_CAST")
private fun <T : Any> placedSaver(): Saver<Placed<T>, Any> = listSaver(
    save = { listOf(it.place.orEmpty(), it.value) },
    restore = { (place, value) -> Placed((place as String).ifEmpty { null }, value as T) },
)

@Composable
fun <T : Any> rememberOnServer(place: String?, empty: T): ServerBound<T> {
    val held = rememberSaveable(stateSaver = placedSaver<T>()) { mutableStateOf(Placed(null, empty)) }
    SideEffect {
        val from = held.value.place
        if (place != null && from != null && from != place) held.value = Placed(null, empty)
    }
    return ServerBound(place, empty, held)
}
