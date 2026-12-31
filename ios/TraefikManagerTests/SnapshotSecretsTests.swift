import XCTest
@testable import TraefikManager

final class SecretsStubProtocol: URLProtocol {
    nonisolated(unsafe) static var replies: [String: String] = [:]
    nonisolated(unsafe) static var failing = false

    override class func canInit(with request: URLRequest) -> Bool { true }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }

    override func startLoading() {
        if Self.failing {
            client?.urlProtocol(self, didFailWithError: URLError(.notConnectedToInternet))
            return
        }
        let path = request.url?.path ?? ""
        let body = Self.replies[path] ?? "{}"
        let response = HTTPURLResponse(url: request.url!, statusCode: 200, httpVersion: "HTTP/1.1", headerFields: ["Content-Type": "application/json"])!
        client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
        client?.urlProtocol(self, didLoad: Data(body.utf8))
        client?.urlProtocolDidFinishLoading(self)
    }

    override func stopLoading() {}
}

@MainActor
final class SnapshotSecretsTests: XCTestCase {
    private let base = URL(string: "https://secrets.example.com")!

    private let secrets = ["HASHSECRET", "PLUGINKEYSECRET", "AUTHTOKENSECRET", "BACKENDPASSSECRET", "PARSEERRORSECRET"]

    private let routesBody = #"""
    {"apps":[{"id":"routes.yml::app","name":"app","rule":"Host(`app.example.com`)","enabled":true,
    "target":"http://admin:BACKENDPASSSECRET@10.0.0.5:80","servers":["http://admin:BACKENDPASSSECRET@10.0.0.5:80"],
    "compositeChildren":[{"name":"c","url":"https://u:BACKENDPASSSECRET@10.0.0.6"}]}],
    "middlewares":[
    {"name":"auth","type":"http","configFile":"mw.yml","yaml":"basicAuth:\n  users:\n    - admin:HASHSECRET\n"},
    {"name":"plug","type":"http","configFile":"mw.yml","yaml":"plugin:\n  demo:\n    apiKey: PLUGINKEYSECRET\n"},
    {"name":"fwd","type":"http","configFile":"mw.yml","yaml":"forwardAuth:\n  address: https://auth.example.com/?token=AUTHTOKENSECRET\n"}],
    "configErrors":[{"file":"bad.yml","error":"line 3: password: PARSEERRORSECRET"}]}
    """#

    private var directory: URL {
        FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask)[0].appendingPathComponent("snapshots", isDirectory: true)
    }

    private var key: String { SnapshotStore.key(baseURL: base, agentId: nil) }

    private func service() -> LiveService {
        let configuration = URLSessionConfiguration.ephemeral
        configuration.protocolClasses = [SecretsStubProtocol.self]
        let client = APIClient(baseURL: base, apiKey: "k", agentId: nil,
                               languageTag: { nil }, session: URLSession(configuration: configuration))
        return LiveService(client: client)
    }

    private func savedText() -> String {
        let names = (try? FileManager.default.contentsOfDirectory(atPath: directory.path)) ?? []
        return names.filter { $0.hasSuffix(".json") }
            .compactMap { try? String(contentsOf: directory.appendingPathComponent($0), encoding: .utf8) }
            .joined(separator: "\n")
    }

    override func setUp() {
        super.setUp()
        SnapshotStore.clear()
        SecretsStubProtocol.failing = false
        SecretsStubProtocol.replies = [
            "/api/routes": routesBody,
            "/api/traefik/middlewares": #"{"http":[{"name":"plug@file","provider":"file","status":"enabled","plugin":{"demo":{"apiKey":"PLUGINKEYSECRET"}}}]}"#,
            "/api/traefik/services": #"{"http":[{"name":"app@file","provider":"file","status":"enabled","serverStatus":{"http://admin:BACKENDPASSSECRET@10.0.0.5:80":"UP"}}]}"#,
            "/api/routes/health": #"{"routes":{"routes.yml::app":{"state":"degraded","error":"GET http://admin:BACKENDPASSSECRET@10.0.0.5:80 refused","down_servers":["http://admin:BACKENDPASSSECRET@10.0.0.5:80"]}}}"#,
        ]
        SnapshotStore.claim(base)
    }

    override func tearDown() {
        SnapshotStore.clear()
        SecretsStubProtocol.failing = false
        super.tearDown()
    }

    func testSavedRoutesSnapshotHoldsNoMiddlewareYamlOrCredentials() async {
        let routes = RoutesStore()
        await routes.load(service: service(), cacheKey: key)
        XCTAssertTrue(routes.liveMiddlewares?.first { $0.name == "auth" }?.yaml.contains("HASHSECRET") == true)
        let saved = savedText()
        XCTAssertTrue(saved.contains("routes.yml::app"))
        XCTAssertTrue(saved.contains("\"auth\""))
        for secret in secrets {
            XCTAssertFalse(saved.contains(secret), "saved file contains \(secret)")
        }
    }

    func testSavedDashboardSnapshotHoldsNoPluginConfigOrBackendCredentials() async {
        let dashboard = DashboardStore()
        await dashboard.refresh(service: service(), cacheKey: key)
        XCTAssertNotNil(dashboard.raw?.middlewares?.http.first?.plugin)
        XCTAssertTrue(dashboard.raw?.services?.http.first?.serverStatus?.keys.first?.contains("BACKENDPASSSECRET") == true)
        XCTAssertEqual(dashboard.raw?.routeHealth?["routes.yml::app"]?.downServers.count, 1)
        let saved = savedText()
        XCTAssertTrue(saved.contains("plug@file"))
        XCTAssertTrue(saved.contains("app@file"))
        XCTAssertTrue(saved.contains("10.0.0.5:80"))
        XCTAssertFalse(saved.contains("PLUGINKEYSECRET"))
        XCTAssertFalse(saved.contains("BACKENDPASSSECRET"))
    }

    func testRestoredRoutesAreNotLiveAndOfferNoYaml() async {
        let first = RoutesStore()
        await first.load(service: service(), cacheKey: key)
        let restored = RoutesStore()
        restored.restore(cacheKey: key)
        XCTAssertEqual(restored.snapshot?.middlewares.map(\.name), ["auth", "plug", "fwd"])
        XCTAssertFalse(restored.live)
        XCTAssertNil(restored.liveMiddlewares)
        XCTAssertTrue(restored.snapshot?.middlewares.allSatisfy { $0.yaml.isEmpty } == true)
        XCTAssertEqual(restored.routes.first?.target, "http://10.0.0.5:80")
    }

    func testPlantedYamlInACachedFileIsStrippedWhenRead() throws {
        let file = directory.appendingPathComponent("routes-\(key).json")
        let planted = #"{"routes":[{"id":"x","target":"http://a:BACKENDPASSSECRET@h"}],"middlewares":[{"name":"auth","yaml":"HASHSECRET"}],"configErrors":[{"file":"f","error":"PARSEERRORSECRET"}],"services":{"http":[],"tcp":[],"udp":[]}}"#
        try Data(planted.utf8).write(to: file)
        let routes = RoutesStore()
        routes.restore(cacheKey: key)
        XCTAssertEqual(routes.snapshot?.middlewares.first?.yaml, "")
        XCTAssertEqual(routes.snapshot?.configErrors.count, 0)
        XCTAssertEqual(routes.routes.first?.target, "http://h")
    }

    func testMiddlewareDetailUsesLiveDataNotTheCache() async {
        let first = RoutesStore()
        await first.load(service: service(), cacheKey: key)
        let routes = RoutesStore()
        routes.restore(cacheKey: key)
        XCTAssertNil(routes.liveMiddlewares)
        await routes.load(service: service(), cacheKey: key)
        XCTAssertTrue(routes.live)
        XCTAssertTrue(routes.liveMiddlewares?.first { $0.name == "auth" }?.yaml.contains("HASHSECRET") == true)
    }

    func testOfflineKeepsTheCachedListWithoutYaml() async {
        let first = RoutesStore()
        await first.load(service: service(), cacheKey: key)
        SecretsStubProtocol.failing = true
        let routes = RoutesStore()
        await routes.load(service: service(), cacheKey: key)
        XCTAssertEqual(routes.snapshot?.middlewares.count, 3)
        XCTAssertNil(routes.liveMiddlewares)
        XCTAssertNotNil(routes.error)
        XCTAssertFalse(routes.loading)
    }

    func testMiddlewareFormLoadsLiveYamlWhenOnlyTheCacheIsKnown() async {
        let model = MiddlewareFormModel()
        await model.load(service: service(), editing: MiddlewareKey(type: "http", name: "auth", configFile: "mw.yml"), middlewares: nil)
        XCTAssertTrue(model.yaml.contains("HASHSECRET"))
        XCTAssertNil(model.error)
    }

    func testOlderFormatSnapshotsAreDiscarded() throws {
        SnapshotStore.clear()
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        try Data(key.utf8).write(to: directory.appendingPathComponent("owner"))
        let old = directory.appendingPathComponent("routes-\(key).json")
        try Data(#"{"routes":[],"middlewares":[{"name":"auth","yaml":"basicAuth: HASHSECRET"}],"configErrors":[],"services":{"http":[],"tcp":[],"udp":[]}}"#.utf8).write(to: old)
        XCTAssertNotNil(SnapshotStore.read(RoutesSnapshot.self, name: "routes", key: key))
        SnapshotStore.claim(base)
        XCTAssertFalse(FileManager.default.fileExists(atPath: old.path))
        XCTAssertNil(SnapshotStore.read(RoutesSnapshot.self, name: "routes", key: key))
        XCTAssertFalse(savedText().contains("HASHSECRET"))
    }

    func testUserInfoIsRemovedFromURLs() {
        XCTAssertEqual(URLUserInfo.strip("http://admin:p@ss@10.0.0.5:80/x"), "http://10.0.0.5:80/x")
        XCTAssertEqual(URLUserInfo.strip("https://h/?a=b@c"), "https://h/?a=b@c")
        XCTAssertEqual(URLUserInfo.strip("10.0.0.5:80"), "10.0.0.5:80")
        XCTAssertEqual(URLUserInfo.strip("dial http://u:p@h:80 failed"), "dial http://h:80 failed")
    }
}
