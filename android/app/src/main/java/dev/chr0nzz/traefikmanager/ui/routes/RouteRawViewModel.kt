package dev.chr0nzz.traefikmanager.ui.routes

import dev.chr0nzz.traefikmanager.data.api.ApiState
import dev.chr0nzz.traefikmanager.data.model.RouteKey
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.chr0nzz.traefikmanager.data.model.RawRouteSave
import dev.chr0nzz.traefikmanager.data.model.RawSaveQuestion
import dev.chr0nzz.traefikmanager.data.repo.RoutesRepository
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import dev.chr0nzz.traefikmanager.R
import dev.chr0nzz.traefikmanager.data.model.UiText

data class RouteRawUiState(
    val loading: Boolean = true,
    val saving: Boolean = false,
    val saved: Boolean = false,
    val configFile: String = "",
    val proto: String = "",
    val loadError: UiText? = null,
    val error: UiText? = null,
    val question: RawSaveQuestion? = null,
    val closed: Boolean = false,
)

@HiltViewModel
class RouteRawViewModel @Inject constructor(
    private val repository: RoutesRepository,
) : ViewModel() {

    private val _state = MutableStateFlow(RouteRawUiState())
    val state: StateFlow<RouteRawUiState> = _state.asStateFlow()

    val content = TextFieldState()

    private var asked: RouteKey? = null
    private var route: RouteKey? = null
    private var server: ApiState.Ready? = null
    private var fingerprints = JsonObject(emptyMap())
    private var pending: RawRouteSave? = null
    private var attempts = 0

    private val RouteKey.name: String get() = id.substringAfter("::")

    fun load(key: RouteKey) {
        if (asked == key && _state.value.loadError == null) return
        asked = key
        _state.update { it.copy(loading = true, loadError = null, error = null) }
        viewModelScope.launch {
            val on = bound()
            runCatching { repository.named(key, on).let { route = it; repository.rawYaml(it, it.name, on) } }.fold(
                onSuccess = { raw ->
                    content.setTextAndPlaceCursorAtEnd(raw.raw)
                    fingerprints = raw.fingerprints
                    _state.update {
                        it.copy(loading = false, configFile = raw.configFile, proto = raw.proto)
                    }
                },
                onFailure = { throwable ->
                    _state.update {
                        it.copy(loading = false, loadError = UiText.failure(throwable, R.string.routes_raw_error_load))
                    }
                },
            )
        }
    }

    private suspend fun bound(): ApiState.Ready = server ?: repository.server().also { on ->
        server = on
        viewModelScope.launch {
            repository.awaitLeft(on)
            _state.update { if (it.saved) it else it.copy(closed = true, question = null) }
        }
    }

    fun save() {
        if (_state.value.saving || _state.value.loading) return
        val text = content.text.toString()
        if (text.isBlank()) {
            _state.update { it.copy(error = UiText.of(R.string.routes_raw_error_empty)) }
            return
        }
        attempts = 0
        send(RawRouteSave(content = text, fingerprints = fingerprints))
    }

    fun confirm() {
        val save = pending ?: return
        when (_state.value.question) {
            is RawSaveQuestion.Copy -> send(save.copy(applyRename = true))
            is RawSaveQuestion.Shared -> send(save.copy(applyShared = true))
            null -> Unit
        }
    }

    fun cancelQuestion() {
        pending = null
        _state.update { it.copy(saving = false, question = null) }
    }

    private fun send(save: RawRouteSave) {
        val key = route ?: return
        val on = server ?: return
        pending = save
        attempts++
        _state.update { it.copy(saving = true, error = null, question = null) }
        viewModelScope.launch {
            runCatching { repository.saveRawYaml(key, key.name, save, on) }.fold(
                onSuccess = { question ->
                    _state.update {
                        when {
                            it.closed -> it.copy(saving = false)
                            question == null -> it.copy(saving = false, saved = true)
                            attempts < MAX_ATTEMPTS -> it.copy(question = question)
                            else -> it.copy(saving = false, error = UiText.of(R.string.routes_raw_error_save))
                        }
                    }
                },
                onFailure = { throwable ->
                    _state.update {
                        it.copy(saving = false, error = UiText.failure(throwable, R.string.routes_raw_error_save))
                    }
                },
            )
        }
    }

    private companion object {
        const val MAX_ATTEMPTS = 3
    }
}
