package dev.chr0nzz.traefikmanager

import dev.chr0nzz.traefikmanager.data.model.BackendMode
import dev.chr0nzz.traefikmanager.data.model.BackendServer
import dev.chr0nzz.traefikmanager.data.model.Route
import dev.chr0nzz.traefikmanager.data.model.RouteForm
import dev.chr0nzz.traefikmanager.data.model.RouteFormEncoder
import dev.chr0nzz.traefikmanager.data.model.RouteProtocol
import dev.chr0nzz.traefikmanager.data.model.SystemForm
import dev.chr0nzz.traefikmanager.data.model.TransportTls
import dev.chr0nzz.traefikmanager.data.model.TransportTlsForm
import dev.chr0nzz.traefikmanager.data.model.TransportTlsGate
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class TransportTlsTest {

    private val json = Json { ignoreUnknownKeys = true }
    private val full = TransportTlsGate(versions = true, curves = true)
    private val versionsOnly = TransportTlsGate(versions = true, curves = false)

    private fun tlsOnly(gate: TransportTlsGate) = TransportTlsGate(versions = gate.versions, curves = gate.curves)

    private val routeKeys = setOf("stMinVersion", "stMaxVersion", "stCipherSuites", "stCurvePreferences")

    private fun form(tls: TransportTlsForm = TransportTlsForm(), gate: TransportTlsGate = full) = RouteForm(
        name = "web",
        backends = listOf(BackendServer(scheme = "https", host = "10.0.0.5", port = "443")),
        transportTls = tls,
        transportTlsGate = gate,
    )

    private fun sent(form: RouteForm): Map<String, String> = RouteFormEncoder.fields(form, null)
        .filter { it.first in routeKeys }
        .toMap()

    @Test
    fun `the gate needs Traefik Manager 1 16 3`() {
        assertEquals(full, tlsOnly(TransportTls.gate("3.8.2", "1.16.3")))
        assertEquals(full, tlsOnly(TransportTls.gate("v3.9.0", "1.16.3-dev")))
        assertEquals(full, tlsOnly(TransportTls.gate("3.8.2", "1.17.0")))
        assertEquals(TransportTlsGate(), tlsOnly(TransportTls.gate("3.8.2", "1.16.2")))
        assertEquals(TransportTlsGate(), tlsOnly(TransportTls.gate("3.8.2", null)))
        assertEquals(TransportTlsGate(), tlsOnly(TransportTls.gate(null, "1.16.3")))
    }

    @Test
    fun `versions and cipher suites from Traefik 3 7, curves from 3 7 22 and 3 8 2`() {
        assertEquals(TransportTlsGate(), tlsOnly(TransportTls.gate("3.6.9", "1.16.3")))
        assertEquals(versionsOnly, tlsOnly(TransportTls.gate("3.7.0", "1.16.3")))
        assertEquals(versionsOnly, tlsOnly(TransportTls.gate("3.7.21", "1.16.3")))
        assertEquals(full, tlsOnly(TransportTls.gate("3.7.22", "1.16.3")))
        assertEquals(full, tlsOnly(TransportTls.gate("3.7.30", "1.16.3")))
        assertEquals(versionsOnly, tlsOnly(TransportTls.gate("3.8.0", "1.16.3")))
        assertEquals(versionsOnly, tlsOnly(TransportTls.gate("3.8.1", "1.16.3")))
        assertEquals(full, tlsOnly(TransportTls.gate("3.8.2", "1.16.3")))
        assertEquals(full, tlsOnly(TransportTls.gate("4.0.0", "1.16.3")))
    }

    @Test
    fun `the allowlists match the server`() {
        assertEquals(listOf("VersionTLS10", "VersionTLS11", "VersionTLS12", "VersionTLS13"), TransportTls.VERSIONS)
        assertEquals(28, TransportTls.CIPHER_SUITES.size)
        assertEquals(16, TransportTls.CURVES.size)
        assertTrue(TransportTls.CURVES.containsAll(TransportTls.POST_QUANTUM_CURVES))
        assertTrue(TransportTls.CURVES.containsAll(TransportTls.CURVE_CHOICES))
        assertTrue(TransportTls.CURVE_CHOICES.none { it == it.lowercase() })
    }

    @Test
    fun `a route round trip sends the values back`() {
        val route = json.decodeFromString<Route>(
            """{"name":"web","stMinVersion":"VersionTLS12","stMaxVersion":"VersionTLS13",
               "stCipherSuites":["TLS_ECDHE_RSA_WITH_AES_256_GCM_SHA384","TLS_AES_128_GCM_SHA256"],
               "stCurvePreferences":["X25519MLKEM768","X25519"]}""",
        )
        val tls = TransportTlsForm.of(route.stMinVersion, route.stMaxVersion, route.stCipherSuites, route.stCurvePreferences)
        assertEquals(
            mapOf(
                "stMinVersion" to "VersionTLS12",
                "stMaxVersion" to "VersionTLS13",
                "stCipherSuites" to "TLS_ECDHE_RSA_WITH_AES_256_GCM_SHA384\nTLS_AES_128_GCM_SHA256",
                "stCurvePreferences" to "X25519MLKEM768\nX25519",
            ),
            sent(form(tls)),
        )
    }

    @Test
    fun `an older server row without the fields decodes to empty values`() {
        val route = json.decodeFromString<Route>("""{"name":"web"}""")
        assertNull(route.stMinVersion)
        assertTrue(route.stCipherSuites.isEmpty())
        assertEquals(TransportTlsForm(), TransportTlsForm.of(route.stMinVersion, route.stMaxVersion, route.stCipherSuites, route.stCurvePreferences))
    }

    @Test
    fun `shown fields are sent even when empty so the server removes them`() {
        assertEquals(routeKeys.associateWith { "" }, sent(form()))
    }

    @Test
    fun `lists are trimmed and deduplicated`() {
        val tls = TransportTlsForm(cipherSuites = " TLS_AES_128_GCM_SHA256 \n\nTLS_AES_128_GCM_SHA256, TLS_AES_256_GCM_SHA384\n")
        assertEquals("TLS_AES_128_GCM_SHA256\nTLS_AES_256_GCM_SHA384", sent(form(tls))["stCipherSuites"])
    }

    @Test
    fun `hidden fields are not sent so the server keeps them`() {
        val tls = TransportTlsForm("VersionTLS12", "VersionTLS13", "TLS_AES_128_GCM_SHA256", "X25519")
        assertTrue(sent(form(tls, TransportTlsGate())).isEmpty())
        assertEquals(routeKeys - "stCurvePreferences", sent(form(tls, versionsOnly)).keys)
        assertTrue(sent(form(tls).copy(backendMode = BackendMode.ExistingService, serviceRef = "shared@file")).isEmpty())
        assertTrue(sent(form(tls).copy(serviceType = "weighted", serviceOwned = false)).isEmpty())
        assertTrue(sent(form(tls).copy(protocol = RouteProtocol.Tcp)).isEmpty())
    }

    @Test
    fun `bad values are refused on the device`() {
        val bad = listOf(
            TransportTlsForm(minVersion = "VersionTLS14") to "Unknown value for minVersion: VersionTLS14",
            TransportTlsForm(maxVersion = "TLS1.3") to "Unknown value for maxVersion: TLS1.3",
            TransportTlsForm(cipherSuites = "TLS_NOT_A_CIPHER") to "Unknown value for cipherSuites: TLS_NOT_A_CIPHER",
            TransportTlsForm(cipherSuites = "<script>alert(1)</script>") to "Unknown value for cipherSuites: <script>alert(1)</script>",
            TransportTlsForm(curves = "P256") to "Unknown value for curvePreferences: P256",
            TransportTlsForm(curves = "X25519\nfoo: bar") to "Unknown value for curvePreferences: foo:",
            TransportTlsForm(curves = "X25519MLKEM768`}") to "Unknown value for curvePreferences: X25519MLKEM768`}",
            TransportTlsForm(minVersion = "VersionTLS13", maxVersion = "VersionTLS12") to
                "The minimum TLS version must not be above the maximum TLS version",
        )
        for ((tls, message) in bad) {
            assertEquals(message, form(tls).validationError.english())
            assertFalse(form(tls).isValid)
        }
    }

    @Test
    fun `below the curves gate a minimum needs a maximum`() {
        val min = TransportTlsForm(minVersion = "VersionTLS12")
        assertEquals("On this Traefik version, set a maximum TLS version too", form(min, versionsOnly).validationError.english())
        assertNull(form(min).validationError)
        assertNull(form(min.copy(maxVersion = "VersionTLS13"), versionsOnly).validationError)
    }

    @Test
    fun `hidden curves are not checked`() {
        assertNull(form(TransportTlsForm(curves = "nope"), versionsOnly).validationError)
        assertNull(form(TransportTlsForm(cipherSuites = "nope"), TransportTlsGate()).validationError)
    }

    @Test
    fun `the warning shows for TLS 1 3 or only post-quantum curves`() {
        assertTrue(TransportTlsForm(minVersion = "VersionTLS13").strict(withCurves = true))
        assertTrue(TransportTlsForm(minVersion = "VersionTLS13").strict(withCurves = false))
        assertTrue(TransportTlsForm(curves = "X25519MLKEM768\nmlkem1024").strict(withCurves = true))
        assertFalse(TransportTlsForm(curves = "X25519MLKEM768\nX25519").strict(withCurves = true))
        assertFalse(TransportTlsForm(curves = "X25519MLKEM768").strict(withCurves = false))
        assertFalse(TransportTlsForm(minVersion = "VersionTLS12").strict(withCurves = true))
        assertFalse(TransportTlsForm().strict(withCurves = true))
    }

    private val staticFull = """
        {"core":{"strictHTTPServersTransport":true},
         "serversTransport":{"insecureSkipVerify":true,"minVersion":"VersionTLS12","maxVersion":"VersionTLS13",
           "cipherSuites":["TLS_AES_128_GCM_SHA256"],"curvePreferences":["X25519MLKEM768"]},
         "tcpServersTransport":{"dialTimeout":"5s","tls":{"minVersion":"VersionTLS13","maxVersion":"VersionTLS13",
           "cipherSuites":["TLS_AES_256_GCM_SHA384"],"curvePreferences":["MLKEM1024"]}}}
    """.trimIndent()

    private val mobileSystemKeys = setOf(
        "check_new_version", "send_usage", "rule_syntax", "st_insecure",
        "st_root_cas", "st_max_idle", "st_dial", "st_resp_header", "st_idle_conn",
    )

    @Test
    fun `the static form reads both transports and the strict toggle`() {
        val system = SystemForm.read(json.parseToJsonElement(staticFull).jsonObject)
        assertEquals(TransportTlsForm("VersionTLS12", "VersionTLS13", "TLS_AES_128_GCM_SHA256", "X25519MLKEM768"), system.stTls)
        assertEquals(TransportTlsForm("VersionTLS13", "VersionTLS13", "TLS_AES_256_GCM_SHA384", "MLKEM1024"), system.tcpStTls)
        assertTrue(system.strictHttpSt)
        assertTrue(system.stInsecure)
    }

    @Test
    fun `strict is only on for a JSON true`() {
        for (value in listOf("\"true\"", "1", "\"yes\"", "false")) {
            val system = SystemForm.read(json.parseToJsonElement("""{"core":{"strictHTTPServersTransport":$value}}""").jsonObject)
            assertFalse(value, system.strictHttpSt)
        }
    }

    @Test
    fun `the static payload matches the web keys`() {
        val data = SystemForm.read(json.parseToJsonElement(staticFull).jsonObject).data(sendTls = true)
        assertEquals(JsonPrimitive("VersionTLS12"), data["st_min_version"])
        assertEquals(JsonPrimitive("VersionTLS13"), data["st_max_version"])
        assertEquals(JsonArray(listOf(JsonPrimitive("TLS_AES_128_GCM_SHA256"))), data["st_cipher_suites"])
        assertEquals(JsonArray(listOf(JsonPrimitive("X25519MLKEM768"))), data["st_curve_preferences"])
        assertEquals(JsonPrimitive("VersionTLS13"), data["tcp_st_min_version"])
        assertEquals(JsonPrimitive("VersionTLS13"), data["tcp_st_max_version"])
        assertEquals(JsonArray(listOf(JsonPrimitive("TLS_AES_256_GCM_SHA384"))), data["tcp_st_cipher_suites"])
        assertEquals(JsonArray(listOf(JsonPrimitive("MLKEM1024"))), data["tcp_st_curve_preferences"])
        assertEquals(JsonPrimitive(true), data["strict_http_st"])
    }

    @Test
    fun `cleared static fields are sent empty`() {
        val data = SystemForm().data(sendTls = true)
        assertEquals(JsonPrimitive(""), data["st_min_version"])
        assertEquals(JsonArray(emptyList()), data["tcp_st_curve_preferences"])
        assertEquals(JsonPrimitive(false), data["strict_http_st"])
    }

    @Test
    fun `hidden static fields are not sent so the server keeps them`() {
        val data = SystemForm.read(json.parseToJsonElement(staticFull).jsonObject).data()
        assertEquals(mobileSystemKeys, data.keys)
    }

    @Test
    fun `the static checks cover both transports`() {
        assertNull(SystemForm().tlsProblem())
        val tcp = SystemForm(tcpStTls = TransportTlsForm(minVersion = "VersionTLS13", maxVersion = "VersionTLS12"))
        assertEquals("The minimum TLS version must not be above the maximum TLS version", tcp.tlsProblem().english())
        val http = SystemForm(stTls = TransportTlsForm(curves = "evil\n  injected: true"))
        assertEquals("Unknown value for curvePreferences: evil", http.tlsProblem().english())
        assertNull(SystemForm(stTls = TransportTlsForm(minVersion = "VersionTLS12")).tlsProblem())
    }

    @Test
    fun `an empty static object reads as empty`() {
        val system = SystemForm.read(JsonObject(emptyMap()))
        assertEquals(TransportTlsForm(), system.stTls)
        assertEquals(TransportTlsForm(), system.tcpStTls)
        assertFalse(system.strictHttpSt)
    }
}
