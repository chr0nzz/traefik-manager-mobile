package dev.chr0nzz.traefikmanager.data.model

object AgentUrl {
    fun normalize(url: String): String = url.trim().trimEnd('/')

    fun changed(url: String, original: String): Boolean = normalize(url) != normalize(original)
}
