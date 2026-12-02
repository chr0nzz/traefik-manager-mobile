package dev.chr0nzz.traefikmanager.data.model

object Traefik38 {
    private val semver = Regex("""(\d+)\.(\d+)\.(\d+)""")

    fun traefik(version: String?): Boolean = atLeast(version, 3, 8)

    fun supported(traefikVersion: String?, managerVersion: String?): Boolean =
        traefik(traefikVersion) && atLeast(managerVersion, 1, 16)

    fun timeouts(read: String?, write: String?): Pair<String, String>? {
        val r = read.orEmpty().trim()
        val w = write.orEmpty().trim()
        if (r.isEmpty() && w.isEmpty()) return null
        return r.ifEmpty { "-" } to w.ifEmpty { "-" }
    }

    private fun atLeast(version: String?, major: Int, minor: Int): Boolean {
        val parts = semver.find(version.orEmpty())?.groupValues?.drop(1)?.mapNotNull { it.toIntOrNull() } ?: return false
        if (parts.size < 3) return false
        return parts[0] > major || (parts[0] == major && parts[1] >= minor)
    }
}

data class Route38Form(
    val routerRead: String = "",
    val routerWrite: String = "",
    val backendRead: String = "",
    val backendWrite: String = "",
    val certNames: String = "",
    val routerShown: Boolean = false,
    val backendShown: Boolean = false,
) {
    companion object {
        fun of(route: Route?, supported: Boolean): Route38Form {
            val names = route?.peerCertSans.orEmpty()
            val router = listOf(route?.routerReadTimeout, route?.routerWriteTimeout)
            val backend = listOf(route?.backendReadTimeout, route?.backendWriteTimeout)
            return Route38Form(
                routerRead = router[0].orEmpty(),
                routerWrite = router[1].orEmpty(),
                backendRead = backend[0].orEmpty(),
                backendWrite = backend[1].orEmpty(),
                certNames = names.joinToString("\n"),
                routerShown = supported || router.any { !it.isNullOrEmpty() },
                backendShown = supported || names.isNotEmpty() || backend.any { !it.isNullOrEmpty() },
            )
        }
    }
}
