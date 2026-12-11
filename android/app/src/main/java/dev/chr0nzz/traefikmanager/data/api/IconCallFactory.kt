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
        .addInterceptor(IconBodyLimit(MAX_ICON_BYTES))
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    private val keyedClient = base.newBuilder()
        .addInterceptor(IconBodyLimit(MAX_ICON_BYTES))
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
        const val MAX_ICON_BYTES = 2L * 1024 * 1024

        fun keyFor(url: HttpUrl, server: IconServer?): String? {
            val key = server?.apiKey?.takeIf { it.isNotEmpty() } ?: return null
            val base = server.baseUrl.toHttpUrlOrNull() ?: return null
            val same = url.scheme == base.scheme &&
                url.host.equals(base.host, ignoreCase = true) &&
                url.port == base.port
            return if (same && underBasePath(url, base)) key else null
        }

        private fun segments(url: HttpUrl): List<String>? {
            val all = url.encodedPathSegments
            val parts = if (all.lastOrNull() == "") all.dropLast(1) else all
            return if (parts.any { it.isEmpty() }) null else parts
        }

        private fun underBasePath(url: HttpUrl, base: HttpUrl): Boolean {
            if (url.pathSegments.any { it == "." || it == ".." || it.contains('/') || it.contains('\\') }) return false
            val prefix = segments(base) ?: return false
            val path = segments(url) ?: return false
            return path.size >= prefix.size && path.subList(0, prefix.size) == prefix
        }
    }
}
