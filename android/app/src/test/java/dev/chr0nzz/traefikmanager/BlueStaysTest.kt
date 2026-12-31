package dev.chr0nzz.traefikmanager

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

class BlueStaysTest {

    private val root = File("src/main/java/dev/chr0nzz/traefikmanager")

    private val allowed = mapOf(
        "ui/components/TransportTlsEditor.kt" to 1,
        "ui/components/WorldMap.kt" to 1,
        "ui/components/YamlEditor.kt" to 1,
        "ui/crowdsec/CrowdSecScreen.kt" to 1,
        "ui/dashboard/DashboardScreen.kt" to 2,
        "ui/logs/LogDetailPane.kt" to 1,
        "ui/logs/LogSignalCards.kt" to 2,
        "ui/plugins/PluginsScreen.kt" to 1,
        "ui/routemap/RouteMapCanvas.kt" to 3,
        "ui/routes/RouteDetailPane.kt" to 2,
        "ui/services/ServiceCard.kt" to 1,
        "ui/services/ServiceDetailPane.kt" to 1,
        "ui/settings/NotificationHistoryScreen.kt" to 1,
    )

    @Test
    fun `blue is only used where it means something, all else is the accent`() {
        val found = root.walkTopDown()
            .filter { it.extension == "kt" }
            .map { it.relativeTo(root).path to Regex("""palette\.blue\b""").findAll(it.readText()).count() }
            .filter { (path, count) -> count > 0 && !path.startsWith("ui/theme/") }
            .toMap()
        assertEquals(allowed, found.toSortedMap().toMap())
    }
}
