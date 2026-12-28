package dev.chr0nzz.traefikmanager.ui.routes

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
)

@HiltViewModel
class RouteRawViewModel @Inject constructor(
    private val repository: RoutesRepository,
) : ViewModel() {

    private val _state = MutableStateFlow(RouteRawUiState())
    val state: StateFlow<RouteRawUiState> = _state.asStateFlow()

    val content = TextFieldState()

    private var routeId: String = ""
    private var loadedFor: String? = null
    private var fingerprints = JsonObject(emptyMap())
    private var pending: RawRouteSave? = null
    private var attempts = 0

    fun load(id: String) {
        if (loadedFor == id) return
        loadedFor = id
        routeId = id
        _state.update { it.copy(loading = true, loadError = null, error = null) }
        viewModelScope.launch {
            runCatching { repository.rawYaml(id) }.fold(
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

    fun save() {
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
        pending = save
        attempts++
        _state.update { it.copy(saving = true, error = null, question = null) }
        viewModelScope.launch {
            runCatching { repository.saveRawYaml(routeId, save) }.fold(
                onSuccess = { question ->
                    _state.update {
                        when {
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
