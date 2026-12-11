import XCTest
@testable import TraefikManager

final class RouteModelTests: XCTestCase {
    private func route(_ json: String) throws -> Route {
        try JSONDecoder().decode(Route.self, from: Data(json.utf8))
    }

    func testHostsIgnoreNegatedMatchers() throws {
        let r = try route(#"{"id":"a","name":"a","rule":"Host(`a.example.com`) || !Host(`b.example.com`)"}"#)
        XCTAssertEqual(r.hosts, ["a.example.com"])
        XCTAssertFalse(r.isPlainHostRule)
    }

    func testMiddlewaresAcceptStringOrArray() throws {
        XCTAssertEqual(try route(#"{"middlewares":"auth"}"#).middlewareNames, ["auth"])
        XCTAssertEqual(try route(#"{"middlewares":["a","b"]}"#).middlewareNames, ["a", "b"])
    }

    func testTLSVariants() throws {
        XCTAssertTrue(try route(#"{"tls":true}"#).tlsEnabled)
        XCTAssertTrue(try route(#"{"tls":{"passthrough":true}}"#).tlsPassthrough)
        XCTAssertFalse(try route(#"{"tls":null}"#).tlsEnabled)
    }

    func testStatusPrefersDisabledThenMissingBackend() throws {
        XCTAssertEqual(try route(#"{"enabled":false,"target":"x"}"#).status(), .disabled)
        XCTAssertEqual(try route(#"{"target":"N/A"}"#).status(), .error)
        XCTAssertEqual(try route(#"{"target":"http://x"}"#).status(health: RouteHealth(state: "degraded")), .warn)
    }

    func testServerNameIsNilOnlyWhenTheServerLeavesItOut() throws {
        XCTAssertNil(try route(#"{"id":"a"}"#).serverName)
        XCTAssertEqual(try route(#"{"serverName":""}"#).serverName, "")
        XCTAssertEqual(try route(#"{"serverName":"b.example.com"}"#).serverName, "b.example.com")
    }
}

final class RouteFormTests: XCTestCase {
    func testSplitHostsFindsLongestDomain() {
        let split = RouteFormParsing.splitHosts(["app.home.example.com"], knownDomains: ["example.com", "home.example.com"])
        XCTAssertEqual(split, .init(subdomain: "app", domains: ["home.example.com"]))
    }

    func testSplitHostsRejectsMixedSubdomains() {
        XCTAssertNil(RouteFormParsing.splitHosts(["a.example.com", "b.example.com"], knownDomains: ["example.com"]))
    }

    func testParseBackend() {
        let backend = RouteFormParsing.parseBackend("https://10.0.0.5:8443")
        XCTAssertEqual(backend?.scheme, "https")
        XCTAssertEqual(backend?.host, "10.0.0.5")
        XCTAssertEqual(backend?.port, "8443")
        XCTAssertNil(RouteFormParsing.parseBackend("N/A"))
        XCTAssertEqual(RouteFormParsing.parseBackend("http://svc/path")?.host, "svc/path")
    }

    func testEmptyHealthCheckReadsAsOff() throws {
        func enabled(_ healthCheck: String) throws -> Bool {
            let json = #"{"id":"a","name":"a","target":"http://10.0.0.5:80","healthCheck":\#(healthCheck)}"#
            let route = try JSONDecoder().decode(Route.self, from: Data(json.utf8))
            return RouteFormParsing.form(from: route, knownDomains: []).healthCheck.enabled
        }
        XCTAssertFalse(try enabled("{}"))
        XCTAssertFalse(try enabled("null"))
        XCTAssertTrue(try enabled(#"{"path":"/health"}"#))
        XCTAssertTrue(try enabled(#"{"interval":"10s"}"#))
    }

    func testEncoderHTTPFields() {
        var form = RouteForm()
        form.name = " media "
        form.subdomain = "media"
        form.domains = ["example.com"]
        form.entryPoints = ["websecure"]
        form.certResolver = "le"
        form.backends = [BackendServer(scheme: "http", host: "10.0.0.9", port: "8096")]
        let fields = RouteFormEncoder.fields(form, agentId: nil)
        let lookup = Dictionary(fields.map { ($0.0, $0.1) }, uniquingKeysWith: { first, _ in first })
        XCTAssertEqual(lookup["serviceName"], "media")
        XCTAssertEqual(lookup["certResolver"], "le")
        XCTAssertEqual(lookup["domains"], "example.com")
        XCTAssertEqual(fields.filter { $0.0 == "targetIp" }.map(\.1), ["10.0.0.9", "", ""])
        XCTAssertTrue(lookup["backendsJsonHttp"]?.contains("10.0.0.9") == true)
    }

    func testEncoderBackendServerName() {
        var form = RouteForm()
        form.name = "a"
        form.backends = [BackendServer(scheme: "https", host: "10.0.0.9", port: "8443")]
        form.backendServerName = " backend.example.com "
        XCTAssertNil(RouteFormEncoder.fields(form, agentId: nil).first { $0.0 == "backendServerName" })
        form.serverNameSupported = true
        XCTAssertEqual(RouteFormEncoder.fields(form, agentId: nil).first { $0.0 == "backendServerName" }?.1, "backend.example.com")
        form.backendServerName = ""
        XCTAssertEqual(RouteFormEncoder.fields(form, agentId: nil).first { $0.0 == "backendServerName" }?.1, "")
        form.protocol = .tcp
        XCTAssertNil(RouteFormEncoder.fields(form, agentId: nil).first { $0.0 == "backendServerName" })
    }

    func testEncoderDisabledTLSSendsSentinel() {
        var form = RouteForm()
        form.name = "a"
        form.tlsEnabled = false
        let fields = RouteFormEncoder.fields(form, agentId: "edge")
        XCTAssertEqual(fields.first { $0.0 == "certResolver" }?.1, RouteForm.certResolverDisabled)
        XCTAssertEqual(fields.first { $0.0 == "agent_id" }?.1, "edge")
    }

    func testValidation() {
        var form = RouteForm()
        XCTAssertNotNil(form.validationError)
        form.name = "bad/name"
        XCTAssertNotNil(form.validationError)
        form.name = "ok"
        form.backends = [BackendServer(host: "10.0.0.1")]
        XCTAssertNil(form.validationError)
        form.protocol = .tcp
        XCTAssertNotNil(form.validationError, "TCP backends need a port")
    }
}

final class LauncherTests: XCTestCase {
    func testGroupsByKeyword() {
        var route = Route(id: "r", name: "jellyfin-app")
        route.rule = "Host(`tv.example.com`)"
        XCTAssertEqual(LauncherBuilder.groupFor(route, config: DashboardConfig()), "Media")
        let app = LauncherBuilder.app(route, config: DashboardConfig())
        XCTAssertEqual(app.url, "https://tv.example.com")
        XCTAssertEqual(app.host, "tv.example.com")
    }

    func testWildcardHasNoLaunchURL() {
        var route = Route(id: "r", name: "x")
        route.rule = "Host(`*.example.com`)"
        XCTAssertNil(LauncherBuilder.app(route, config: DashboardConfig()).url)
    }

    func testIconSlug() {
        var route = Route(id: "r", name: "x")
        route.serviceName = "Grafana-Service@file"
        XCTAssertEqual(RouteIcons.slug(for: route), "grafana")
    }
}

final class DashboardBuilderTests: XCTestCase {
    func testVerdictCountsDownObjects() {
        let routers = ProtoEnvelope(http: [
            TraefikObject("a@file", "file", "enabled", using: ["web"]),
            TraefikObject("b@file", "file", "disabled", using: ["web"]),
        ])
        let snapshot = DashboardBuilder.build(overview: nil, entrypoints: nil, routers: routers, services: nil, middlewares: nil)
        XCTAssertEqual(snapshot.verdict.status, .error)
        XCTAssertEqual(snapshot.cards.first?.total, 2)
        XCTAssertEqual(snapshot.cards.first?.flags.first?.count, 1)
    }

    func testUnreachableWhenNothingListed() {
        let snapshot = DashboardBuilder.build(overview: nil, entrypoints: nil, routers: nil, services: nil, middlewares: nil)
        XCTAssertFalse(snapshot.traefikReachable)
        XCTAssertEqual(snapshot.verdict.status, .warn)
    }

    private func routed(_ name: String, service: String) -> TraefikObject {
        var obj = TraefikObject("\(name)@file", "file", "enabled", using: ["websecure"])
        obj.service = service
        return obj
    }

    private func health(_ state: String, source: String = "ping", error: String? = nil, up: Int? = nil, total: Int? = nil) -> RouteHealth {
        var check = RouteHealth(state: state)
        check.source = source
        check.error = error
        if let up, let total { check.servers = RouteServerTally(up: up, total: total) }
        return check
    }

    func testRouteChecksMarkHealthyRoutersUnreachableOrDegraded() {
        let checks = [
            "routes.yml::a": health(RouteHealth.down, error: "connection refused"),
            "b": health(RouteHealth.degraded, source: "servers", up: 1, total: 2),
            "c": health(RouteHealth.down, source: "traefik", up: 0, total: 2),
        ]
        let a = DashboardBuilder.applyHealth(DashboardBuilder.classifyRouter(routed("a", service: "a-service")), health: checks)
        XCTAssertEqual(a.state, .err)
        XCTAssertTrue(a.down)
        XCTAssertEqual(a.reason, "backend unreachable, connection refused")
        let b = DashboardBuilder.applyHealth(DashboardBuilder.classifyRouter(routed("b", service: "b-service")), health: checks)
        XCTAssertEqual(b.state, .warn)
        XCTAssertEqual(b.reason, "backend degraded, 1 of 2 servers up")
        let c = DashboardBuilder.applyHealth(DashboardBuilder.classifyRouter(routed("c", service: "c-service")), health: checks)
        XCTAssertEqual(c.reason, "backend down, 0 of 2 servers up")
        let disabled = DashboardBuilder.applyHealth(
            DashboardBuilder.classifyRouter(TraefikObject("a@file", "file", "disabled", using: ["websecure"])),
            health: checks
        )
        XCTAssertFalse(disabled.down)
    }

    func testUnreachableRoutesShowOnTheHTTPCardAndVerdict() {
        let snapshot = DashboardBuilder.build(
            overview: nil,
            entrypoints: nil,
            routers: ProtoEnvelope(http: [routed("a", service: "a-service"), routed("b", service: "b-service"), routed("ok", service: "ok-service")]),
            services: ProtoEnvelope(),
            middlewares: ProtoEnvelope(),
            routeHealth: ["a": health(RouteHealth.down), "b": health(RouteHealth.down), "ok": health(RouteHealth.up)]
        )
        let http = snapshot.cards.first { $0.kind == .http }
        XCTAssertEqual(http?.flags.map(\.count), [2])
        XCTAssertEqual(http?.flags.first?.label, "unreachable")
        XCTAssertEqual(snapshot.verdict.status, .error)
        XCTAssertEqual(snapshot.verdict.headline, "2 objects are down")
    }

    func testRouteWhoseServiceIsDownIsNotCountedTwice() {
        let snapshot = DashboardBuilder.build(
            overview: nil,
            entrypoints: nil,
            routers: ProtoEnvelope(http: [routed("a", service: "pool@file")]),
            services: ProtoEnvelope(http: [TraefikObject("pool@file", "file", "enabled", serverStatus: ["x": "DOWN"])]),
            middlewares: ProtoEnvelope(),
            routeHealth: ["a": health(RouteHealth.down)]
        )
        XCTAssertEqual(snapshot.cards.first { $0.kind == .services }?.flags.first?.label, "down")
        XCTAssertEqual(snapshot.verdict.headline, "1 object is down")
    }
}

final class TraefikAdvisoryTests: XCTestCase {
    func testFirstMatchingAdvisoryIsReported() {
        XCTAssertEqual(TraefikAdvisories.firstAffecting("3.7.12")?.id, "CVE-2026-88007")
        XCTAssertEqual(TraefikAdvisories.firstAffecting("v3.7.13")?.id, "GHSA-qm9f-w54v-q2qh")
        XCTAssertEqual(TraefikAdvisories.firstAffecting("3.7.15")?.id, "GHSA-hrpp-p4fc-wwf8")
        XCTAssertEqual(TraefikAdvisories.firstAffecting("2.11.59")?.id, "GHSA-hrpp-p4fc-wwf8")
    }

    func testPatchedAndUnparseableVersionsReportNothing() {
        XCTAssertNil(TraefikAdvisories.firstAffecting("3.7.16"))
        XCTAssertNil(TraefikAdvisories.firstAffecting("2.11.60"))
        XCTAssertNil(TraefikAdvisories.firstAffecting("4.0.0"))
        XCTAssertNil(TraefikAdvisories.firstAffecting("dev"))
        XCTAssertNil(TraefikAdvisories.firstAffecting(nil))
    }

    func testDismissalHidesOnlyThatVersion() {
        let dismissed = ["GHSA-hrpp-p4fc-wwf8": "3.7.15"]
        XCTAssertNil(TraefikAdvisories.notice(version: "v3.7.15", middlewares: [], dismissed: { dismissed[$0] }))
        XCTAssertEqual(TraefikAdvisories.notice(version: "2.11.59", middlewares: [], dismissed: { dismissed[$0] })?.version, "2.11.59")
    }

    func testForwardAuthRaisesPriorityOnlyWhenRelated() {
        let auth = [TraefikObject("sso@file", "file", "enabled", type: "forwardauth")]
        XCTAssertEqual(TraefikAdvisories.notice(version: "3.7.15", middlewares: auth, dismissed: { _ in nil })?.forwardAuthInUse, true)
        XCTAssertEqual(TraefikAdvisories.notice(version: "3.7.13", middlewares: auth, dismissed: { _ in nil })?.forwardAuthInUse, false)
        XCTAssertEqual(TraefikAdvisories.notice(version: "3.7.15", middlewares: [], dismissed: { _ in nil })?.forwardAuthInUse, false)
    }
}

final class CertCleanupTests: XCTestCase {
    private func route(_ json: String) throws -> Route {
        try JSONDecoder().decode(Route.self, from: Data(json.utf8))
    }

    private func usage(_ json: String) throws -> CertUsage {
        try JSONDecoder().decode(CertUsage.self, from: Data(json.utf8))
    }

    func testHostsNeedTLSAndSkipNegatedAndCatchAll() throws {
        XCTAssertEqual(CertCleanup.hosts(of: try route(#"{"tls":true,"rule":"Host(`A.example.com`) || !Host(`b.example.com`) || HostSNI(`*`)"}"#)), ["a.example.com"])
        XCTAssertTrue(CertCleanup.hosts(of: try route(#"{"rule":"Host(`a.example.com`)"}"#)).isEmpty)
    }

    func testFreedOnlyUnusedResolverCertsForTheHosts() throws {
        let certs = [
            CertEntry(resolver: "le", main: "a.example.com"),
            CertEntry(resolver: "le", main: "c.example.com", sans: ["a.example.com"]),
            CertEntry(resolver: "file", main: "a.example.com"),
            CertEntry(resolver: "le", main: "z.example.com"),
        ]
        let report = try usage(#"{"unused_known":true,"certs":[{"resolver":"le","main":"a.example.com","unused":true},{"resolver":"le","main":"c.example.com","unused":false},{"resolver":"file","main":"a.example.com","unused":true},{"resolver":"le","main":"z.example.com","unused":true}]}"#)
        XCTAssertEqual(CertCleanup.freed(by: ["a.example.com"], certs: certs, usage: report).map(\.main), ["a.example.com"])
        XCTAssertTrue(CertCleanup.freed(by: ["a.example.com"], certs: certs, usage: CertUsage(unusedKnown: false)).isEmpty)
        XCTAssertTrue(CertCleanup.freed(by: ["a.example.com"], certs: certs, usage: nil).isEmpty)
    }
}

final class RouteRowIconTests: XCTestCase {
    private let live = Connection(baseURL: URL(string: "https://tm.example.com/")!, apiKey: "k", demo: false)

    private var route: Route {
        var route = Route(id: "grafana@file", name: "grafana")
        route.serviceName = "grafana-service@file"
        return route
    }

    func testRowURLMatchesLauncherWhenEnabled() {
        let context = RouteIconContext(enabled: true, config: DashboardConfig())
        XCTAssertEqual(RouteIcons.rowURLs(for: route, context: context, connection: live).first?.absoluteString,
                       "https://tm.example.com/api/dashboard/icon/grafana")
        XCTAssertEqual(RouteIcons.rowURLs(for: route, context: context, connection: live),
                       RouteIcons.urls(for: route, config: context.config, baseURL: live.baseURL))
    }

    func testRowURLHonoursOverride() {
        var config = DashboardConfig()
        var override = RouteOverride()
        override.iconType = "url"
        override.iconUrl = "https://cdn.example.org/g.png"
        config.routeOverrides[route.id] = override
        let context = RouteIconContext(enabled: true, config: config)
        XCTAssertEqual(RouteIcons.rowURLs(for: route, context: context, connection: live).first?.absoluteString, "https://cdn.example.org/g.png")
    }

    func testNoRowURLWhenDisabledDemoOrDisconnected() {
        let enabled = RouteIconContext(enabled: true, config: DashboardConfig())
        XCTAssertEqual(RouteIcons.rowURLs(for: route, context: RouteIconContext(), connection: live), [])
        XCTAssertEqual(RouteIcons.rowURLs(for: route, context: enabled, connection: nil), [])
        let demo = Connection(baseURL: ConnectionStore.demoBaseURL, apiKey: nil, demo: true)
        XCTAssertEqual(RouteIcons.rowURLs(for: route, context: enabled, connection: demo), [])
    }

    @MainActor
    func testStoreLoadsIconContextFromPrefs() async {
        let store = RoutesStore()
        XCTAssertFalse(store.icons.enabled)
        await store.loadIcons(service: DemoService())
        XCTAssertTrue(store.icons.enabled)
        store.reset()
        XCTAssertFalse(store.icons.enabled)
    }
}
