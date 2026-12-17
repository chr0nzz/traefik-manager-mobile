package dev.chr0nzz.traefikmanager

import dev.chr0nzz.traefikmanager.data.model.BackendServer
import dev.chr0nzz.traefikmanager.data.model.Route
import dev.chr0nzz.traefikmanager.data.model.RouteForm
import dev.chr0nzz.traefikmanager.data.model.RouteFormEncoder
import dev.chr0nzz.traefikmanager.data.model.RouteProtocol
import dev.chr0nzz.traefikmanager.data.model.TcpTlsMode
import dev.chr0nzz.traefikmanager.data.model.TcpTransport
import dev.chr0nzz.traefikmanager.data.model.TcpTransportForm
import dev.chr0nzz.traefikmanager.data.model.TransportTls
import dev.chr0nzz.traefikmanager.data.model.TransportTlsForm
import dev.chr0nzz.traefikmanager.data.model.TransportTlsGate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TcpTransportFormTest {

    private val gate = TransportTlsGate(versions = true, curves = true, sans = true, tcp = true)

    private fun form(tp: TcpTransportForm, mode: TcpTlsMode = TcpTlsMode.None, g: TransportTlsGate = gate) = RouteForm(
        name = "db",
        protocol = RouteProtocol.Tcp,
        entryPoints = listOf("tcp"),
        backends = listOf(BackendServer(host = "10.0.0.1", port = "5432")),
        tcpTlsMode = mode,
        tcpTransport = tp,
        transportTlsGate = g,
    )

    private val full = TcpTransportForm(
        tls = true,
        serverName = "db.internal",
        insecureSkipVerify = true,
        certNames = "db.internal\nspiffe://example.org/db",
        tlsFields = TransportTlsForm(minVersion = "VersionTLS12", maxVersion = "VersionTLS13", cipherSuites = "TLS_AES_128_GCM_SHA256", curves = "X25519"),
        dialTimeout = "10s",
        dialKeepAlive = "30s",
        terminationDelay = "-1",
        proxyProtocol = "2",
    )

    @Test
    fun `the tcp fields go out with the names the server reads`() {
        val fields = RouteFormEncoder.fields(form(full), null).toMap()
        assertEquals("true", fields["tcpBackendTls"])
        assertEquals("db.internal", fields["tcpBackendServerName"])
        assertEquals("true", fields["tcpInsecureSkipVerify"])
        assertEquals("db.internal\nspiffe://example.org/db", fields["tcpPeerCertSans"])
        assertEquals("VersionTLS12", fields["tcpStMinVersion"])
        assertEquals("VersionTLS13", fields["tcpStMaxVersion"])
        assertEquals("X25519", fields["tcpStCurvePreferences"])
        assertEquals("10s", fields["tcpDialTimeout"])
        assertEquals("-1", fields["tcpTerminationDelay"])
        assertEquals("2", fields["tcpProxyProtocol"])
    }

    @Test
    fun `passthrough turns backend TLS off`() {
        val fields = RouteFormEncoder.fields(form(full, TcpTlsMode.Passthrough), null).toMap()
        assertEquals("false", fields["tcpBackendTls"])
        assertNull(fields["tcpBackendServerName"])
        assertEquals("10s", fields["tcpDialTimeout"])
    }

    @Test
    fun `an older Traefik Manager gets no tcp fields`() {
        val fields = RouteFormEncoder.fields(form(full, g = gate.copy(tcp = false)), null).map { it.first }
        assertTrue(fields.none { it.startsWith("tcpBackend") || it.startsWith("tcpDial") || it == "tcpProxyProtocol" })
    }

    @Test
    fun `gated TLS settings are left out on an older Traefik`() {
        val fields = RouteFormEncoder.fields(form(full, g = gate.copy(versions = false, sans = false, curves = false)), null).toMap()
        assertNull(fields["tcpStMinVersion"])
        assertNull(fields["tcpPeerCertSans"])
        assertEquals("db.internal", fields["tcpBackendServerName"])
    }

    @Test
    fun `bad values block saving`() {
        assertNull(form(full).validationError)
        listOf(
            full.copy(dialTimeout = "ten"),
            full.copy(dialKeepAlive = "-1"),
            full.copy(terminationDelay = "1x"),
            full.copy(serverName = "bad name"),
            full.copy(certNames = "not a name!"),
            full.copy(proxyProtocol = "3"),
            full.copy(tlsFields = full.tlsFields.copy(cipherSuites = "TLS_NOT_REAL")),
            full.copy(tlsFields = full.tlsFields.copy(minVersion = "VersionTLS13", maxVersion = "VersionTLS12")),
        ).forEach { assertNotNull(it.toString(), form(it).validationError) }
    }

    @Test
    fun `durations, names and the version gate`() {
        assertTrue(TcpTransport.validDuration("30s", false))
        assertTrue(TcpTransport.validDuration("1m30s", false))
        assertTrue(TcpTransport.validDuration("-1s", true))
        assertFalse(TcpTransport.validDuration("-1s", false))
        assertTrue(TcpTransport.validSan("spiffe://a/b"))
        assertFalse(TcpTransport.validSan("a b"))
        assertTrue(TcpTransport.supported("1.17.0"))
        assertTrue(TcpTransport.supported("v2.0.1"))
        assertFalse(TcpTransport.supported("1.16.3"))
        assertFalse(TransportTls.gate("3.8.2", "1.16.3").tcp)
        assertTrue(TransportTls.gate("3.8.2", "1.17.0").tcp)
    }

    @Test
    fun `an edit fills the form from the route row`() {
        val route = Route(
            id = "db", name = "db", protocol = "tcp",
            tcpTransport = "db-transport", tcpBackendTls = true, tcpBackendServerName = "db.internal",
            tcpPeerCertSans = listOf("a", "b"), tcpDialTimeout = "10s", tcpProxyProtocol = "1", tcpTransportFiles = true,
        )
        val tp = TcpTransportForm.of(route)
        assertTrue(tp.tls && tp.hasFiles)
        assertEquals("a\nb", tp.certNames)
        assertEquals("1", tp.proxyProtocol)
    }
}
