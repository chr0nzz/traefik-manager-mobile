package dev.chr0nzz.traefikmanager.data.model

import dev.chr0nzz.traefikmanager.R

data class TcpTransportForm(
    val tls: Boolean = false,
    val serverName: String = "",
    val insecureSkipVerify: Boolean = false,
    val certNames: String = "",
    val tlsFields: TransportTlsForm = TransportTlsForm(),
    val dialTimeout: String = "",
    val dialKeepAlive: String = "",
    val terminationDelay: String = "",
    val proxyProtocol: String = "",
    val hasFiles: Boolean = false,
) {
    val hasValues: Boolean
        get() = tls || dialTimeout.isNotBlank() || dialKeepAlive.isNotBlank() || terminationDelay.isNotBlank() || proxyProtocol.isNotEmpty()

    fun problem(gate: TransportTlsGate, passthrough: Boolean): UiText? {
        listOf(
            "dialTimeout" to dialTimeout,
            "dialKeepAlive" to dialKeepAlive,
            "terminationDelay" to terminationDelay,
        ).forEach { (field, value) ->
            val text = value.trim()
            if (text.isNotEmpty() && !TcpTransport.validDuration(text, negativeOk = field == "terminationDelay")) {
                return UiText.of(R.string.tcp_transport_error_duration, field, text.take(80))
            }
        }
        if (proxyProtocol !in setOf("", "1", "2")) return UiText.of(R.string.tcp_transport_error_proxy)
        if (!tls || passthrough) return null
        val sni = serverName.trim()
        if (sni.isNotEmpty() && !TcpTransport.validHost(sni)) return UiText.of(R.string.tcp_transport_error_sni, sni.take(80))
        TransportTls.lines(certNames).firstOrNull { !TcpTransport.validSan(it) }?.let {
            return UiText.of(R.string.tcp_transport_error_san, it.take(80))
        }
        if (gate.versions) return tlsFields.problem(withCurves = gate.curves, needsMax = false)
        return null
    }

    fun fields(gate: TransportTlsGate, passthrough: Boolean): List<Pair<String, String>> = buildList {
        val on = tls && !passthrough
        add("tcpBackendTls" to on.toString())
        if (on) {
            add("tcpBackendServerName" to serverName.trim())
            add("tcpInsecureSkipVerify" to insecureSkipVerify.toString())
            if (gate.sans) add("tcpPeerCertSans" to TransportTls.lines(certNames).joinToString("\n"))
            if (gate.versions) addAll(tlsFields.fields("tcpSt", gate.curves))
        }
        add("tcpDialTimeout" to dialTimeout.trim())
        add("tcpDialKeepAlive" to dialKeepAlive.trim())
        add("tcpTerminationDelay" to terminationDelay.trim())
        add("tcpProxyProtocol" to proxyProtocol)
    }

    companion object {
        fun of(route: Route) = TcpTransportForm(
            tls = route.tcpBackendTls,
            serverName = route.tcpBackendServerName,
            insecureSkipVerify = route.tcpInsecureSkipVerify,
            certNames = route.tcpPeerCertSans.joinToString("\n"),
            tlsFields = TransportTlsForm.of(route.tcpStMinVersion, route.tcpStMaxVersion, route.tcpStCipherSuites, route.tcpStCurvePreferences),
            dialTimeout = route.tcpDialTimeout,
            dialKeepAlive = route.tcpDialKeepAlive,
            terminationDelay = route.tcpTerminationDelay,
            proxyProtocol = route.tcpProxyProtocol,
            hasFiles = route.tcpTransportFiles,
        )
    }
}

object TcpTransport {
    private val duration = Regex("""^(\d+(\.\d+)?(ns|us|µs|ms|s|m|h))+$""")
    private val negative = Regex("""^-(\d+(\.\d+)?(ns|us|µs|ms|s|m|h))+$""")
    private val host = Regex("""^(?=.{1,253}$)[A-Za-z0-9_*]([A-Za-z0-9_.-]*[A-Za-z0-9])?$""")
    private val uri = Regex("""^[A-Za-z][A-Za-z0-9+.-]*:\S{1,2000}$""")
    private val semver = Regex("""(\d+)\.(\d+)\.(\d+)""")

    fun validDuration(value: String, negativeOk: Boolean): Boolean =
        value.all(Char::isDigit) || duration.matches(value) || (negativeOk && (value == "-1" || negative.matches(value)))

    fun validHost(value: String): Boolean = host.matches(value)

    fun validSan(value: String): Boolean = if (':' in value) uri.matches(value) else host.matches(value)

    fun supported(managerVersion: String?): Boolean {
        val match = semver.find(managerVersion.orEmpty()) ?: return false
        val (major, minor) = match.groupValues.drop(1).map { it.toIntOrNull() ?: 0 }
        return major > 1 || (major == 1 && minor >= 17)
    }
}
