package dev.chr0nzz.traefikmanager

import android.app.Application
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import dagger.hilt.android.HiltAndroidApp
import dev.chr0nzz.traefikmanager.data.api.ApiProvider
import dev.chr0nzz.traefikmanager.data.api.ApiState
import dev.chr0nzz.traefikmanager.data.api.IconCacheReset
import dev.chr0nzz.traefikmanager.data.api.IconCallFactory
import dev.chr0nzz.traefikmanager.data.api.IconServer
import dev.chr0nzz.traefikmanager.di.ApplicationScope
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import okhttp3.OkHttpClient

@HiltAndroidApp
class TmApplication : Application(), SingletonImageLoader.Factory {

    @Inject
    lateinit var okHttpClient: OkHttpClient

    @Inject
    lateinit var apiProvider: ApiProvider

    @Inject
    @field:ApplicationScope
    lateinit var appScope: CoroutineScope

    override fun onCreate() {
        super.onCreate()
        IconCacheReset.watch(appScope, apiProvider.state, { SingletonImageLoader.get(this) })
    }

    override fun newImageLoader(context: PlatformContext): ImageLoader {
        val iconCalls = lazy {
            IconCallFactory(okHttpClient) {
                (apiProvider.state.value as? ApiState.Ready)?.let { IconServer(it.baseUrl, it.apiKey) }
            }
        }
        return ImageLoader.Builder(context)
            .components {
                add(OkHttpNetworkFetcherFactory(callFactory = { iconCalls.value }))
            }
            .build()
    }
}
