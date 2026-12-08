package dev.chr0nzz.traefikmanager.data.api

import coil3.ImageLoader
import coil3.PlatformContext
import coil3.annotation.ExperimentalCoilApi
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.serviceLoaderEnabled
import coil3.svg.SvgDecoder
import com.caverock.androidsvg.SVG
import okhttp3.Call

object IconImageLoader {

    @OptIn(ExperimentalCoilApi::class)
    fun build(context: PlatformContext, calls: () -> Call.Factory): ImageLoader {
        SVG.setInternalEntitiesEnabled(false)
        return ImageLoader.Builder(context)
            .serviceLoaderEnabled(false)
            .components {
                add(OkHttpNetworkFetcherFactory(callFactory = calls))
                add(SvgDecoder.Factory(parser = SvgGuard.parser))
            }
            .build()
    }
}
