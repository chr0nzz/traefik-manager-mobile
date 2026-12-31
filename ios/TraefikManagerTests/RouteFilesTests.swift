import XCTest
@testable import TraefikManager

final class PlacedManagerProtocol: URLProtocol, @unchecked Sendable {
    struct Row: Equatable { var id: String; var file: String; var proto = "http"; var enabled = true; var target = "10.0.0.1:80"; var name = "web" }

    nonisolated(unsafe) static var rows: [Row] = []
    nonisolated(unsafe) static var middlewares: [String] = []
    nonisolated(unsafe) static var typed = false
    nonisolated(unsafe) static var placed = false
    nonisolated(unsafe) static var answer: (Int, String)?
    nonisolated(unsafe) static var writes: [(path: String, body: String)] = []
    nonisolated(unsafe) static var reads: [String] = []
    nonisolated(unsafe) static var services: [String] = []
    nonisolated(unsafe) static var accent = ""
    nonisolated(unsafe) static var onWrite: () -> Void = {}
    nonisolated(unsafe) static var healthDelay = 0.0
    nonisolated(unsafe) static var writeDelay = 0.0

    static func reset() {
        rows = []; middlewares = []; typed = false; placed = false; answer = nil; writes = []; reads = []; services = []; accent = ""; onWrite = {}; healthDelay = 0; writeDelay = 0
    }

    override class func canInit(with request: URLRequest) -> Bool { request.url?.host == "placed.invalid" }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }

    private var sentBody: String {
        if let data = request.httpBody { return String(decoding: data, as: UTF8.self) }
        guard let stream = request.httpBodyStream else { return "" }
        stream.open()
        defer { stream.close() }
        var data = Data()
        var buffer = [UInt8](repeating: 0, count: 4096)
        while case let count = stream.read(&buffer, maxLength: buffer.count), count > 0 { data.append(contentsOf: buffer[0 ..< count]) }
        return String(decoding: data, as: UTF8.self)
    }

    override func startLoading() {
        let path = request.url?.path ?? ""
        let get = request.httpMethod == "GET"
        if get { Self.reads.append(request.url?.absoluteString ?? "") } else { Self.writes.append((path, sentBody)); if Self.answer == nil { Self.onWrite() } }
        var out = (200, get ? "{}" : #"{"ok":true}"#)
        if path == "/openapi.yaml" {
            out.1 = "openapi: 3\ninfo:\n  title: API\n  version: 1.17.3\npaths:\n"
                + (Self.typed ? "      originalProtocol: { type: string }\n" : "")
                + (Self.placed ? "      originalConfigFile: { type: string }\n" : "")
        } else if path == "/api/manager/version" {
            out.1 = #"{"version":"1.17.3"}"#
        } else if path.hasSuffix("/routes"), get {
            let apps = Self.rows.map {
                #"{"id":"\#($0.id)","name":"\#($0.name)","protocol":"\#($0.proto)","enabled":\#($0.enabled),"configFile":"\#($0.file)","provider":"file","rule":"Host(`x`)","target":"\#($0.target)"}"#
            }
            out.1 = #"{"apps":[\#(apps.joined(separator: ","))],"middlewares":[\#(Self.middlewares.joined(separator: ","))]}"#
        } else if path == "/api/settings/ui", get {
            out.1 = #"{"ok":true,"ui_prefs":{}\#(Self.accent)}"#
        } else if path == "/api/traefik/services", get {
            out.1 = #"{"http":[\#(Self.services.joined(separator: ","))],"tcp":[],"udp":[]}"#
        } else if let answer = Self.answer {
            out = answer
        } else if path.hasSuffix("/raw"), get {
            out.1 = #"{"raw":"http: {}","configFile":"a.yml","proto":"http","fingerprints":{}}"#
        }
        if path.hasSuffix("/health"), Self.healthDelay > 0 { Thread.sleep(forTimeInterval: Self.healthDelay) }
        if !get, Self.writeDelay > 0 { Thread.sleep(forTimeInterval: Self.writeDelay) }
        let response = HTTPURLResponse(url: request.url!, statusCode: out.0, httpVersion: "HTTP/1.1", headerFields: ["Content-Type": "application/json"])!
        client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
        client?.urlProtocol(self, didLoad: Data(out.1.utf8))
        client?.urlProtocolDidFinishLoading(self)
    }

    override func stopLoading() {}
}

@MainActor
final class RouteFilesTests: XCTestCase {
    private typealias Fake = PlacedManagerProtocol
    private let inA = PlacedManagerProtocol.Row(id: "web", file: "a.yml")
    private let inB = PlacedManagerProtocol.Row(id: "web", file: "b.yml")

    override func setUp() async throws { Fake.reset() }

    private func service(_ agent: String? = "a1") -> LiveService {
        let configuration = URLSessionConfiguration.ephemeral
        configuration.protocolClasses = [PlacedManagerProtocol.self]
        var client = APIClient(baseURL: URL(string: "http://placed.invalid")!, apiKey: nil, agentId: agent)
        client.session = URLSession(configuration: configuration)
        return LiveService(client: client)
    }

    private func loaded(_ service: LiveService) async -> RoutesStore {
        let store = RoutesStore()
        await store.load(service: service, cacheKey: nil)
        return store
    }

    private func editor(_ route: Route, _ service: LiveService) async -> RouteFormModel {
        let model = RouteFormModel()
        await model.load(service: service, editing: route.key)
        model.form.advancedRule = true
        model.form.httpRule = "Host(`x`)"
        model.form.backends = [BackendServer(host: "10.0.0.7", port: "80")]
        return model
    }

    private func form(_ name: String) -> String? {
        var parts = URLComponents()
        parts.percentEncodedQuery = Fake.writes.last?.body
        return parts.queryItems?.last { $0.name == name }?.value
    }

    private var jsonFile: String? {
        ((try? JSONSerialization.jsonObject(with: Data((Fake.writes.last?.body ?? "").utf8))) as? [String: Any])?["configFile"] as? String
    }

    private func route(_ file: String, _ store: RoutesStore) throws -> Route { try XCTUnwrap(store.routes.first { $0.configFile == file }) }

    private func everyCall(_ file: String, _ service: LiveService) async throws {
        let store = await loaded(service)
        let route = try route(file, store)
        let named = file.isEmpty ? nil : file
        let model = await editor(route, service)
        XCTAssertNil(model.error)
        let saved = await model.save(service: service)
        XCTAssertTrue(saved, model.error ?? "")
        XCTAssertEqual(form("originalConfigFile"), named)
        _ = try await store.raw(route.key, service: service)
        let read = try XCTUnwrap(Fake.reads.last { $0.contains("/raw") })
        XCTAssertEqual(read.contains("configFile="), named != nil, read)
        XCTAssertTrue(named == nil || read.contains("configFile=\(file)"), read)
        try await store.saveRaw(route.key, save: RawRouteSave(content: "x"), service: service)
        XCTAssertEqual(jsonFile, named)
        try await store.toggle(route, service: service)
        XCTAssertEqual(jsonFile, named)
        XCTAssertEqual(store.routes.filter { !$0.enabled }.map(\.configFile), [file])
        try await store.delete(route, service: service)
        XCTAssertEqual(form("configFile"), named)
        XCTAssertEqual(form("protocol"), "http")
    }

    func testEveryCallNamesTheFile() async throws {
        Fake.rows = [.init(id: "b.yml::web", file: "b.yml")]
        try await everyCall("b.yml", service(nil))
        Fake.rows = [inB]
        try await everyCall("b.yml", service())
        XCTAssertFalse(Fake.reads.contains { $0.contains("openapi") })
    }

    func testARouteTheListShowsWithoutAFileNamesNone() async throws {
        Fake.rows = [.init(id: "web", file: "")]
        try await everyCall("", service())
    }

    func testOneIdInTwoFilesIsToldApartOnAServerThatKnowsTheFile() async throws {
        Fake.typed = true
        Fake.placed = true
        for file in ["a.yml", "b.yml"] {
            Fake.rows = [inA, inB]
            try await everyCall(file, service())
        }
    }

    func testAMoveNamesTheFileNowAndTheFileToSaveIn() async throws {
        Fake.typed = true
        Fake.placed = true
        Fake.rows = [inA, inB]
        let live = service()
        let model = await editor(try route("a.yml", await loaded(live)), live)
        model.form.configFile = "b.yml"
        _ = await model.save(service: live)
        XCTAssertEqual([form("configFile"), form("originalConfigFile")], ["b.yml", "a.yml"])
    }

    private func refusedTwin(_ work: () async throws -> Void) async {
        let before = Fake.writes.count
        do {
            try await work()
            XCTFail("expected a refusal")
        } catch {
            XCTAssertTrue(error.localizedDescription.hasPrefix("Another route named web exists"), error.localizedDescription)
        }
        XCTAssertEqual(Fake.writes.count, before)
    }

    func testAnOldServerIsNotAskedToSwitchOrOpenOneOfTwoFiles() async throws {
        Fake.rows = [inA, inB]
        let live = service()
        for typed in [false, true] {
            Fake.typed = typed
            let store = await loaded(live)
            for file in ["a.yml", "b.yml"] {
                let route = try route(file, store)
                await refusedTwin { try await store.toggle(route, service: live) }
                await refusedTwin { _ = try await store.raw(route.key, service: live) }
                await refusedTwin { try await store.saveRaw(route.key, save: RawRouteSave(content: "x"), service: live) }
            }
        }
    }

    func testOrdinaryEditsAndDeletesStayAsTheyWereOnAnOldServer() async throws {
        Fake.rows = [inA, inB]
        let live = service()
        let store = await loaded(live)
        let model = await editor(try route("b.yml", store), live)
        XCTAssertNil(model.error)
        let saved = await model.save(service: live)
        XCTAssertTrue(saved, model.error ?? "")
        XCTAssertEqual(form("configFile"), "b.yml")
        try await store.delete(try route("b.yml", store), service: live)
        XCTAssertEqual(form("configFile"), "b.yml")
        XCTAssertEqual(store.routes.map(\.configFile), ["a.yml"])
    }

    func testAnOldServerIsNotAskedToMoveARouteOntoItsNamesake() async throws {
        for agent in ["a1", nil] {
            Fake.reset()
            Fake.rows = agent == nil ? [.init(id: "a.yml::web", file: "a.yml"), .init(id: "b.yml::web", file: "b.yml")] : [inA, inB]
            let live = service(agent)
            for name in ["web", "other"] {
                let model = await editor(try route("a.yml", await loaded(live)), live)
                model.form.configFile = "b.yml"
                model.form.name = name
                let saved = await model.save(service: live)
                XCTAssertFalse(saved)
                XCTAssertTrue(model.error?.hasPrefix("Another route named web exists") == true, model.error ?? "nil")
                XCTAssertEqual(model.form.configFile, "b.yml")
            }
            XCTAssertEqual(Fake.writes.count, 0)
            let model = await editor(try route("a.yml", await loaded(live)), live)
            model.form.configFile = "c.yml"
            let saved = await model.save(service: live)
            XCTAssertTrue(saved, model.error ?? "")
        }
    }

    func testTheAnswersOfANewServerAreShownAndCountAsNothingDone() async throws {
        Fake.typed = true
        Fake.placed = true
        Fake.rows = [inA, inB]
        let live = service()
        let store = await loaded(live)
        let route = try route("a.yml", store)
        let changes = store.changes
        for answer in [
            (404, #"{"ok":false,"message":"T","error":"T"}"#),
            (409, #"{"ok":false,"message":"T","error":"T","code":"route_file_needed","params":{"name":"web","files":"a.yml, b.yml","field":"configFile"}}"#),
            (409, #"{"ok":false,"error":"T","code":"raw_file_unlisted","params":{"file":"a.yml"}}"#),
            (409, #"{"ok":false,"message":"T"}"#),
        ] {
            let model = await editor(route, live)
            Fake.answer = answer
            let saved = await model.save(service: live)
            XCTAssertFalse(saved)
            XCTAssertEqual(model.error, "T")
            let calls: [() async throws -> Void] = [
                { try await store.toggle(route, service: live) },
                { try await store.delete(route, service: live) },
                { _ = try await store.raw(route.key, service: live) },
                { try await store.saveRaw(route.key, save: RawRouteSave(content: "x"), service: live) },
            ]
            for call in calls {
                do {
                    try await call()
                    XCTFail("expected the answer")
                } catch {
                    XCTAssertEqual(error.localizedDescription, "T", answer.1)
                }
            }
            Fake.answer = nil
        }
        XCTAssertEqual(store.changes, changes)
        XCTAssertEqual(store.routes.filter(\.enabled).count, 2)
    }

    func testTheChosenFileStaysChosen() async throws {
        Fake.rows = [inA, inB]
        let store = await loaded(service())
        let key = try route("b.yml", store).key
        XCTAssertEqual(store.routes.chosen(key)?.configFile, "b.yml")
        XCTAssertNil(store.routes.filter { $0.configFile == "a.yml" }.chosen(key))
        XCTAssertEqual(Set(store.routes.map(\.key.id)).count, 2)
    }

    func testTheFileFieldCountsOnlyNextToTheTypeAndTheRunningVersion() {
        let head = "openapi: 3.1.0\ninfo:\n  title: API\n  version: 1.17.4\npaths:\n  about originalConfigFile: no\n"
        let type = "                originalProtocol: { type: string }\n"
        let file = "                originalConfigFile: { type: string }\n"
        XCTAssertTrue(ServerRules.knowsRouteFile(head + type + file, hostVersion: "1.17.4"))
        XCTAssertFalse(ServerRules.knowsRouteFile(head + type, hostVersion: "1.17.4"))
        XCTAssertFalse(ServerRules.knowsRouteFile(head + file, hostVersion: "1.17.4"))
        for version in ["1.17.3", "v1.17.4", "", nil] {
            XCTAssertFalse(ServerRules.knowsRouteFile(head + type + file, hostVersion: version))
        }
        XCTAssertFalse(ServerRules.knowsRouteFile(nil, hostVersion: "1.17.4"))
        let started = Date()
        XCTAssertFalse(ServerRules.knowsRouteFile(head + String(repeating: "\n \t", count: 20_000) + type, hostVersion: "1.17.4"))
        XCTAssertLessThan(Date().timeIntervalSince(started), 5)
    }
}
