import XCTest
@testable import TraefikManager

final class LauncherStubProtocol: URLProtocol {
    nonisolated(unsafe) static var replies: [String: String] = [:]
    nonisolated(unsafe) static var seen: [String] = []

    override class func canInit(with request: URLRequest) -> Bool { true }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }

    override func startLoading() {
        let path = request.url?.path ?? ""
        Self.seen.append(path)
        let body = Self.replies[path] ?? "{}"
        let response = HTTPURLResponse(url: request.url!, statusCode: 200, httpVersion: "HTTP/1.1", headerFields: ["Content-Type": "application/json"])!
        client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
        client?.urlProtocol(self, didLoad: Data(body.utf8))
        client?.urlProtocolDidFinishLoading(self)
    }

    override func stopLoading() {}
}

@MainActor
final class LauncherGate {
    var release: CheckedContinuation<Void, Never>?
}

@MainActor
final class LauncherCacheTests: XCTestCase {
    private let first = URL(string: "https://one.example.com")!
    private let second = URL(string: "https://two.example.com")!

    private func service() -> LiveService {
        let configuration = URLSessionConfiguration.ephemeral
        configuration.protocolClasses = [LauncherStubProtocol.self]
        let client = APIClient(baseURL: first, apiKey: "k", agentId: nil,
                               languageTag: { nil }, session: URLSession(configuration: configuration))
        return LiveService(client: client)
    }

    private func route(_ name: String, enabled: Bool = true) -> Route {
        var route = Route(id: "routes.yml::\(name)", name: name)
        route.rule = "Host(`\(name).example.com`)"
        route.enabled = enabled
        return route
    }

    private func config(_ name: String, display: String) -> DashboardConfig {
        var config = DashboardConfig()
        var override = RouteOverride()
        override.displayName = display
        config.routeOverrides["routes.yml::\(name)"] = override
        return config
    }

    private func names(_ store: LauncherStore) -> [String] {
        store.groups.flatMap { $0.apps.map(\.name) }
    }

    private func seed(_ baseURL: URL, name: String) -> String {
        SnapshotStore.claim(baseURL)
        let key = SnapshotStore.key(baseURL: baseURL, agentId: nil)
        SnapshotStore.write(RoutesSnapshot(routes: [route(name, enabled: false)], middlewares: [], configErrors: []), name: "routes", key: key)
        SnapshotStore.write(LauncherCache(config: config(name, display: "Cached \(name)"), density: "icons"), name: LauncherStore.snapshotName, key: key)
        return key
    }

    private func cachedFiles() -> [String] {
        let base = FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask)[0].appendingPathComponent("snapshots")
        let names = (try? FileManager.default.contentsOfDirectory(atPath: base.path)) ?? []
        return names.filter { $0.hasSuffix(".json") }
    }

    override func setUp() {
        super.setUp()
        SnapshotStore.clear()
        LauncherStubProtocol.seen = []
        LauncherStubProtocol.replies = [
            "/api/dashboard/config": #"{"route_overrides":{"routes.yml::fresh":{"display_name":"Live fresh"}}}"#,
            "/api/settings/ui": #"{"ok":true,"ui_prefs":{"dashPodDensity":"list"}}"#,
        ]
    }

    override func tearDown() {
        SnapshotStore.clear()
        super.tearDown()
    }

    func testCachedLauncherShowsBeforeTheNetworkReturns() async {
        let key = seed(first, name: "cached")
        let routes = RoutesStore()
        let launcher = LauncherStore()
        routes.restore(cacheKey: key)
        launcher.restore(cacheKey: key, routes: routes.routes)
        XCTAssertEqual(names(launcher), ["Cached cached"])
        XCTAssertEqual(launcher.density, .icons)
        XCTAssertEqual(launcher.groups.first?.apps.first?.route.enabled, false)

        let gate = LauncherGate()
        let live = service()
        let fresh = route("fresh")
        let loading = Task {
            await launcher.load(service: live, cacheKey: key) {
                await withCheckedContinuation { gate.release = $0 }
                return [fresh]
            }
        }
        while gate.release == nil { await Task.yield() }
        XCTAssertEqual(names(launcher), ["Cached cached"])
        gate.release?.resume()
        await loading.value
        XCTAssertEqual(names(launcher), ["Live fresh"])
    }

    func testARefreshReplacesTheCachedLauncherAndIsSaved() async throws {
        let key = seed(first, name: "cached")
        let launcher = LauncherStore()
        launcher.restore(cacheKey: key, routes: [route("cached", enabled: false)])
        XCTAssertEqual(names(launcher), ["Cached cached"])

        await launcher.load(service: service(), cacheKey: key) { [self.route("fresh")] }
        XCTAssertEqual(names(launcher), ["Live fresh"])
        XCTAssertEqual(launcher.density, .list)
        let saved = try XCTUnwrap(SnapshotStore.read(LauncherCache.self, name: LauncherStore.snapshotName, key: key))
        XCTAssertEqual(saved.config.routeOverrides["routes.yml::fresh"]?.displayName, "Live fresh")
        XCTAssertEqual(saved.density, "list")
    }

    func testAnotherConnectionsLauncherIsNeverShownAndIsRemoved() {
        _ = seed(second, name: "other")
        XCTAssertFalse(cachedFiles().isEmpty)
        SnapshotStore.claim(first)
        XCTAssertTrue(cachedFiles().isEmpty)

        let key = SnapshotStore.key(baseURL: first, agentId: nil)
        let routes = RoutesStore()
        let launcher = LauncherStore()
        routes.restore(cacheKey: key)
        launcher.restore(cacheKey: key, routes: [route("other")])
        XCTAssertNil(routes.snapshot)
        XCTAssertTrue(launcher.groups.isEmpty)
    }

    func testTheSameConnectionKeepsItsCache() {
        let key = seed(first, name: "cached")
        SnapshotStore.claim(first)
        XCTAssertNotNil(SnapshotStore.read(LauncherCache.self, name: LauncherStore.snapshotName, key: key))
    }

    func testDemoModeIsNeverCached() async {
        SnapshotStore.claim(nil)
        let key = SnapshotStore.key(baseURL: ConnectionStore.demoBaseURL, agentId: nil)
        let launcher = LauncherStore()
        await launcher.load(service: DemoService(), cacheKey: key) { [self.route("demo")] }
        XCTAssertFalse(launcher.groups.isEmpty)
        XCTAssertNil(SnapshotStore.read(LauncherCache.self, name: LauncherStore.snapshotName, key: key))
        XCTAssertTrue(cachedFiles().isEmpty)
    }
}
