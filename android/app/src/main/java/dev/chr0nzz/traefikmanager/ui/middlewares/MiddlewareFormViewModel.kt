package dev.chr0nzz.traefikmanager.ui.middlewares

import dev.chr0nzz.traefikmanager.data.model.MiddlewareChoice
import dev.chr0nzz.traefikmanager.data.model.MiddlewareKey
import dev.chr0nzz.traefikmanager.data.model.MiddlewareTwins
import dev.chr0nzz.traefikmanager.data.model.SavedItem
import dev.chr0nzz.traefikmanager.data.model.key
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.chr0nzz.traefikmanager.data.model.ConfigFile
import dev.chr0nzz.traefikmanager.data.model.MiddlewareForm
import dev.chr0nzz.traefikmanager.data.model.MiddlewareProtocol
import dev.chr0nzz.traefikmanager.data.model.MiddlewareTemplate
import dev.chr0nzz.traefikmanager.data.model.MiddlewareTemplates
import dev.chr0nzz.traefikmanager.data.model.MiddlewareWizard
import dev.chr0nzz.traefikmanager.data.model.WizardField
import dev.chr0nzz.traefikmanager.data.model.WizardValues
import dev.chr0nzz.traefikmanager.data.repo.MiddlewaresRepository
import dev.chr0nzz.traefikmanager.data.repo.RoutesRepository
import javax.inject.Inject
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import dev.chr0nzz.traefikmanager.R
import dev.chr0nzz.traefikmanager.data.model.UiText

enum class MiddlewareMode { Wizard, Yaml }

data class MiddlewareFormUiState(
    val closed: Boolean = false,
    val form: MiddlewareForm = MiddlewareForm(),
    val loading: Boolean = false,
    val mode: MiddlewareMode = MiddlewareMode.Yaml,
    val templateId: String = "",
    val templateLabel: UiText? = null,
    val wizardText: Map<String, String> = emptyMap(),
    val wizardToggles: Map<String, Boolean> = emptyMap(),
    val customTemplates: List<MiddlewareTemplate> = emptyList(),
    val traefik38: Boolean = false,
    val configFiles: List<ConfigFile> = emptyList(),
    val canCreateConfigFile: Boolean = false,
    val generating: Boolean = false,
    val generatorError: UiText? = null,
    val saving: Boolean = false,
    val saved: Boolean = false,
    val savedAs: SavedItem? = null,
    val error: UiText? = null,
    val refusals: Int = 0,
) {
    val wizard: MiddlewareWizard? get() = MiddlewareTemplates.byId(templateId)

    val isTcp: Boolean get() = form.protocol == MiddlewareProtocol.Tcp

    val showConfigFile: Boolean get() = configFiles.isNotEmpty() || canCreateConfigFile
}

@HiltViewModel
class MiddlewareFormViewModel @Inject constructor(
    private val middlewaresRepository: MiddlewaresRepository,
    private val routesRepository: RoutesRepository,
) : ViewModel() {

    private val _state = MutableStateFlow(MiddlewareFormUiState())
    val state: StateFlow<MiddlewareFormUiState> = _state.asStateFlow()

    val content = TextFieldState()

    private var editText: String? = null
    private var edited: MiddlewareKey? = null
    private var loadProblem: UiText? = null
    private val server = viewModelScope.async { routesRepository.server() }

    init {
        viewModelScope.launch {
            routesRepository.awaitLeft(server.await())
            _state.update { if (it.saved) it else it.copy(closed = true) }
        }
        viewModelScope.launch {
            val configs = async { runCatching { routesRepository.configs() }.getOrNull() }
            val templates = async { middlewaresRepository.templates() }
            val traefik38 = async { routesRepository.traefik38() }
            val loaded = configs.await()
            val custom = templates.await()
            val supported = traefik38.await()
            _state.update { current ->
                current.copy(
                    configFiles = loaded?.files.orEmpty(),
                    canCreateConfigFile = loaded?.configDirSet ?: false,
                    customTemplates = custom,
                    traefik38 = supported,
                )
            }
        }
    }

    fun load(text: String) {
        if (editText == text) return
        editText = text
        val choice = MiddlewareChoice.decode(text)
        loadProblem = null
        _state.update { it.copy(loading = true) }
        viewModelScope.launch {
            val existing = runCatching { routesRepository.loadOn(server.await()) }
                .getOrNull()
                ?.middlewares
                ?.let(choice::find)
            if (existing == null) {
                val problem = UiText.of(R.string.middlewares_error_load_named, choice.name)
                loadProblem = problem
                refuse(problem)
                _state.update { it.copy(loading = false) }
                return@launch
            }
            edited = existing.key
            val protocol = MiddlewareProtocol.from(existing.type.ifEmpty { "http" })
            content.setTextAndPlaceCursorAtEnd(existing.yaml.trimEnd())
            _state.update { current ->
                current.copy(
                    loading = false,
                    mode = MiddlewareMode.Yaml,
                    templateId = "",
                    templateLabel = null,
                    form = MiddlewareForm(
                        name = existing.name,
                        protocol = protocol,
                        yaml = existing.yaml,
                        configFile = existing.configFile,
                        isEdit = true,
                        originalName = existing.name,
                        originalProtocol = protocol,
                    ),
                )
            }
        }
    }

    fun update(transform: (MiddlewareForm) -> MiddlewareForm) {
        _state.update { it.copy(form = transform(it.form), error = loadProblem) }
    }

    fun setProtocol(protocol: MiddlewareProtocol) {
        _state.update { current ->
            if (protocol == MiddlewareProtocol.Tcp) {
                current.copy(
                    form = current.form.copy(protocol = protocol),
                    mode = MiddlewareMode.Yaml,
                    templateId = "",
                    templateLabel = null,
                    error = loadProblem,
                )
            } else {
                current.copy(form = current.form.copy(protocol = protocol), error = loadProblem)
            }
        }
    }

    fun setMode(mode: MiddlewareMode) {
        if (mode == MiddlewareMode.Yaml) regenerate()
        _state.update { it.copy(mode = mode) }
    }

    fun selectTemplate(id: String) {
        if (id.isEmpty()) {
            _state.update { it.copy(templateId = "", templateLabel = null, mode = MiddlewareMode.Yaml) }
            return
        }
        val custom = _state.value.customTemplates.firstOrNull { "custom:${it.id}" == id }
        if (custom != null) {
            content.setTextAndPlaceCursorAtEnd(custom.yaml)
            _state.update {
                it.copy(
                    templateId = id,
                    templateLabel = UiText.Raw(custom.name),
                    mode = MiddlewareMode.Yaml,
                    error = loadProblem,
                )
            }
            return
        }
        val wizard = MiddlewareTemplates.byId(id) ?: return
        val text = wizard.fields.mapNotNull { field ->
            when (field) {
                is WizardField.Text -> field.key to field.default
                is WizardField.Lines -> field.key to field.default
                is WizardField.Choice -> field.key to field.default
                is WizardField.Toggle -> null
            }
        }.toMap()
        val toggles = wizard.fields.filterIsInstance<WizardField.Toggle>().associate { it.key to it.default }
        val yaml = wizard.build(WizardValues(text, toggles, wizard.fields))
        content.setTextAndPlaceCursorAtEnd(yaml)
        _state.update {
            it.copy(
                templateId = id,
                templateLabel = wizard.label,
                mode = MiddlewareMode.Wizard,
                wizardText = text,
                wizardToggles = toggles,
                error = loadProblem,
            )
        }
    }

    fun setWizardText(key: String, value: String) {
        _state.update { it.copy(wizardText = it.wizardText + (key to value), error = loadProblem) }
        regenerate()
    }

    fun setWizardToggle(key: String, value: Boolean) {
        _state.update { it.copy(wizardToggles = it.wizardToggles + (key to value), error = loadProblem) }
        regenerate()
    }

    fun generateBasicAuthEntry(username: String, password: String) =
        generateEntry { middlewaresRepository.htpasswdEntry(username, password) }

    fun generateDigestEntry(username: String, password: String, realm: String) =
        generateEntry { middlewaresRepository.digestEntry(username, password, realm) }

    private fun generateEntry(block: suspend () -> String) {
        _state.update { it.copy(generating = true, generatorError = null) }
        viewModelScope.launch {
            runCatching { block() }.fold(
                onSuccess = { entry ->
                    _state.update { current ->
                        val existing = current.wizardText["users"].orEmpty().trimEnd()
                        val next = if (existing.isBlank()) entry else "$existing\n$entry"
                        current.copy(
                            generating = false,
                            wizardText = current.wizardText + ("users" to next),
                        )
                    }
                    regenerate()
                },
                onFailure = { throwable ->
                    _state.update {
                        it.copy(
                            generating = false,
                            generatorError = UiText.failure(throwable, R.string.middlewares_error_generate),
                        )
                    }
                },
            )
        }
    }

    private fun regenerate() {
        val current = _state.value
        if (current.isTcp) return
        val wizard = current.wizard ?: return
        val values = WizardValues(current.wizardText, current.wizardToggles, wizard.fields)
        content.setTextAndPlaceCursorAtEnd(wizard.build(values))
    }

    private fun refuse(problem: UiText) {
        _state.update { it.copy(saving = false, error = problem, refusals = it.refusals + 1) }
    }

    fun save() {
        if (_state.value.saving || _state.value.saved) return
        if (editText != null && !_state.value.form.isEdit) {
            loadProblem?.let(::refuse)
            return
        }
        if (_state.value.mode == MiddlewareMode.Wizard) regenerate()
        val form = _state.value.form.copy(yaml = content.text.toString())
        val problem = validate(form)
        if (problem != null) {
            _state.update { it.copy(form = form) }
            refuse(problem)
            return
        }
        _state.update { it.copy(saving = true, error = null, form = form) }
        viewModelScope.launch {
            runCatching { middlewaresRepository.save(form, edited, server.await()) }.fold(
                onSuccess = {
                    val type = MiddlewareTwins.blockType(form.yaml) ?: form.protocol.wire
                    val item = SavedItem(form.name.trim(), type, form.configFile)
                    _state.update { it.copy(saving = false, saved = !it.closed, savedAs = item) }
                },
                onFailure = { refuse(UiText.failure(it, R.string.middlewares_error_save)) },
            )
        }
    }

    private fun validate(form: MiddlewareForm): UiText? {
        val current = _state.value
        if (current.showConfigFile && form.configFile.isBlank()) {
            return UiText.of(R.string.middlewares_error_no_file)
        }
        if (current.mode == MiddlewareMode.Wizard) {
            val wizardProblem = when (current.templateId) {
                "basicAuth", "digestAuth" ->
                    UiText.of(R.string.middlewares_error_no_user).takeIf { current.wizardText["users"].isNullOrBlank() }
                "forwardAuth", "forwardAuthAuthentik", "forwardAuthAuthelia" ->
                    UiText.of(R.string.middlewares_error_no_address).takeIf { current.wizardText["address"].isNullOrBlank() }
                "forwardAuthGatekeeper" ->
                    UiText.of(R.string.middlewares_error_no_gatekeeper).takeIf { current.wizardText["url"].isNullOrBlank() }
                else -> MiddlewareTemplates.problem(current.templateId, current.wizardText, current.wizardToggles)
            }
            if (wizardProblem != null) return wizardProblem
        }
        return form.validationError
    }
}
