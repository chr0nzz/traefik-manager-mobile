import XCTest
@testable import TraefikManager

final class TcpTransportTests: XCTestCase {
    private let gate = TransportTlsGate(versions: true, curves: true, sans: true, tcp: true)

    private let full = TcpTransportForm(
        tls: true,
        serverName: "db.internal",
        insecureSkipVerify: true,
        certNames: "db.internal\nspiffe://example.org/db",
        tlsFields: TransportTlsForm(minVersion: "VersionTLS12", maxVersion: "VersionTLS13", cipherSuites: "TLS_AES_128_GCM_SHA256", curves: "X25519"),
        dialTimeout: "10s",
        dialKeepAlive: "30s",
        terminationDelay: "-1",
        proxyProtocol: "2"
    )

    private func form(_ tp: TcpTransportForm, mode: TCPTLSMode = .none, gate: TransportTlsGate? = nil) -> RouteForm {
        var form = RouteForm()
        form.name = "db"
        form.protocol = .tcp
        form.entryPoints = ["tcp"]
        form.backends = [BackendServer(scheme: "http", host: "10.0.0.1", port: "5432")]
        form.tcpTLSMode = mode
        form.tcpTransport = tp
        form.transportTlsGate = gate ?? self.gate
        return form
    }

    private func sent(_ form: RouteForm) -> [String: String] {
        var out: [String: String] = [:]
        for (key, value) in RouteFormEncoder.fields(form, agentId: nil) { out[key] = value }
        return out
    }

    func testTheTcpFieldsGoOutWithTheNamesTheServerReads() {
        let fields = sent(form(full))
        XCTAssertEqual(fields["tcpBackendTls"], "true")
        XCTAssertEqual(fields["tcpBackendServerName"], "db.internal")
        XCTAssertEqual(fields["tcpInsecureSkipVerify"], "true")
        XCTAssertEqual(fields["tcpPeerCertSans"], "db.internal\nspiffe://example.org/db")
        XCTAssertEqual(fields["tcpStMinVersion"], "VersionTLS12")
        XCTAssertEqual(fields["tcpStMaxVersion"], "VersionTLS13")
        XCTAssertEqual(fields["tcpStCurvePreferences"], "X25519")
        XCTAssertEqual(fields["tcpDialTimeout"], "10s")
        XCTAssertEqual(fields["tcpTerminationDelay"], "-1")
        XCTAssertEqual(fields["tcpProxyProtocol"], "2")
    }

    func testPassthroughTurnsBackendTlsOff() {
        let fields = sent(form(full, mode: .passthrough))
        XCTAssertEqual(fields["tcpBackendTls"], "false")
        XCTAssertNil(fields["tcpBackendServerName"])
        XCTAssertEqual(fields["tcpDialTimeout"], "10s")
    }

    func testAnOlderTraefikManagerGetsNoTcpFields() {
        var old = gate
        old.tcp = false
        let keys = RouteFormEncoder.fields(form(full, gate: old), agentId: nil).map(\.0)
        XCTAssertFalse(keys.contains { $0.hasPrefix("tcpBackend") || $0.hasPrefix("tcpDial") || $0 == "tcpProxyProtocol" })
    }

    func testGatedTlsSettingsAreLeftOutOnAnOlderTraefik() {
        let fields = sent(form(full, gate: TransportTlsGate(versions: false, curves: false, sans: false, tcp: true)))
        XCTAssertNil(fields["tcpStMinVersion"])
        XCTAssertNil(fields["tcpPeerCertSans"])
        XCTAssertEqual(fields["tcpBackendServerName"], "db.internal")
    }

    func testBadValuesBlockSaving() {
        XCTAssertNil(form(full).validationError)
        var bad: [TcpTransportForm] = []
        for change in [
            { (f: inout TcpTransportForm) in f.dialTimeout = "ten" },
            { (f: inout TcpTransportForm) in f.dialKeepAlive = "-1" },
            { (f: inout TcpTransportForm) in f.terminationDelay = "1x" },
            { (f: inout TcpTransportForm) in f.serverName = "bad name" },
            { (f: inout TcpTransportForm) in f.certNames = "not a name!" },
            { (f: inout TcpTransportForm) in f.proxyProtocol = "3" },
            { (f: inout TcpTransportForm) in f.tlsFields.cipherSuites = "TLS_NOT_REAL" },
            { (f: inout TcpTransportForm) in f.tlsFields.minVersion = "VersionTLS13"; f.tlsFields.maxVersion = "VersionTLS12" },
        ] {
            var copy = full
            change(&copy)
            bad.append(copy)
        }
        for item in bad { XCTAssertNotNil(form(item).validationError, "\(item)") }
    }

    func testDurationsNamesAndTheVersionGate() {
        XCTAssertTrue(TcpTransport.validDuration("30s", negativeOk: false))
        XCTAssertTrue(TcpTransport.validDuration("1m30s", negativeOk: false))
        XCTAssertTrue(TcpTransport.validDuration("-1s", negativeOk: true))
        XCTAssertFalse(TcpTransport.validDuration("-1s", negativeOk: false))
        XCTAssertTrue(TcpTransport.validSan("spiffe://a/b"))
        XCTAssertFalse(TcpTransport.validSan("a b"))
        XCTAssertTrue(TcpTransport.supported("1.17.0"))
        XCTAssertTrue(TcpTransport.supported("v2.0.1"))
        XCTAssertFalse(TcpTransport.supported("1.16.3"))
        XCTAssertFalse(TransportTls.gate(traefik: "3.8.2", manager: "1.16.3").tcp)
        XCTAssertTrue(TransportTls.gate(traefik: "3.8.2", manager: "1.17.0").tcp)
        XCTAssertTrue(TransportTls.gate(traefik: "3.8.0", manager: "1.17.0").sans)
        XCTAssertFalse(TransportTls.gate(traefik: "3.7.30", manager: "1.17.0").sans)
    }

    func testAnEditFillsTheFormFromTheRouteRow() {
        var route = Route(id: "db", name: "db")
        route.protocol = "tcp"
        route.tcpTransport = "db-transport"
        route.tcpBackendTls = true
        route.tcpBackendServerName = "db.internal"
        route.tcpPeerCertSans = ["a", "b"]
        route.tcpDialTimeout = "10s"
        route.tcpProxyProtocol = "1"
        route.tcpTransportFiles = true
        let tp = TcpTransportForm.from(route)
        XCTAssertTrue(tp.tls && tp.hasFiles)
        XCTAssertEqual(tp.certNames, "a\nb")
        XCTAssertEqual(tp.proxyProtocol, "1")
    }
}
