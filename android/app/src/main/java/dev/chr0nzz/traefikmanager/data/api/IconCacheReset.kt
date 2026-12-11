package dev.chr0nzz.traefikmanager.data.api

import coil3.ImageLoader
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

object IconCacheReset {
    fun changes(states: Flow<ApiState>): Flow<Unit> =
        states
            .filter { it !is ApiState.Loading }
            .map { state -> (state as? ApiState.Ready)?.let { IconServer(it.baseUrl, it.apiKey) } }
            .distinctUntilChanged()
            .drop(1)
            .map { }

    fun watch(
        scope: CoroutineScope,
        states: Flow<ApiState>,
        loader: () -> ImageLoader,
        io: CoroutineDispatcher = Dispatchers.IO,
    ): Job = scope.launch {
        changes(states).collect {
            val images = loader()
            images.memoryCache?.clear()
            withContext(io) { images.diskCache?.clear() }
        }
    }
}
