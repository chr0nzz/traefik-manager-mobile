package dev.chr0nzz.traefikmanager.data.model

object ServerRules {

    private val VERSION = Regex("""v?(\d+)\.(\d+)\.(\d+)(?:[-+].*)?""")

    private val TYPE_FIELD = Regex("""^\s+originalProtocol:""", RegexOption.MULTILINE)

    private val DESCRIBED_VERSION = Regex("""^info:[ \t]*\n(?:[ \t]+[^\n]*\n)*?[ \t]+version:[ \t]*(\S+)[ \t]*$""", RegexOption.MULTILINE)

    fun knowsRouteType(description: String?, hostVersion: String?): Boolean =
        description != null && !hostVersion.isNullOrBlank() &&
            TYPE_FIELD.containsMatchIn(description) &&
            DESCRIBED_VERSION.find(description)?.groupValues?.get(1) == hostVersion

    private fun atLeast(version: String?, major: Int, minor: Int, patch: Int): Boolean {
        val (a, b, c) = version?.trim()?.let(VERSION::matchEntire)?.destructured ?: return false
        val found = listOf(a, b, c).map { it.toIntOrNull() ?: return false }
        return compareValuesBy(found, listOf(major, minor, patch), { it[0] }, { it[1] }, { it[2] }) >= 0
    }

    fun routeDeleteHits(version: String?, route: Route, routes: List<Route>): Route? {
        if (atLeast(version, 2, 0, 0)) return null
        val others = routes.filter { other ->
            other.inFile && other.key != route.key &&
                (other.id == route.id || route.configFile.isEmpty() && other.name == route.name)
        }
        return if (atLeast(version, 1, 17, 2)) {
            others.firstOrNull { route.enabled && it.enabled }
        } else {
            others.firstOrNull()
        }
    }

    fun middlewareDeleteHits(version: String?, chosen: MiddlewareDef, all: List<MiddlewareDef>): MiddlewareDef? {
        if (atLeast(version, 1, 17, 3)) return null
        return all.firstOrNull { other ->
            other.key != chosen.key && other.name == chosen.name &&
                (chosen.configFile.isEmpty() || other.configFile == chosen.configFile)
        }
    }

    fun editHits(chosen: RouteKey, routes: List<Route>, typed: Boolean): Route? =
        routes.twinsOf(chosen).firstOrNull { !typed || it.key.protocol == chosen.protocol }

    fun toggleHits(route: Route, routes: List<Route>): Route? = routes.twinsOf(route.key)
        .firstOrNull { route.enabled || it.enabled && it.key.protocol == route.key.protocol }
}
