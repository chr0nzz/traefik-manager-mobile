package dev.chr0nzz.traefikmanager.data.api

import okhttp3.Call
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request

data class IconServer(val baseUrl: String, val apiKey: String?)

class IconCallFactory(
    base: OkHttpClient,
    private val server: () -> IconServer?,
) : Call.Factory {

    private val publicClient = base.newBuilder()
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    private val keyedClient = base.newBuilder()
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    override fun newCall(request: Request): Call {
        val key = keyFor(request.url, server()) ?: return publicClient.newCall(request)
        return keyedClient.newCall(
            request.newBuilder()
                .header("X-Api-Key", key)
                .header("X-Requested-With", "fetch")
                .build(),
        )
    }

    companion object {
        fun keyFor(url: HttpUrl, server: IconServer?): String? {
            val key = server?.apiKey?.takeIf { it.isNotEmpty() } ?: return null
            val base = server.baseUrl.toHttpUrlOrNull() ?: return null
            val same = url.scheme == base.scheme &&
                url.host.equals(base.host, ignoreCase = true) &&
                url.port == base.port
            return if (same) key else null
        }
    }
}
