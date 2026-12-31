import SwiftUI
import UIKit
import XCTest
@testable import TraefikManager

final class FakeManagerProtocol: URLProtocol {
    nonisolated(unsafe) static var version: String? = "2.0.0-beta.2"
    nonisolated(unsafe) static var routes: [(name: String, proto: String, enabled: Bool)] = []
    nonisolated(unsafe) static var middlewares: [(name: String, type: String)] = []
    nonisolated(unsafe) static var dashboard: (Int, String) = (200, "{}")
    nonisolated(unsafe) static var dashboardDelay = 0.0
    nonisolated(unsafe) static var prefsStatus = 200
    nonisolated(unsafe) static var keepsDashboard = false
    nonisolated(unsafe) static var writes: [(path: String, body: String)] = []

    static func reset() {
        version = "2.0.0-beta.2"
        routes = []
        middlewares = []
        dashboard = (200, "{}")
        dashboardDelay = 0
        prefsStatus = 200
        keepsDashboard = false
        writes = []
    }

    override class func canInit(with request: URLRequest) -> Bool { true }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }

    override func startLoading() {
        var body = request.httpBody ?? Data()
        if body.isEmpty, let stream = request.httpBodyStream {
            stream.open()
            var buffer = [UInt8](repeating: 0, count: 4096)
            while stream.hasBytesAvailable {
                let read = stream.read(&buffer, maxLength: buffer.count)
                if read <= 0 { break }
                body.append(buffer, count: read)
            }
            stream.close()
        }
        let path = request.url?.path ?? ""
        let get = request.httpMethod == "GET"
        if !get { Self.writes.append((path, String(decoding: body, as: UTF8.self))) }
        let answer: (Int, String)
        switch path {
        case _ where path.hasSuffix("/routes") && get:
            let apps = Self.routes.map {
                #"{"id":"a.yml::\#($0.name)","name":"\#($0.name)","protocol":"\#($0.proto)","enabled":\#($0.enabled),"configFile":"a.yml","provider":"file","rule":"R-\#($0.proto)"}"#
            }
            let mws = Self.middlewares.map { #"{"name":"\#($0.name)","type":"\#($0.type)","configFile":"a.yml"}"# }
            answer = (200, #"{"apps":[\#(apps.joined(separator: ","))],"middlewares":[\#(mws.joined(separator: ","))]}"#)
        case "/api/manager/version":
            answer = Self.version.map { (200, #"{"version":"\#($0)"}"#) } ?? (500, "{}")
        case "/api/settings/ui" where get:
            answer = (Self.prefsStatus, #"{"ok":true,"ui_prefs":{}}"#)
        case "/api/dashboard/config" where get:
            answer = Self.dashboard
        case "/api/dashboard/config":
            if Self.keepsDashboard { Self.dashboard = (200, String(decoding: body, as: UTF8.self)) }
            answer = (200, #"{"ok":true}"#)
        default:
            answer = (200, #"{"ok":true}"#)
        }
        if path == "/api/dashboard/config", Self.dashboardDelay > 0 { Thread.sleep(forTimeInterval: Self.dashboardDelay) }
        let response = HTTPURLResponse(url: request.url!, statusCode: answer.0, httpVersion: "HTTP/1.1", headerFields: ["Content-Type": "application/json"])!
        client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
        client?.urlProtocol(self, didLoad: Data(answer.1.utf8))
        client?.urlProtocolDidFinishLoading(self)
    }

    override func stopLoading() {}
}

private struct DetailHost: View {
    @State var path: NavigationPath

    var body: some View {
        NavigationStack(path: $path) {
            Color.clear
                .navigationTitle("root")
                .navigationDestination(for: RouteKey.self) { RouteDetailView(routeKey: $0, message: .constant(nil)) }
                .navigationDestination(for: MiddlewareKey.self) { MiddlewareDetailView(key: $0, usage: [:], message: .constant(nil)) }
        }
    }
}

@MainActor
final class ChosenItemTests: XCTestCase {
    override func setUp() async throws { FakeManagerProtocol.reset() }

    private func service(agent: String? = nil) -> LiveService {
        let configuration = URLSessionConfiguration.ephemeral
        configuration.protocolClasses = [FakeManagerProtocol.self]
        let client = APIClient(baseURL: URL(string: "https://tm.example.com")!, apiKey: "k", agentId: agent,
                               languageTag: { nil }, session: URLSession(configuration: configuration))
        return LiveService(client: client)
    }

    private func loaded(_ service: LiveService) async -> RoutesStore {
        let store = RoutesStore()
        await store.load(service: service, cacheKey: nil)
        return store
    }

    private func refused(_ start: String, _ work: () async throws -> Void) async {
        do {
            try await work()
            XCTFail("expected a refusal")
        } catch {
            XCTAssertTrue(error.localizedDescription.hasPrefix(start), error.localizedDescription)
        }
    }

    func testTheKeyOfTheTappedRouteFindsThatRoute() async throws {
        FakeManagerProtocol.routes = [("same", "http", true), ("same", "tcp", true), ("same", "udp", false)]
        let store = await loaded(service())
        for route in store.routes {
            XCTAssertEqual(store.routes.chosen(route.key)?.protocol, route.protocol)
        }
        XCTAssertEqual(Set(store.routes.map(\.key.id)).count, 3)
        let udp = try XCTUnwrap(store.routes.last)
        let before = RouteKey(routeId: udp.id, proto: "udp", enabled: true)
        XCTAssertEqual(store.routes.chosen(before)?.protocol, "udp")
    }

    func testDeletingTheTcpRouteNamesIt() async throws {
        FakeManagerProtocol.routes = [("same", "http", true), ("same", "tcp", true)]
        let live = service()
        let store = await loaded(live)
        try await store.delete(try XCTUnwrap(store.routes.last), service: live)
        XCTAssertEqual(FakeManagerProtocol.writes.count, 1)
        XCTAssertTrue(FakeManagerProtocol.writes[0].body.contains("protocol=tcp"))
        XCTAssertEqual(store.routes.map(\.protocol), ["http"])
    }

    func testAnOlderServerIsNotAskedWhenItCouldHitAnother() async throws {
        FakeManagerProtocol.routes = [("same", "http", true), ("same", "tcp", true)]
        FakeManagerProtocol.middlewares = [("allow", "http"), ("allow", "tcp")]
        for (version, agent) in [("1.17.3", nil), ("1.17.0", "a1"), (nil, nil)] as [(String?, String?)] {
            FakeManagerProtocol.version = version
            let live = service(agent: agent)
            let store = await loaded(live)
            let tcp = try XCTUnwrap(store.routes.last)
            await refused("Another route named same exists (HTTP · a.yml)") { try await store.delete(tcp, service: live) }
        }
        FakeManagerProtocol.version = "1.17.2"
        let live = service()
        let store = await loaded(live)
        let allow = try XCTUnwrap(store.snapshot?.middlewares.last)
        await refused("Another middleware named allow exists (HTTP · a.yml)") { _ = try await store.delete(allow, force: true, service: live) }
        XCTAssertTrue(FakeManagerProtocol.writes.isEmpty)
        FakeManagerProtocol.version = "1.17.3"
        _ = try await store.delete(allow, force: false, service: live)
        XCTAssertTrue(FakeManagerProtocol.writes[0].body.contains("mwProtocol=tcp"))
    }

    func testAnOlderServerDeletesBesideADisabledRoute() async throws {
        FakeManagerProtocol.version = "1.17.3"
        FakeManagerProtocol.routes = [("same", "http", false), ("same", "tcp", true)]
        let live = service()
        let store = await loaded(live)
        try await store.delete(try XCTUnwrap(store.routes.last), service: live)
        XCTAssertTrue(FakeManagerProtocol.writes[0].body.contains("enabled=true"))
    }

    func testToggleRawAndEditRefuseASharedId() async throws {
        FakeManagerProtocol.routes = [("same", "http", true), ("same", "tcp", true)]
        let live = service()
        let store = await loaded(live)
        let tcp = try XCTUnwrap(store.routes.last)
        let start = "Another route named same exists"
        await refused(start) { try await store.toggle(tcp, service: live) }
        await refused(start) { _ = try await store.raw(tcp.key, service: live) }
        await refused(start) { try await store.saveRaw(tcp.key, save: RawRouteSave(content: "x"), service: live) }
        let form = RouteFormModel()
        await form.load(service: live, editing: tcp.key)
        XCTAssertTrue(form.error?.hasPrefix(start) == true)
        let saved = await form.save(service: live)
        XCTAssertFalse(saved)
        XCTAssertTrue(FakeManagerProtocol.writes.isEmpty)
    }

    func testAMissingRouteDoesNotBecomeANewOne() async {
        let form = RouteFormModel()
        await form.load(service: service(), editing: RouteKey(routeId: "a.yml::gone", proto: "http", enabled: true))
        XCTAssertTrue(form.error?.hasPrefix("gone has changed") == true)
        let saved = await form.save(service: service())
        XCTAssertFalse(saved)
        XCTAssertTrue(FakeManagerProtocol.writes.isEmpty)
    }

    func testMiddlewaresThatShareANameAreCountedApart() throws {
        let decoder = JSONDecoder()
        let both = try decoder.decode([MiddlewareDef].self, from: Data(#"[{"name":"allow","type":"http"},{"name":"allow","type":"tcp"}]"#.utf8))
        let routes = try decoder.decode([Route].self, from: Data(#"[{"id":"x","name":"x","protocol":"tcp","middlewares":["allow@file"]}]"#.utf8))
        XCTAssertEqual(MiddlewareUsage.counts(routes: routes, middlewares: both), ["http:allow": 0, "tcp:allow": 1])
    }

    func testAnUnreadDashboardIsNeverReplaced() async throws {
        let live = service()
        let store = LauncherStore()
        for answer in [(500, "{}"), (200, #"{"custom_groups":"broken"}"#), (200, #"{"route_overrides":[1]}"#)] {
            FakeManagerProtocol.dashboard = answer
            await refused("The dashboard settings could not be read") { try await store.addGroup("Lab", service: live, routes: []) }
        }
        XCTAssertTrue(FakeManagerProtocol.writes.isEmpty)
        FakeManagerProtocol.dashboard = (200, #"{"custom_groups":[{"name":"Old"}],"route_overrides":{"x":{"group":"Old"}},"group_order":[1,"Old"]}"#)
        try await store.addGroup("Lab", service: live, routes: [])
        let sent = try JSONDecoder().decode(DashboardConfig.self, from: Data(FakeManagerProtocol.writes[0].body.utf8))
        XCTAssertEqual(sent.customGroups.map(\.name), ["Old", "Lab"])
        XCTAssertEqual(sent.routeOverrides["x"]?.group, "Old")
        XCTAssertEqual(store.config.groupOrder, ["Old"])
    }

    func testTwoQuickDashboardEditsBothSurvive() async throws {
        FakeManagerProtocol.dashboard = (200, #"{"custom_groups":[{"name":"Old"}],"route_overrides":{}}"#)
        FakeManagerProtocol.keepsDashboard = true
        FakeManagerProtocol.dashboardDelay = 0.1
        let live = service()
        let store = LauncherStore()
        async let one: Void = store.addGroup("One", service: live, routes: [])
        async let two: Void = store.addGroup("Two", service: live, routes: [])
        async let gone: Void = store.removeGroup("Old", service: live, routes: [])
        async let hide: Void = store.setHidden(true, routeId: "a.yml::web", service: live, routes: [])
        _ = try await (one, two, gone, hide)
        let now = try JSONDecoder().decode(DashboardConfig.self, from: Data(FakeManagerProtocol.dashboard.1.utf8))
        XCTAssertEqual(Set(now.customGroups.map(\.name)), ["One", "Two"])
        XCTAssertEqual(now.routeOverrides["a.yml::web"]?.hidden, true)
        XCTAssertEqual(store.config.customGroups.count, 2)
        XCTAssertFalse(store.saving)
    }

    func testAFailedDashboardEditDoesNotStopTheNext() async throws {
        let live = service()
        let store = LauncherStore()
        FakeManagerProtocol.dashboard = (500, "{}")
        await refused("The dashboard settings could not be read") { try await store.addGroup("One", service: live, routes: []) }
        FakeManagerProtocol.dashboard = (200, "{}")
        try await store.addGroup("Two", service: live, routes: [])
        XCTAssertEqual(store.config.customGroups.map(\.name), ["Two"])
    }

    func testNamesWithSpecialCharactersOpenTheRightRoute() async throws {
        let names = ["50% off", "a/b c", "web@home", "x::y", "100%2Fz", "a?b#c&d=e"]
        FakeManagerProtocol.routes = names.flatMap { [($0, "http", true), ($0, "tcp", true)] }
        FakeManagerProtocol.middlewares = names.flatMap { [($0, "http"), ($0, "tcp")] }
        let app = AppModel()
        await app.routes.load(service: service(), cacheKey: nil)
        XCTAssertEqual(app.routes.routes.count, names.count * 2)
        for route in app.routes.routes {
            let shown = try XCTUnwrap(app.routes.routes.chosen(route.key))
            XCTAssertEqual([shown.name, shown.protocol], [route.name, route.protocol])
        }
        let all = app.routes.snapshot?.middlewares ?? []
        for middleware in all {
            let shown = try XCTUnwrap(all.chosen(middleware.key))
            XCTAssertEqual([shown.name, shown.type], [middleware.name, middleware.type])
        }
        for name in names {
            let route = try XCTUnwrap(app.routes.routes.first { $0.name == name && $0.protocol == "tcp" })
            let middleware = try XCTUnwrap(all.first { $0.name == name && $0.type == "tcp" })
            for path in [NavigationPath([route.key]), NavigationPath([middleware.key])] {
                let title = try await openedTitle(path, app: app)
                XCTAssertEqual(title, name)
            }
        }
    }

    private func openedTitle(_ path: NavigationPath, app: AppModel) async throws -> String? {
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
        let window = UIWindow(windowScene: scene)
        window.rootViewController = UIHostingController(rootView: DetailHost(path: path).environment(app))
        window.makeKeyAndVisible()
        defer { window.isHidden = true }
        for _ in 0..<60 {
            if let title = bar(in: window)?.topItem?.title, title != "root" { return title }
            try await Task.sleep(for: .milliseconds(50))
        }
        return nil
    }

    private func bar(in view: UIView) -> UINavigationBar? {
        (view as? UINavigationBar) ?? view.subviews.lazy.compactMap { self.bar(in: $0) }.first
    }

    func testACertificateOfferStaysWithItsServer() async throws {
        let host = service()
        let agent = service(agent: "a1")
        let store = RoutesStore()
        let cert = try JSONDecoder().decode(CertEntry.self, from: Data(#"{"resolver":"le","main":"x.example.com"}"#.utf8))
        store.offer([cert], routeName: "x", from: host, now: agent)
        XCTAssertNil(store.certOffer)
        store.offer([], routeName: "x", from: host, now: host)
        XCTAssertNil(store.certOffer)
        store.offer([cert], routeName: "x", from: host, now: host)
        let offer = try XCTUnwrap(store.certOffer)
        await refused("The active server has changed") { _ = try await store.removeOffered(offer, now: agent) }
        await refused("The active server has changed") { _ = try await store.removeOffered(offer, now: nil) }
        XCTAssertTrue(FakeManagerProtocol.writes.isEmpty)
        _ = try await store.removeOffered(offer, now: host)
        XCTAssertEqual(FakeManagerProtocol.writes.map(\.path), ["/api/certs/delete"])
    }

    func testALaterSuccessDoesNotHideAnEarlierFailure() {
        var errors = EditErrors()
        errors.started(others: false)
        errors.started(others: true)
        errors.failed("first")
        XCTAssertEqual(errors.text, "first")
        errors.started(others: true)
        XCTAssertEqual(errors.text, "first")
        errors.started(others: false)
        XCTAssertNil(errors.text)
    }

    func testTheLayoutIsOnlySavedAfterItWasRead() async throws {
        let store = LauncherStore()
        let live = service()
        try await store.setDensity(.icons, service: live)
        XCTAssertEqual(FakeManagerProtocol.writes.map(\.path), ["/api/settings/ui"])
        FakeManagerProtocol.prefsStatus = 500
        await refused("") { try await store.setDensity(.list, service: live) }
        XCTAssertEqual(store.density, .icons)
        XCTAssertEqual(FakeManagerProtocol.writes.count, 1)
    }

    func testASecondRawSaveWhileOneRunsDoesNothing() async throws {
        let flow = RawSaveFlow()
        var sends = 0
        let slow: RawSaveFlow.Send = { _ in
            sends += 1
            try await Task.sleep(for: .milliseconds(200))
        }
        async let first = flow.start(RawRouteSave(content: "a"), send: slow)
        try await Task.sleep(for: .milliseconds(50))
        let second = await flow.start(RawRouteSave(content: "b"), send: slow)
        let saved = await first
        XCTAssertTrue(saved)
        XCTAssertFalse(second)
        XCTAssertEqual(sends, 1)
    }

    func testAServerChangeClosesTheEditorAndRefusesItsSave() async throws {
        let host = service()
        XCTAssertTrue(AppModel.same(host, service()))
        XCTAssertFalse(AppModel.same(host, service(agent: "a1")))
        XCTAssertFalse(AppModel.same(host, DemoService()))
        XCTAssertFalse(AppModel.same(host, nil))

        let app = AppModel()
        let before = app.activeAgentId
        var dismissed = false
        app.sheet = ShellSheet(content: { AnyView(EmptyView()) }, onDismiss: { dismissed = true })
        await app.switchServer(to: "tm280-test")
        XCTAssertNil(app.sheet)
        XCTAssertTrue(dismissed)
        await app.switchServer(to: before)
        XCTAssertEqual(app.activeAgentId, before)
    }
}
