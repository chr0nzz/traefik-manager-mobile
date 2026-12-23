import XCTest
@testable import TraefikManager

final class TransportTlsTests: XCTestCase {
    private let full = TransportTlsGate(versions: true, curves: true)
    private let versionsOnly = TransportTlsGate(versions: true, curves: false)
    private func tlsOnly(_ gate: TransportTlsGate) -> TransportTlsGate { TransportTlsGate(versions: gate.versions, curves: gate.curves) }
    private let routeKeys: Set<String> = ["stMinVersion", "stMaxVersion", "stCipherSuites", "stCurvePreferences"]

    private func form(_ tls: TransportTlsForm = TransportTlsForm(), gate: TransportTlsGate? = nil) -> RouteForm {
        var form = RouteForm()
        form.name = "web"
        form.backends = [BackendServer(scheme: "https", host: "10.0.0.5", port: "443")]
        form.transportTls = tls
        form.transportTlsGate = gate ?? full
        return form
    }

    private func sent(_ form: RouteForm) -> [String: String] {
        var out: [String: String] = [:]
        for (key, value) in RouteFormEncoder.fields(form, agentId: nil) where routeKeys.contains(key) { out[key] = value }
        return out
    }

    func testTheGateNeedsManager1163() {
        XCTAssertEqual(tlsOnly(TransportTls.gate(traefik: "3.8.2", manager: "1.16.3")), full)
        XCTAssertEqual(tlsOnly(TransportTls.gate(traefik: "v3.9.0", manager: "1.16.3-dev")), full)
        XCTAssertEqual(tlsOnly(TransportTls.gate(traefik: "3.8.2", manager: "1.16.2")), TransportTlsGate())
        XCTAssertEqual(tlsOnly(TransportTls.gate(traefik: "3.8.2", manager: nil)), TransportTlsGate())
        XCTAssertEqual(tlsOnly(TransportTls.gate(traefik: nil, manager: "1.16.3")), TransportTlsGate())
    }

    func testTheGateFollowsTraefikVersions() {
        XCTAssertEqual(tlsOnly(TransportTls.gate(traefik: "3.6.9", manager: "1.16.3")), TransportTlsGate())
        XCTAssertEqual(tlsOnly(TransportTls.gate(traefik: "3.7.0", manager: "1.16.3")), versionsOnly)
        XCTAssertEqual(tlsOnly(TransportTls.gate(traefik: "3.7.21", manager: "1.16.3")), versionsOnly)
        XCTAssertEqual(tlsOnly(TransportTls.gate(traefik: "3.7.22", manager: "1.16.3")), full)
        XCTAssertEqual(tlsOnly(TransportTls.gate(traefik: "3.7.30", manager: "1.16.3")), full)
        XCTAssertEqual(tlsOnly(TransportTls.gate(traefik: "3.8.0", manager: "1.16.3")), versionsOnly)
        XCTAssertEqual(tlsOnly(TransportTls.gate(traefik: "3.8.1", manager: "1.16.3")), versionsOnly)
        XCTAssertEqual(tlsOnly(TransportTls.gate(traefik: "3.8.2", manager: "1.16.3")), full)
        XCTAssertEqual(tlsOnly(TransportTls.gate(traefik: "4.0.0", manager: "1.16.3")), full)
    }

    func testAllowlistsMatchTheServer() {
        XCTAssertEqual(TransportTls.versions, ["VersionTLS10", "VersionTLS11", "VersionTLS12", "VersionTLS13"])
        XCTAssertEqual(TransportTls.cipherSuites.count, 28)
        XCTAssertEqual(TransportTls.curves.count, 16)
        XCTAssertTrue(Set(TransportTls.postQuantumCurves).isSubset(of: Set(TransportTls.curves)))
        XCTAssertTrue(Set(TransportTls.curveChoices).isSubset(of: Set(TransportTls.curves)))
    }

    func testRouteRoundTrip() throws {
        let json = #"{"id":"web","name":"web","stMinVersion":"VersionTLS12","stMaxVersion":"VersionTLS13","stCipherSuites":["TLS_ECDHE_RSA_WITH_AES_256_GCM_SHA384","TLS_AES_128_GCM_SHA256"],"stCurvePreferences":["X25519MLKEM768","X25519"]}"#
        let route = try JSONDecoder().decode(Route.self, from: Data(json.utf8))
        let tls = TransportTlsForm.from(min: route.stMinVersion, max: route.stMaxVersion, ciphers: route.stCipherSuites, curves: route.stCurvePreferences)
        XCTAssertEqual(sent(form(tls)), [
            "stMinVersion": "VersionTLS12",
            "stMaxVersion": "VersionTLS13",
            "stCipherSuites": "TLS_ECDHE_RSA_WITH_AES_256_GCM_SHA384\nTLS_AES_128_GCM_SHA256",
            "stCurvePreferences": "X25519MLKEM768\nX25519",
        ])
    }

    func testAnOlderServerRowDecodesEmpty() throws {
        let route = try JSONDecoder().decode(Route.self, from: Data(#"{"id":"web","name":"web"}"#.utf8))
        XCTAssertEqual(route.stMinVersion, "")
        XCTAssertTrue(route.stCurvePreferences.isEmpty)
    }

    func testShownFieldsAreSentEmpty() {
        XCTAssertEqual(sent(form()), ["stMinVersion": "", "stMaxVersion": "", "stCipherSuites": "", "stCurvePreferences": ""])
    }

    func testListsAreTrimmedAndDeduplicated() {
        let tls = TransportTlsForm(cipherSuites: " TLS_AES_128_GCM_SHA256 \n\nTLS_AES_128_GCM_SHA256, TLS_AES_256_GCM_SHA384\n")
        XCTAssertEqual(sent(form(tls))["stCipherSuites"], "TLS_AES_128_GCM_SHA256\nTLS_AES_256_GCM_SHA384")
    }

    func testHiddenFieldsAreNotSent() {
        let tls = TransportTlsForm(minVersion: "VersionTLS12", maxVersion: "VersionTLS13", cipherSuites: "TLS_AES_128_GCM_SHA256", curves: "X25519")
        XCTAssertTrue(sent(form(tls, gate: TransportTlsGate())).isEmpty)
        XCTAssertEqual(Set(sent(form(tls, gate: versionsOnly)).keys), routeKeys.subtracting(["stCurvePreferences"]))
        var shared = form(tls)
        shared.backendMode = .existingService
        shared.serviceRef = "shared@file"
        XCTAssertTrue(sent(shared).isEmpty)
        var external = form(tls)
        external.serviceType = "weighted"
        XCTAssertTrue(sent(external).isEmpty)
        var tcp = form(tls)
        tcp.protocol = .tcp
        XCTAssertTrue(sent(tcp).isEmpty)
    }

    func testBadValuesAreRefused() {
        let bad: [(TransportTlsForm, String)] = [
            (TransportTlsForm(minVersion: "VersionTLS14"), "Unknown value for minVersion: VersionTLS14"),
            (TransportTlsForm(maxVersion: "TLS1.3"), "Unknown value for maxVersion: TLS1.3"),
            (TransportTlsForm(cipherSuites: "TLS_NOT_A_CIPHER"), "Unknown value for cipherSuites: TLS_NOT_A_CIPHER"),
            (TransportTlsForm(cipherSuites: "<script>alert(1)</script>"), "Unknown value for cipherSuites: <script>alert(1)</script>"),
            (TransportTlsForm(curves: "P256"), "Unknown value for curvePreferences: P256"),
            (TransportTlsForm(curves: "X25519\nfoo: bar"), "Unknown value for curvePreferences: foo:"),
            (TransportTlsForm(curves: "X25519MLKEM768`}"), "Unknown value for curvePreferences: X25519MLKEM768`}"),
            (TransportTlsForm(minVersion: "VersionTLS13", maxVersion: "VersionTLS12"), "The minimum TLS version must not be above the maximum TLS version"),
        ]
        for (tls, message) in bad {
            XCTAssertEqual(form(tls).validationError, message)
        }
    }

    func testAMinimumNeedsAMaximumBelowTheCurvesGate() {
        let min = TransportTlsForm(minVersion: "VersionTLS12")
        XCTAssertEqual(form(min, gate: versionsOnly).validationError, "On this Traefik version, set a maximum TLS version too")
        XCTAssertNil(form(min).validationError)
        var both = min
        both.maxVersion = "VersionTLS13"
        XCTAssertNil(form(both, gate: versionsOnly).validationError)
    }

    func testHiddenCurvesAreNotChecked() {
        XCTAssertNil(form(TransportTlsForm(curves: "nope"), gate: versionsOnly).validationError)
        XCTAssertNil(form(TransportTlsForm(cipherSuites: "nope"), gate: TransportTlsGate()).validationError)
    }

    func testTheWarning() {
        XCTAssertTrue(TransportTlsForm(minVersion: "VersionTLS13").strict(withCurves: true))
        XCTAssertTrue(TransportTlsForm(minVersion: "VersionTLS13").strict(withCurves: false))
        XCTAssertTrue(TransportTlsForm(curves: "X25519MLKEM768\nmlkem1024").strict(withCurves: true))
        XCTAssertFalse(TransportTlsForm(curves: "X25519MLKEM768\nX25519").strict(withCurves: true))
        XCTAssertFalse(TransportTlsForm(curves: "X25519MLKEM768").strict(withCurves: false))
        XCTAssertFalse(TransportTlsForm().strict(withCurves: true))
    }

    private var staticFull: JSONObject {
        [
            "core": .object(["strictHTTPServersTransport": .bool(true)]),
            "serversTransport": .object([
                "insecureSkipVerify": .bool(true),
                "minVersion": .string("VersionTLS12"), "maxVersion": .string("VersionTLS13"),
                "cipherSuites": .array([.string("TLS_AES_128_GCM_SHA256")]),
                "curvePreferences": .array([.string("X25519MLKEM768")]),
            ]),
            "tcpServersTransport": .object([
                "dialTimeout": .string("5s"),
                "tls": .object([
                    "minVersion": .string("VersionTLS13"), "maxVersion": .string("VersionTLS13"),
                    "cipherSuites": .array([.string("TLS_AES_256_GCM_SHA384")]),
                    "curvePreferences": .array([.string("MLKEM1024")]),
                ]),
            ]),
        ]
    }

    func testTheStaticFormReadsBothTransports() {
        let system = SystemForm.read(staticFull)
        XCTAssertEqual(system.stTls, TransportTlsForm(minVersion: "VersionTLS12", maxVersion: "VersionTLS13", cipherSuites: "TLS_AES_128_GCM_SHA256", curves: "X25519MLKEM768"))
        XCTAssertEqual(system.tcpStTls, TransportTlsForm(minVersion: "VersionTLS13", maxVersion: "VersionTLS13", cipherSuites: "TLS_AES_256_GCM_SHA384", curves: "MLKEM1024"))
        XCTAssertTrue(system.strictHttpSt)
        XCTAssertTrue(system.stInsecure)
    }

    func testStrictIsOnlyOnForATrueBool() {
        for value in [JSONValue.string("true"), .number(1), .string("yes"), .bool(false)] {
            XCTAssertFalse(SystemForm.read(["core": .object(["strictHTTPServersTransport": value])]).strictHttpSt)
        }
    }

    func testTheStaticPayloadMatchesTheWebKeys() {
        let data = SystemForm.read(staticFull).data(sendTls: true)
        XCTAssertEqual(data["st_min_version"], .string("VersionTLS12"))
        XCTAssertEqual(data["st_max_version"], .string("VersionTLS13"))
        XCTAssertEqual(data["st_cipher_suites"], .array([.string("TLS_AES_128_GCM_SHA256")]))
        XCTAssertEqual(data["st_curve_preferences"], .array([.string("X25519MLKEM768")]))
        XCTAssertEqual(data["tcp_st_min_version"], .string("VersionTLS13"))
        XCTAssertEqual(data["tcp_st_max_version"], .string("VersionTLS13"))
        XCTAssertEqual(data["tcp_st_cipher_suites"], .array([.string("TLS_AES_256_GCM_SHA384")]))
        XCTAssertEqual(data["tcp_st_curve_preferences"], .array([.string("MLKEM1024")]))
        XCTAssertEqual(data["strict_http_st"], .bool(true))
    }

    func testClearedStaticFieldsAreSentEmpty() {
        let data = SystemForm().data(sendTls: true)
        XCTAssertEqual(data["st_min_version"], .string(""))
        XCTAssertEqual(data["tcp_st_curve_preferences"], .array([]))
        XCTAssertEqual(data["strict_http_st"], .bool(false))
    }

    func testHiddenStaticFieldsAreNotSent() {
        let keys = Set(SystemForm.read(staticFull).data().keys)
        XCTAssertEqual(keys, ["check_new_version", "send_usage", "rule_syntax", "st_insecure", "st_root_cas", "st_max_idle", "st_dial", "st_resp_header", "st_idle_conn"])
    }

    func testTheStaticChecksCoverBothTransports() {
        XCTAssertNil(SystemForm().tlsProblem())
        var tcp = SystemForm()
        tcp.tcpStTls = TransportTlsForm(minVersion: "VersionTLS13", maxVersion: "VersionTLS12")
        XCTAssertEqual(tcp.tlsProblem(), "The minimum TLS version must not be above the maximum TLS version")
        var http = SystemForm()
        http.stTls = TransportTlsForm(curves: "evil\n  injected: true")
        XCTAssertEqual(http.tlsProblem(), "Unknown value for curvePreferences: evil")
    }
}
