import Foundation

struct TcpTransportForm: Hashable, Sendable {
    var tls = false
    var serverName = ""
    var insecureSkipVerify = false
    var certNames = ""
    var tlsFields = TransportTlsForm()
    var dialTimeout = ""
    var dialKeepAlive = ""
    var terminationDelay = ""
    var proxyProtocol = ""
    var hasFiles = false

    func problem(gate: TransportTlsGate, passthrough: Bool) -> String? {
        for (field, value) in [("dialTimeout", dialTimeout), ("dialKeepAlive", dialKeepAlive), ("terminationDelay", terminationDelay)] {
            let text = value.trimmed
            if !text.isEmpty && !TcpTransport.validDuration(text, negativeOk: field == "terminationDelay") {
                return String(localized: "Invalid duration for \(field): \(String(text.prefix(80)))")
            }
        }
        if !["", "1", "2"].contains(proxyProtocol) { return String(localized: "PROXY protocol version must be 1 or 2") }
        guard tls, !passthrough else { return nil }
        let sni = serverName.trimmed
        if !sni.isEmpty && !TcpTransport.validHost(sni) {
            return String(localized: "Backend server name must be a hostname, got \(String(sni.prefix(80)))")
        }
        if let bad = TransportTls.lines(certNames).first(where: { !TcpTransport.validSan($0) }) {
            return String(localized: "Backend certificate names must be hostnames or URIs, got \(String(bad.prefix(80)))")
        }
        if gate.versions { return tlsFields.problem(withCurves: gate.curves, needsMax: false) }
        return nil
    }

    func fields(gate: TransportTlsGate, passthrough: Bool) -> [(String, String)] {
        let on = tls && !passthrough
        var out: [(String, String)] = [("tcpBackendTls", String(on))]
        if on {
            out.append(("tcpBackendServerName", serverName.trimmed))
            out.append(("tcpInsecureSkipVerify", String(insecureSkipVerify)))
            if gate.sans { out.append(("tcpPeerCertSans", TransportTls.lines(certNames).joined(separator: "\n"))) }
            if gate.versions { out += tlsFields.fields(prefix: "tcpSt", withCurves: gate.curves) }
        }
        out.append(("tcpDialTimeout", dialTimeout.trimmed))
        out.append(("tcpDialKeepAlive", dialKeepAlive.trimmed))
        out.append(("tcpTerminationDelay", terminationDelay.trimmed))
        out.append(("tcpProxyProtocol", proxyProtocol))
        return out
    }

    static func from(_ route: Route) -> TcpTransportForm {
        TcpTransportForm(
            tls: route.tcpBackendTls,
            serverName: route.tcpBackendServerName,
            insecureSkipVerify: route.tcpInsecureSkipVerify,
            certNames: route.tcpPeerCertSans.joined(separator: "\n"),
            tlsFields: TransportTlsForm.from(
                min: route.tcpStMinVersion, max: route.tcpStMaxVersion,
                ciphers: route.tcpStCipherSuites, curves: route.tcpStCurvePreferences
            ),
            dialTimeout: route.tcpDialTimeout,
            dialKeepAlive: route.tcpDialKeepAlive,
            terminationDelay: route.tcpTerminationDelay,
            proxyProtocol: route.tcpProxyProtocol,
            hasFiles: route.tcpTransportFiles
        )
    }
}

enum TcpTransport {
    private static let duration = /^(\d+(\.\d+)?(ns|us|µs|ms|s|m|h))+$/
    private static let negative = /^-(\d+(\.\d+)?(ns|us|µs|ms|s|m|h))+$/
    private static let host = /^(?=.{1,253}$)[A-Za-z0-9_*]([A-Za-z0-9_.-]*[A-Za-z0-9])?$/
    private static let uri = /^[A-Za-z][A-Za-z0-9+.-]*:\S{1,2000}$/
    private static let semver = /(\d+)\.(\d+)\.(\d+)/

    static func validDuration(_ value: String, negativeOk: Bool) -> Bool {
        if !value.isEmpty && value.allSatisfy({ $0.isASCII && $0.isNumber }) { return true }
        if value.wholeMatch(of: duration) != nil { return true }
        return negativeOk && (value == "-1" || value.wholeMatch(of: negative) != nil)
    }

    static func validHost(_ value: String) -> Bool { value.wholeMatch(of: host) != nil }

    static func validSan(_ value: String) -> Bool {
        value.contains(":") ? value.wholeMatch(of: uri) != nil : validHost(value)
    }

    static func supported(_ managerVersion: String?) -> Bool {
        guard let match = (managerVersion ?? "").firstMatch(of: semver) else { return false }
        let major = Int(match.output.1) ?? 0
        let minor = Int(match.output.2) ?? 0
        return major > 1 || (major == 1 && minor >= 17)
    }
}
