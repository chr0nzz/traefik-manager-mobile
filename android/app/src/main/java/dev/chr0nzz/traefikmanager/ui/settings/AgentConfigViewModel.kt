package dev.chr0nzz.traefikmanager.ui.settings

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.chr0nzz.traefikmanager.data.model.AgentConfig
import dev.chr0nzz.traefikmanager.data.model.AgentUrl
import dev.chr0nzz.traefikmanager.data.repo.ServersRepository
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.put
import dev.chr0nzz.traefikmanager.R
import dev.chr0nzz.traefikmanager.data.model.UiText

data class AgentForm(
    val name: String = "",
    val url: String = "",
    val currentApiKey: String = "",
    val traefikApiUrl: String = "",
    val certResolver: String = "",
    val domains: String = "",
    val insecureSkipVerify: Boolean = false,
    val configPath: String = "",
    val staticConfigPath: String = "",
    val backupDir: String = "",
    val backupKeepCount: String = "",
    val acmeJsonPath: String = "",
    val accessLogPath: String = "",
    val pluginsDir: String = "",
    val restartMethod: String = "",
    val traefikContainer: String = "",
    val dockerHost: String = "",
    val signalFilePath: String = "",
    val crowdsecLapiUrl: String = "",
    val crowdsecApiKey: String = "",
    val crowdsecMachineId: String = "",
    val crowdsecMachinePassword: String = "",
    val crowdsecClientCert: String = "",
    val crowdsecClientKey: String = "",
    val crowdsecCaCert: String = "",
    val tmaPort: String = "",
    val tmaRateLimit: String = "",
    val visibleTabs: Map<String, Boolean> = emptyMap(),
)

data class AgentConfigUiState(
    val loading: Boolean = true,
    val saving: Boolean = false,
    val agentName: String = "",
    val form: AgentForm = AgentForm(),
    val crowdsecKeySet: Boolean = false,
    val crowdsecPasswordSet: Boolean = false,
    val needsCurrentKey: Boolean = false,
    val dirty: Boolean = false,
    val saved: Boolean = false,
    val message: UiText? = null,
    val error: UiText? = null,
)

@HiltViewModel
class AgentConfigViewModel @Inject constructor(
    private val serversRepository: ServersRepository,
    savedStateHandle: SavedStateHandle,
) : ViewModel() {

    private val agentId: String = savedStateHandle.get<String>("agentId").orEmpty()

    private val _state = MutableStateFlow(AgentConfigUiState())
    val state: StateFlow<AgentConfigUiState> = _state.asStateFlow()

    private var original = AgentForm()

    init {
        load()
    }

    fun load() {
        _state.update { it.copy(loading = true, error = null) }
        viewModelScope.launch {
            runCatching { serversRepository.config(agentId) }.fold(
                onSuccess = { config ->
                    if (config == null) {
                        _state.update { it.copy(loading = false, error = UiText.of(R.string.agent_error_gone)) }
                        return@fold
                    }
                    original = config.toForm()
                    _state.update {
                        it.copy(
                            loading = false,
                            agentName = config.name,
                            form = original,
                            crowdsecKeySet = config.crowdsecApiKeySet,
                            crowdsecPasswordSet = config.crowdsecMachinePasswordSet,
                            needsCurrentKey = false,
                            dirty = false,
                        )
                    }
                },
                onFailure = { throwable ->
                    _state.update {
                        it.copy(loading = false, error = UiText.failure(throwable, R.string.agent_error_load))
                    }
                },
            )
        }
    }

    fun edit(block: (AgentForm) -> AgentForm) {
        _state.update { current ->
            val edited = block(current.form)
            val needsKey = edited.needsCurrentKey(original)
            val next = if (needsKey) edited else edited.copy(currentApiKey = "")
            current.copy(form = next, needsCurrentKey = needsKey, dirty = next != original, saved = false)
        }
    }

    fun clearCurrentKey() = _state.update { it.copy(form = it.form.copy(currentApiKey = "")) }

    fun toggleTab(tab: String, visible: Boolean) = edit { form ->
        form.copy(visibleTabs = form.visibleTabs + (tab to visible))
    }

    fun consumeMessage() = _state.update { it.copy(message = null) }

    fun save() {
        val form = _state.value.form
        if (form.name.isBlank() || form.url.isBlank()) {
            _state.update { it.copy(message = UiText.of(R.string.agent_error_required)) }
            return
        }
        if (form.needsCurrentKey(original) && form.currentApiKey.isBlank()) {
            _state.update { it.copy(message = UiText.of(R.string.agent_error_current_key)) }
            return
        }
        val changes = form.changesFrom(original)

        if (changes.isEmpty()) {
            _state.update { it.copy(message = UiText.of(R.string.agent_nothing_to_save)) }
            return
        }

        _state.update { it.copy(saving = true) }
        viewModelScope.launch {
            runCatching { serversRepository.update(agentId, changes) }.fold(
                onSuccess = {
                    original = original.copy(url = form.url)
                    edit { it.copy(currentApiKey = "") }
                    _state.update { it.copy(saving = false, saved = true, message = UiText.of(R.string.agent_saved)) }
                    load()
                },
                onFailure = { throwable ->
                    _state.update {
                        it.copy(saving = false, message = UiText.failure(throwable, R.string.agent_error_save))
                    }
                },
            )
        }
    }
}

internal fun AgentForm.needsCurrentKey(original: AgentForm): Boolean = AgentUrl.changed(url, original.url)

internal fun AgentForm.changesFrom(original: AgentForm): Map<String, JsonElement> = buildMap {
    fun text(key: String, value: String, was: String) {
        if (value.trim() != was.trim()) put(key, JsonPrimitive(value.trim()))
    }
    text("name", name, original.name)
    text("url", url, original.url)
    if (needsCurrentKey(original) && currentApiKey.isNotBlank()) {
        put("current_api_key", JsonPrimitive(currentApiKey.trim()))
    }
    text("traefik_api_url", traefikApiUrl, original.traefikApiUrl)
    text("cert_resolver", certResolver, original.certResolver)
    text("config_path", configPath, original.configPath)
    text("static_config_path", staticConfigPath, original.staticConfigPath)
    text("backup_dir", backupDir, original.backupDir)
    text("backup_keep_count", backupKeepCount, original.backupKeepCount)
    text("acme_json_path", acmeJsonPath, original.acmeJsonPath)
    text("access_log_path", accessLogPath, original.accessLogPath)
    text("plugins_dir", pluginsDir, original.pluginsDir)
    text("restart_method", restartMethod, original.restartMethod)
    text("traefik_container", traefikContainer, original.traefikContainer)
    text("docker_host", dockerHost, original.dockerHost)
    text("signal_file_path", signalFilePath, original.signalFilePath)
    text("crowdsec_lapi_url", crowdsecLapiUrl, original.crowdsecLapiUrl)
    text("crowdsec_machine_id", crowdsecMachineId, original.crowdsecMachineId)
    text("crowdsec_client_cert", crowdsecClientCert, original.crowdsecClientCert)
    text("crowdsec_client_key", crowdsecClientKey, original.crowdsecClientKey)
    text("crowdsec_ca_cert", crowdsecCaCert, original.crowdsecCaCert)
    text("tma_port", tmaPort, original.tmaPort)
    text("tma_rate_limit", tmaRateLimit, original.tmaRateLimit)

    if (insecureSkipVerify != original.insecureSkipVerify) {
        put("traefik_insecure_skip_verify", JsonPrimitive(insecureSkipVerify))
    }
    if (domains.trim() != original.domains.trim()) {
        put(
            "domains",
            buildJsonArray {
                domains.split(',').map { it.trim() }.filter { it.isNotEmpty() }.forEach { add(it) }
            },
        )
    }
    if (visibleTabs != original.visibleTabs) {
        put(
            "visible_tabs",
            buildJsonObject { visibleTabs.forEach { (tab, visible) -> put(tab, visible) } },
        )
    }
    if (crowdsecApiKey.isNotBlank()) put("crowdsec_api_key", JsonPrimitive(crowdsecApiKey))
    if (crowdsecMachinePassword.isNotBlank()) {
        put("crowdsec_machine_password", JsonPrimitive(crowdsecMachinePassword))
    }
}

private fun AgentConfig.toForm() = AgentForm(
    name = name,
    url = url,
    traefikApiUrl = traefikApiUrl,
    certResolver = certResolver,
    domains = domains.joinToString(", "),
    insecureSkipVerify = traefikInsecureSkipVerify,
    configPath = configPath,
    staticConfigPath = staticConfigPath,
    backupDir = backupDir,
    backupKeepCount = backupKeepCount,
    acmeJsonPath = acmeJsonPath,
    accessLogPath = accessLogPath,
    pluginsDir = pluginsDir,
    restartMethod = restartMethod,
    traefikContainer = traefikContainer,
    dockerHost = dockerHost,
    signalFilePath = signalFilePath,
    crowdsecLapiUrl = crowdsecLapiUrl,
    crowdsecMachineId = crowdsecMachineId,
    crowdsecClientCert = crowdsecClientCert,
    crowdsecClientKey = crowdsecClientKey,
    crowdsecCaCert = crowdsecCaCert,
    tmaPort = tmaPort,
    tmaRateLimit = tmaRateLimit,
    visibleTabs = visibleTabs,
)
