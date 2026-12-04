package dev.chr0nzz.traefikmanager.ui.settings

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.chr0nzz.traefikmanager.data.api.ApiProvider
import dev.chr0nzz.traefikmanager.data.model.ApiKeyEntry
import dev.chr0nzz.traefikmanager.data.model.ConfirmAction
import dev.chr0nzz.traefikmanager.data.model.ConfirmRefusal
import dev.chr0nzz.traefikmanager.data.model.Confirmation
import dev.chr0nzz.traefikmanager.data.model.GenerateKeyRequest
import dev.chr0nzz.traefikmanager.data.model.confirmed
import dev.chr0nzz.traefikmanager.data.model.RevokeKeyRequest
import javax.inject.Inject
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.booleanOrNull
import dev.chr0nzz.traefikmanager.R
import dev.chr0nzz.traefikmanager.data.model.UiText

data class AuthStatus(
    val authEnabled: Boolean = false,
    val noAuth: Boolean = false,
    val hasPassword: Boolean = false,
    val envForced: Boolean = false,
    val oidcEnabled: Boolean = false,
    val oidcActive: Boolean = false,
    val otpEnabled: Boolean = false,
)

data class AuthSettingsUiState(
    val loading: Boolean = true,
    val keys: List<ApiKeyEntry> = emptyList(),
    val status: AuthStatus = AuthStatus(),
    val otpEnabled: Boolean = false,
    val busy: Boolean = false,
    val issuedKey: String? = null,
    val message: UiText? = null,
    val error: UiText? = null,
    val confirmPrompt: ConfirmPrompt? = null,
)

@HiltViewModel
class AuthSettingsViewModel @Inject constructor(
    private val apiProvider: ApiProvider,
    private val settingsRepository: dev.chr0nzz.traefikmanager.data.repo.ManagerSettingsRepository,
) : ViewModel() {

    private val _state = MutableStateFlow(AuthSettingsUiState())
    val state: StateFlow<AuthSettingsUiState> = _state.asStateFlow()

    private val gate = ConfirmGate<Unit>()

    init {
        load()
    }

    fun load() {
        _state.update { it.copy(loading = it.keys.isEmpty(), error = null) }
        viewModelScope.launch {
            runCatching {
                coroutineScope {
                    val api = apiProvider.api()
                    val keys = async { api.apiKeyStatus() }
                    val settings = async { runCatching { settingsRepository.raw() }.getOrNull() }
                    keys.await() to settings.await()
                }
            }.fold(
                onSuccess = { (keyStatus, settings) ->
                    gate.capability = keyStatus.confirm
                    val status = settings?.let { raw ->
                        AuthStatus(
                            authEnabled = raw.flag("auth_enabled"),
                            noAuth = raw.flag("no_auth"),
                            hasPassword = raw.flag("has_password"),
                            envForced = raw.flag("auth_env_forced"),
                            oidcEnabled = raw.flag("oidc_enabled"),
                            oidcActive = raw.flag("oidc_active"),
                            otpEnabled = raw.flag("otp_enabled"),
                        )
                    }
                    _state.update {
                        it.copy(
                            loading = false,
                            keys = keyStatus.keys,
                            status = status ?: it.status,
                            otpEnabled = status?.otpEnabled ?: it.otpEnabled,
                        )
                    }
                },
                onFailure = { throwable ->
                    gate.capability = null
                    _state.update {
                        it.copy(loading = false, error = UiText.failure(throwable, R.string.auth_error_load))
                    }
                },
            )
        }
    }

    fun generateKey(deviceName: String) {
        val block: suspend (Confirmation?) -> Unit = { confirmation ->
            val request = GenerateKeyRequest(
                deviceName = deviceName.trim().take(50),
                confirmPassword = confirmation?.password,
                confirmOtp = confirmation?.otp,
            )
            val response = confirmed(R.string.auth_error_create) { apiProvider.api().generateApiKey(request) }
            if (!response.ok || response.key == null) error(response.error.orEmpty())
            _state.update { it.copy(issuedKey = response.key) }
        }
        val prompt = gate.start(ConfirmAction.APIKEY_CREATE, block)
        if (prompt != null) {
            _state.update { it.copy(confirmPrompt = prompt) }
        } else {
            run(R.string.auth_key_created, R.string.auth_error_create) { block(null) }
        }
    }

    fun confirm(password: String, code: String) {
        val (block, confirmation) = gate.take(password, code) ?: return
        _state.update { it.copy(confirmPrompt = null) }
        run(R.string.auth_key_created, R.string.auth_error_create) { block(confirmation) }
    }

    fun cancelConfirm() {
        gate.clear()
        _state.update { it.copy(confirmPrompt = null) }
    }

    fun revokeKey(entry: ApiKeyEntry) = run(R.string.auth_key_revoked, R.string.auth_error_revoke) {
        val response = apiProvider.api().revokeApiKey(RevokeKeyRequest(entry.preview))
        if (!response.worked) error(response.error.orEmpty())
    }

    fun revokeSessions() = run(R.string.auth_sessions_revoked, R.string.auth_error_sessions) {
        val response = apiProvider.api().revokeSessions()
        if (!response.worked) error(response.error.orEmpty())
    }

    fun dismissKey() = _state.update { it.copy(issuedKey = null) }

    fun consumeMessage() = _state.update { it.copy(message = null) }

    private fun run(@StringRes success: Int, @StringRes failure: Int, block: suspend () -> Unit) {
        _state.update { it.copy(busy = true) }
        viewModelScope.launch {
            runCatching { block() }.fold(
                onSuccess = {
                    gate.clear()
                    _state.update { it.copy(busy = false, message = UiText.of(success)) }
                    load()
                },
                onFailure = { throwable ->
                    val prompt = (throwable as? ConfirmRefusal)?.let(gate::refused)
                    _state.update {
                        if (prompt != null) {
                            it.copy(busy = false, confirmPrompt = prompt)
                        } else {
                            it.copy(busy = false, message = UiText.failure(throwable, failure))
                        }
                    }
                },
            )
        }
    }
}

private fun kotlinx.serialization.json.JsonObject.flag(key: String): Boolean {
    val element = this[key] ?: return false
    val primitive = element as? kotlinx.serialization.json.JsonPrimitive ?: return false
    primitive.booleanOrNull?.let { return it }
    return primitive.content.lowercase() in setOf("true", "1", "yes", "on")
}
