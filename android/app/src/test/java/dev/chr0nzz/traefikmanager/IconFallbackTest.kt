package dev.chr0nzz.traefikmanager

import dev.chr0nzz.traefikmanager.data.model.DashboardConfig
import dev.chr0nzz.traefikmanager.data.model.Route
import dev.chr0nzz.traefikmanager.data.model.RouteIcons
import dev.chr0nzz.traefikmanager.data.model.RouteOverride
import dev.chr0nzz.traefikmanager.ui.components.IconChain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IconFallbackTest {

    private val base = "https://tm.example.com"

    private fun route(name: String, id: String = name) = Route(id = id, name = name, serviceName = name)

    @Test
    fun `shorter slugs match the web fallback`() {
        assertEquals(listOf("jellyfin"), RouteIcons.shorterSlugs("jellyfin-private"))
        assertEquals(listOf("firefox"), RouteIcons.shorterSlugs("firefox-sync"))
        assertEquals(
            listOf("home-assistant-core", "home-assistant", "home"),
            RouteIcons.shorterSlugs("home-assistant-core-dev"),
        )
        assertEquals(emptyList<String>(), RouteIcons.shorterSlugs("start"))
        assertEquals(emptyList<String>(), RouteIcons.shorterSlugs(""))
        assertEquals(emptyList<String>(), RouteIcons.shorterSlugs("-x"))
        assertEquals(listOf("a-", "a"), RouteIcons.shorterSlugs("a--b"))
    }

    @Test
    fun `an auto slug tries shorter slugs on the server`() {
        assertEquals(
            listOf("$base/api/dashboard/icon/jellyfin-private", "$base/api/dashboard/icon/jellyfin"),
            RouteIcons.urlsFor(route("jellyfin-private", "jellyfin-private@file"), DashboardConfig(), base),
        )
        assertEquals(
            listOf("$base/api/dashboard/icon/start"),
            RouteIcons.urlsFor(route("start"), DashboardConfig(), base),
        )
    }

    @Test
    fun `custom and slug overrides fall back to the shorter auto slug`() {
        val config = DashboardConfig(
            routeOverrides = mapOf(
                "v.yml::vellum-dev" to RouteOverride(iconType = "url", iconUrl = "https://gated.example.net/icon.svg"),
                "o.yml::flint-three" to RouteOverride(iconType = "slug", iconSlug = "openwrt"),
            ),
        )
        assertEquals(
            listOf("https://gated.example.net/icon.svg", "$base/api/dashboard/icon/vellum"),
            RouteIcons.urlsFor(route("vellum-dev", "v.yml::vellum-dev"), config, base),
        )
        assertEquals(
            listOf("$base/api/dashboard/icon/openwrt", "$base/api/dashboard/icon/flint"),
            RouteIcons.urlsFor(route("flint-three", "o.yml::flint-three"), config, base),
        )
    }

    @Test
    fun `an empty custom url falls back to the slug icon`() {
        val config = DashboardConfig(
            routeOverrides = mapOf("vant-studio.yml::vant-studio" to RouteOverride(iconType = "url")),
        )
        assertEquals(
            listOf("$base/api/dashboard/icon/vant-studio", "$base/api/dashboard/icon/vant"),
            RouteIcons.urlsFor(route("vant-studio", "vant-studio.yml::vant-studio"), config, base),
        )
    }

    @Test
    fun `monogram matches the web`() {
        assertEquals("HO", RouteIcons.monogram("Home Assistant"))
        assertEquals("NY", RouteIcons.monogram("ny-backup"))
        assertEquals("X", RouteIcons.monogram("x"))
        assertEquals("1A", RouteIcons.monogram("-1a"))
        assertEquals("9", RouteIcons.monogram("é日本9"))
        assertEquals("?", RouteIcons.monogram("日本"))
        assertEquals("?", RouteIcons.monogram(""))
    }

    @Test
    fun `the chain moves to the next url on failure and ends empty`() {
        val chain = IconChain(listOf("a", "b"))
        assertEquals("a", chain.current)
        assertFalse(chain.failed("a"))
        assertEquals("b", chain.current)
        assertFalse(chain.failed("a"))
        assertEquals("b", chain.current)
        assertTrue(chain.failed("b"))
        assertNull(chain.current)
        assertNull(IconChain(emptyList()).current)
    }
}
