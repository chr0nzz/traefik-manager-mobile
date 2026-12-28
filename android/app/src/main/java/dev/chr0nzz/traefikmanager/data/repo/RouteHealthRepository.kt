package dev.chr0nzz.traefikmanager.data.repo

import dev.chr0nzz.traefikmanager.data.api.ApiState
import dev.chr0nzz.traefikmanager.data.model.fail
import dev.chr0nzz.traefikmanager.R
import dev.chr0nzz.traefikmanager.data.api.ApiProvider
import dev.chr0nzz.traefikmanager.data.model.RouteHealthSettings
import dev.chr0nzz.traefikmanager.data.model.RouteHealthSnapshot
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import retrofit2.HttpException

@Singleton
class RouteHealthRepository @Inject constructor(
    private val apiProvider: ApiProvider,
    private val serverScope: ServerScope,
) {

    private val _snapshot = MutableStateFlow<RouteHealthSnapshot?>(null)
    val snapshot: StateFlow<RouteHealthSnapshot?> = _snapshot.asStateFlow()

    private val _supported = MutableStateFlow<Boolean?>(null)
    val supported: StateFlow<Boolean?> = _supported.asStateFlow()

    init {
        serverScope.onServerChanged {
            _snapshot.value = null
            _supported.value = null
        }
    }

    suspend fun refresh(): RouteHealthSnapshot? = refresh(apiProvider.ready())

    suspend fun refresh(on: ApiState.Ready): RouteHealthSnapshot? = try {
        on.api.routeHealth(agentId = on.agentId)
            .takeIf { apiProvider.isOn(on) }
            ?.also {
                _snapshot.value = it
                _supported.value = true
            }
    } catch (exception: HttpException) {
        if (exception.code() == 404 && apiProvider.isOn(on)) _supported.value = false
        null
    } catch (exception: Exception) {
        null
    }

    suspend fun save(enabled: Boolean, interval: Int): RouteHealthSettings {
        val response = try {
            apiProvider.apiFor(null).saveRouteHealth(RouteHealthSettings(enabled, interval))
        } catch (exception: HttpException) {
            throw InUse.from(exception, R.string.route_checks_error_save)
        }
        if (!response.ok) fail(response.error, R.string.route_checks_error_save)
        _snapshot.value = _snapshot.value?.copy(enabled = response.enabled, interval = response.interval)
        return RouteHealthSettings(response.enabled, response.interval)
    }
}
