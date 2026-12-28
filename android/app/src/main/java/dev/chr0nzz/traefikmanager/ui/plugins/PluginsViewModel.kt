package dev.chr0nzz.traefikmanager.ui.plugins

import dev.chr0nzz.traefikmanager.data.model.PluginInstallResponse
import dev.chr0nzz.traefikmanager.data.repo.ServersRepository
import dev.chr0nzz.traefikmanager.data.api.ApiState
import androidx.compose.foundation.text.input.TextFieldState
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.chr0nzz.traefikmanager.data.model.MiddlewareDef
import dev.chr0nzz.traefikmanager.data.model.PluginEntry
import dev.chr0nzz.traefikmanager.data.model.PluginUsage
import dev.chr0nzz.traefikmanager.data.model.PluginVersions
import dev.chr0nzz.traefikmanager.data.repo.ServerScope
import dev.chr0nzz.traefikmanager.data.repo.PluginsRepository
import dev.chr0nzz.traefikmanager.data.repo.StaticConfigRepository
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import dev.chr0nzz.traefikmanager.R
import dev.chr0nzz.traefikmanager.data.model.UiText

data class PluginsUiState(
    val server: ApiState.Ready? = null,
    val loading: Boolean = true,
    val refreshing: Boolean = false,
    val plugins: List<PluginEntry> = emptyList(),
    val usage: Map<String, Int> = emptyMap(),
    val middlewares: List<MiddlewareDef> = emptyList(),
    val query: String = "",
    val serverError: String? = null,
    val loadError: UiText? = null,
    val canManage: Boolean = false,
    val installing: PluginInstall? = null,
    val editing: PluginEdit? = null,
    val pendingDelete: PluginEntry? = null,
    val formError: UiText? = null,
    val busy: Boolean = false,
    val restartPending: Boolean = false,
    val restartDetail: UiText? = null,
    val restarting: Boolean = false,
    val message: UiText? = null,
    val updates: Map<String, String> = emptyMap(),
) {
    val visible: List<PluginEntry>
        get() {
            val needle = query.trim().lowercase()
            if (needle.isEmpty()) return plugins
            return plugins.filter {
                it.name.lowercase().contains(needle) || it.moduleName.lowercase().contains(needle)
            }
        }

    fun usageFor(name: String): Int = usage[name] ?: 0

    fun usersOf(name: String): List<MiddlewareDef> = PluginUsage.usersOf(name, middlewares)
}

data class PluginInstall(
    val staticYaml: String = DEFAULT_STATIC_SNIPPET,
    val middlewareYaml: String = DEFAULT_MIDDLEWARE_SNIPPET,
    val middlewareFile: String = "",
)

data class PluginEdit(
    val oldName: String,
    val name: String,
    val moduleName: String,
    val version: String,
)

const val DEFAULT_STATIC_SNIPPET = """experimental:
  plugins:
    myPlugin:
      moduleName: github.com/author/plugin
      version: v0.1.0"""

const val DEFAULT_MIDDLEWARE_SNIPPET = """http:
  middlewares:
    my-myPlugin:
      plugin:
        myPlugin:
          setting: value"""

@HiltViewModel
class PluginsViewModel @Inject constructor(
    private val repository: PluginsRepository,
    private val staticConfig: StaticConfigRepository,
    private val servers: ServersRepository,
    private val serverScope: ServerScope,
) : ViewModel() {

    private val _state = MutableStateFlow(PluginsUiState())
    val state: StateFlow<PluginsUiState> = _state.asStateFlow()

    val queryState = TextFieldState()

    init {
        load(initial = true)
        watchServerChanges()
    }

    fun refresh() = load(initial = false)

    fun onQueryChange(value: String) = _state.update { it.copy(query = value) }

    private fun load(initial: Boolean) {
        _state.update { it.copy(loading = initial && it.plugins.isEmpty(), refreshing = !initial, loadError = null) }
        viewModelScope.launch {
            val server = staticConfig.server()
            _state.update { it.copy(server = server) }
            val manageable = staticConfig.manageable()
            runCatching { repository.load() }.fold(
                onSuccess = { snapshot ->
                    val catalog = if (snapshot.plugins.isEmpty()) emptyMap() else staticConfig.catalog()
                    _state.update {
                        if (it.server?.place != server.place) return@update it
                        it.copy(
                            loading = false,
                            refreshing = false,
                            canManage = manageable,
                            updates = PluginVersions.updates(snapshot.plugins, catalog),
                            plugins = snapshot.plugins,
                            usage = snapshot.usage,
                            middlewares = snapshot.middlewares,
                            serverError = snapshot.error,
                            loadError = null,
                        )
                    }
                },
                onFailure = { throwable ->
                    _state.update {
                        it.copy(
                            loading = false,
                            refreshing = false,
                            loadError = UiText.failure(throwable, R.string.plugins_error_load),
                        )
                    }
                },
            )
        }
    }

    private fun watchServerChanges() {
        viewModelScope.launch {
            serverScope.generation.drop(1).collect {
                _state.value = PluginsUiState()
                load(initial = true)
            }
        }
    }

    fun startInstall() = _state.update { it.copy(installing = PluginInstall(), formError = null) }

    fun onInstallChange(value: PluginInstall) = _state.update { it.copy(installing = value) }

    fun cancelInstall() = _state.update { it.copy(installing = null, formError = null) }

    fun startEdit(plugin: PluginEntry) = _state.update {
        it.copy(
            editing = PluginEdit(
                oldName = plugin.name,
                name = plugin.name,
                moduleName = plugin.moduleName,
                version = plugin.version,
            ),
            formError = null,
        )
    }

    fun onEditChange(value: PluginEdit) = _state.update { it.copy(editing = value) }

    fun cancelEdit() = _state.update { it.copy(editing = null, formError = null) }

    fun askDelete(plugin: PluginEntry?) = _state.update { it.copy(pendingDelete = plugin) }

    fun consumeMessage() = _state.update { it.copy(message = null) }

    fun dismissRestart() = _state.update { it.copy(restartPending = false) }

    fun install() {
        val draft = _state.value.installing ?: return
        val on = _state.value.server ?: return
        if (_state.value.busy) return
        if (draft.staticYaml.isBlank()) {
            _state.update { it.copy(formError = UiText.of(R.string.plugins_error_no_snippet)) }
            return
        }
        _state.update { it.copy(busy = true, formError = null) }
        viewModelScope.launch {
            val result = runCatching {
                staticConfig.install(
                    staticYaml = draft.staticYaml,
                    middlewareYaml = draft.middlewareYaml,
                    middlewareFile = draft.middlewareFile.trim(),
                    on = on,
                )
            }.getOrElse { throwable ->
                val reason = UiText.failure(throwable, R.string.plugins_error_install)
                if (!onScreen(on)) return@launch announce(on, reason)
                _state.update { it.copy(busy = false, formError = reason) }
                return@launch
            }
            if (!onScreen(on)) return@launch announce(on, outcome(result))
            if (result.ok) {
                _state.update {
                    it.copy(
                        busy = false,
                        installing = null,
                        restartPending = true,
                        restartDetail = outcome(result),
                        message = result.warning?.let(UiText::Raw),
                    )
                }
                load(initial = false)
            } else {
                _state.update {
                    it.copy(busy = false, formError = outcome(result))
                }
            }
        }
    }

    private fun onScreen(server: ApiState.Ready): Boolean = _state.value.server?.place == server.place

    private suspend fun announce(server: ApiState.Ready, result: UiText) {
        val name = servers.servers(probeHealth = false).firstOrNull { it.id == server.agentId }?.label
            ?: UiText.Raw(server.baseUrl)
        _state.update { it.copy(message = UiText.join(listOf(name, result), ": ")) }
    }

    private fun outcome(result: PluginInstallResponse): UiText {
        val names = result.plugins.joinToString(", ")
        val wrote = result.middlewareFile
        return when {
            !result.ok -> UiText.messageOr(result.error, R.string.plugins_error_install)
            wrote.isNullOrBlank() -> UiText.plural(R.plurals.plugins_installed, result.plugins.size, names)
            else -> UiText.plural(R.plurals.plugins_installed_with_middleware, result.plugins.size, names, wrote)
        }
    }

    fun saveEdit() {
        val draft = _state.value.editing ?: return
        val on = _state.value.server ?: return
        if (_state.value.busy) return
        if (draft.name.isBlank() || draft.moduleName.isBlank() || draft.version.isBlank()) {
            _state.update { it.copy(formError = UiText.of(R.string.plugins_error_required)) }
            return
        }
        _state.update { it.copy(busy = true, formError = null) }
        viewModelScope.launch {
            runCatching {
                staticConfig.savePlugin(
                    name = draft.name.trim(),
                    oldName = draft.oldName,
                    moduleName = draft.moduleName.trim(),
                    version = draft.version.trim(),
                    on = on,
                )
            }.fold(
                onSuccess = {
                    _state.update {
                        it.copy(
                            busy = false,
                            editing = null,
                            message = UiText.of(R.string.plugins_saved),
                        )
                    }
                    load(initial = false)
                },
                onFailure = { throwable ->
                    _state.update { it.copy(busy = false, formError = UiText.failure(throwable, R.string.common_error_save)) }
                },
            )
        }
    }

    fun delete(plugin: PluginEntry) {
        val on = _state.value.server ?: return
        if (_state.value.busy) return
        _state.update { it.copy(pendingDelete = null, busy = true) }
        viewModelScope.launch {
            runCatching { staticConfig.removePlugin(plugin.name, on) }.fold(
                onSuccess = {
                    _state.update {
                        it.copy(busy = false, message = UiText.of(R.string.plugins_removed))
                    }
                    load(initial = false)
                },
                onFailure = { throwable ->
                    _state.update { it.copy(busy = false, message = UiText.failure(throwable, R.string.common_error_save)) }
                },
            )
        }
    }

    fun restart() {
        val on = _state.value.server ?: return
        _state.update { it.copy(restarting = true) }
        viewModelScope.launch {
            runCatching { staticConfig.restart(on) }.fold(
                onSuccess = {
                    _state.update {
                        it.copy(restarting = false, restartPending = false, message = UiText.of(R.string.common_traefik_restarted))
                    }
                },
                onFailure = { throwable ->
                    _state.update {
                        it.copy(restarting = false, message = UiText.failure(throwable, R.string.common_error_restart))
                    }
                },
            )
        }
    }
}
