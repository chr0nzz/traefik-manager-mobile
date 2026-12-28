import XCTest
@testable import TraefikManager

final class TypedManagerProtocol: URLProtocol {
    nonisolated(unsafe) static var typed = false
    nonisolated(unsafe) static var spec: (Int, String)?
    nonisolated(unsafe) static var describes = "1.17.3"
    nonisolated(unsafe) static var version = (200, #"{"version":"1.17.3"}"#)
    nonisolated(unsafe) static var shown: String?
    nonisolated(unsafe) static var policies: [URLRequest.CachePolicy] = []
    nonisolated(unsafe) static var refusal: (path: String, body: String)?
    nonisolated(unsafe) static var routes: [(proto: String, enabled: Bool)] = []
    nonisolated(unsafe) static var writes: [(path: String, body: String)] = []
    nonisolated(unsafe) static var reads: [String] = []

    static func reset() {
        typed = false
        spec = nil
        describes = "1.17.3"
        version = (200, #"{"version":"1.17.3"}"#)
        shown = nil
        policies = []
        refusal = nil
        routes = []
        writes = []
        reads = []
    }

    override class func canInit(with request: URLRequest) -> Bool { true }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }
    override func stopLoading() {}

    private var sentBody: String {
        if let body = request.httpBody { return String(decoding: body, as: UTF8.self) }
        guard let stream = request.httpBodyStream else { return "" }
        stream.open()
        defer { stream.close() }
        var body = Data()
        var buffer = [UInt8](repeating: 0, count: 4096)
        while stream.hasBytesAvailable {
            let read = stream.read(&buffer, maxLength: buffer.count)
            if read <= 0 { break }
            body.append(buffer, count: read)
        }
        return String(decoding: body, as: UTF8.self)
    }

    private func raw() -> (Int, String) {
        if let shown = Self.shown { return (200, #"{"raw":"x: {}","configFile":"a.yml"\#(shown),"fingerprints":{}}"#) }
        let sent = URLComponents(url: request.url!, resolvingAgainstBaseURL: false)?.queryItems?.first { $0.name == "protocol" }?.value
        let live = Self.routes.filter(\.enabled).map(\.proto).sorted()
        guard let proto = Self.typed && sent != nil ? live.first(where: { $0 == sent }) : live.first else {
            return (404, #"{"error":"Route not found"}"#)
        }
        return (200, #"{"raw":"\#(proto): {}","configFile":"a.yml","proto":"\#(proto)","fingerprints":{}}"#)
    }

    override func startLoading() {
        let path = request.url?.path ?? ""
        let get = request.httpMethod == "GET"
        if get { Self.reads.append(request.url?.absoluteString ?? "") } else { Self.writes.append((path, sentBody)) }
        if path == "/openapi.yaml" { Self.policies.append(request.cachePolicy) }
        let answer: (Int, String)
        switch path {
        case _ where !get && Self.refusal.map { path.hasSuffix($0.path) } == true:
            answer = (409, Self.refusal!.body)
        case "/openapi.yaml":
            answer = Self.spec ?? (200, "openapi: 3\ninfo:\n  title: API\n  version: \(Self.describes)\n  description: no originalProtocol: here\n" + (Self.typed ? "                originalProtocol: { type: string }\n" : ""))
        case _ where path.hasSuffix("/raw") && get:
            answer = raw()
        case _ where path.hasSuffix("/routes") && get:
            let apps = Self.routes.map {
                #"{"id":"a.yml::web","name":"web","protocol":"\#($0.proto)","enabled":\#($0.enabled),"configFile":"a.yml","provider":"file","rule":"R-\#($0.proto)","target":"10.0.0.1:80"}"#
            }
            answer = (200, #"{"apps":[\#(apps.joined(separator: ","))],"middlewares":[]}"#)
        case "/api/manager/version":
            answer = Self.version
        default:
            answer = (200, get ? "{}" : #"{"ok":true}"#)
        }
        let response = HTTPURLResponse(url: request.url!, statusCode: answer.0, httpVersion: "HTTP/1.1", headerFields: ["Content-Type": "application/json"])!
        client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
        client?.urlProtocol(self, didLoad: Data(answer.1.utf8))
        client?.urlProtocolDidFinishLoading(self)
    }
}

@MainActor
final class SameNameRoutesTests: XCTestCase {
    private typealias Fake = TypedManagerProtocol
    private let twinText = "Another route named web exists"

    override func setUp() async throws { Fake.reset() }

    private func service(_ agent: String? = nil) -> LiveService {
        let configuration = URLSessionConfiguration.ephemeral
        configuration.protocolClasses = [TypedManagerProtocol.self]
        var client = APIClient(baseURL: URL(string: "http://typed.invalid")!, apiKey: nil, agentId: agent)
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
        model.form.backends = [BackendServer(host: "10.0.0.7", port: "5432")]
        return model
    }

    private func jsonType(_ body: String?) -> String? {
        ((try? JSONSerialization.jsonObject(with: Data((body ?? "").utf8))) as? [String: Any])?["protocol"] as? String
    }

    private func everyCall(_ proto: String, _ service: LiveService) async throws {
        let store = await loaded(service)
        let route = try XCTUnwrap(store.routes.first { $0.protocol == proto })
        let model = await editor(route, service)
        XCTAssertNil(model.error)
        let saved = await model.save(service: service)
        XCTAssertTrue(saved, model.error ?? "")
        XCTAssertTrue(Fake.writes.last?.body.contains("originalProtocol=\(proto)") == true, Fake.writes.last?.body ?? "")
        let raw = try await store.raw(route.key, service: service)
        XCTAssertEqual(raw.proto, proto)
        XCTAssertTrue(Fake.reads.contains { $0.contains("/raw?") && $0.contains("protocol=\(proto)") })
        try await store.saveRaw(route.key, save: RawRouteSave(content: "x"), service: service)
        XCTAssertEqual(jsonType(Fake.writes.last?.body), proto)
        try await store.toggle(route, service: service)
        XCTAssertEqual(jsonType(Fake.writes.last?.body), proto)
        XCTAssertEqual(store.routes.first { $0.protocol == proto }?.enabled, false)
    }

    func testEveryCallNamesTheTypeOfAUniqueRoute() async throws {
        Fake.routes = [("tcp", true)]
        try await everyCall("tcp", service())
        try await everyCall("tcp", service("a1"))
        XCTAssertFalse(Fake.reads.contains { $0.contains("openapi") })
    }

    func testANewTypeIsSentNextToTheOneTheRouteHas() async throws {
        Fake.routes = [("tcp", true)]
        let live = service()
        let store = await loaded(live)
        let model = await editor(try XCTUnwrap(store.routes.first), live)
        model.setProtocol(.udp)
        _ = await model.save(service: live)
        let body = Fake.writes.last?.body ?? ""
        XCTAssertTrue(body.contains("originalProtocol=tcp") && body.contains("&protocol=udp"), body)
    }

    func testANewRouteNamesNoFormerType() async throws {
        let model = RouteFormModel()
        await model.load(service: service(), editing: nil)
        model.form.name = "new"
        model.form.backends = [BackendServer(host: "10.0.0.7", port: "80")]
        _ = await model.save(service: service())
        XCTAssertEqual(Fake.writes.count, 1)
        XCTAssertFalse(Fake.writes[0].body.contains("originalProtocol"))
    }

    func testTwinsAreToldApartOnAServerThatKnowsTheType() async throws {
        Fake.typed = true
        for agent in [nil, "a1"] {
            for proto in ["tcp", "http"] {
                Fake.routes = [("http", true), ("tcp", true)]
                try await everyCall(proto, service(agent))
            }
        }
    }

    private func nothing(_ proto: String, _ enabled: Bool, _ service: LiveService) async throws {
        let store = await loaded(service)
        let route = try XCTUnwrap(store.routes.first { $0.protocol == proto && $0.enabled == enabled })
        let model = await editor(route, service)
        XCTAssertTrue(model.error?.hasPrefix(twinText) == true, model.error ?? "nil")
        let saved = await model.save(service: service)
        XCTAssertFalse(saved)
        XCTAssertTrue(model.error?.hasPrefix(twinText) == true, model.error ?? "nil")
        let calls: [() async throws -> Void] = [
            { _ = try await store.raw(route.key, service: service) },
            { try await store.saveRaw(route.key, save: RawRouteSave(content: "x"), service: service) },
            { try await store.toggle(route, service: service) },
        ]
        for call in calls {
            do {
                try await call()
                XCTFail("expected a refusal")
            } catch {
                XCTAssertTrue(error.localizedDescription.hasPrefix(twinText), error.localizedDescription)
            }
        }
        XCTAssertEqual(Fake.writes.map(\.path), [])
    }

    func testTwinsAreRefusedOnReleasedServers() async throws {
        Fake.routes = [("http", true), ("tcp", true)]
        for agent in [nil, "a1"] {
            try await nothing("http", true, service(agent))
            try await nothing("tcp", true, service(agent))
        }
    }

    func testAServerThatDoesNotDescribeItselfCountsAsReleased() async throws {
        Fake.typed = true
        Fake.routes = [("http", true), ("tcp", true)]
        for spec in [(500, "{}"), (200, "<html>Sign in</html>")] {
            Fake.spec = spec
            try await nothing("tcp", true, service())
        }
    }

    func testTheSameRouteLiveAndSavedAsDisabledIsRefusedEverywhere() async throws {
        Fake.typed = true
        Fake.routes = [("http", true), ("http", false)]
        try await nothing("http", true, service())
        try await nothing("http", false, service())
    }

    func testADeleteBesideATwinWorksOnAServerThatKnowsTheType() async throws {
        Fake.typed = true
        Fake.routes = [("http", true), ("tcp", true)]
        let live = service()
        let store = await loaded(live)
        try await store.delete(try XCTUnwrap(store.routes.last), service: live)
        XCTAssertTrue(Fake.writes.last?.body.contains("protocol=tcp") == true)
        XCTAssertEqual(store.routes.map(\.protocol), ["http"])
    }

    func testARefusedEditShowsTheReasonKeepsTheInputAndIsSentOnce() async throws {
        Fake.routes = [("tcp", true)]
        Fake.refusal = ("/save", #"{"ok":false,"message":"A route named mine already exists"}"#)
        let live = service()
        let store = await loaded(live)
        let model = await editor(try XCTUnwrap(store.routes.first), live)
        model.form.name = "mine"
        let saved = await model.save(service: live)
        XCTAssertFalse(saved)
        XCTAssertEqual(model.error, "A route named mine already exists")
        XCTAssertEqual(model.form.name, "mine")
        XCTAssertEqual(model.form.backends.first?.host, "10.0.0.7")
        XCTAssertEqual(Fake.writes.count, 1)
    }

    func testARefusedRawSaveShowsTheReasonAndIsSentOnce() async throws {
        Fake.routes = [("tcp", true)]
        let text = "This agent cannot tell apart routes that share the name web, so nothing was changed. Update the agent first."
        Fake.refusal = ("/raw", #"{"ok":false,"code":"route_type_unsupported","params":{"name":"web"},"error":"\#(text)"}"#)
        let live = service("a1")
        let store = await loaded(live)
        let route = try XCTUnwrap(store.routes.first)
        let flow = RawSaveFlow()
        let saved = await flow.start(RawRouteSave(content: "x")) { try await store.saveRaw(route.key, save: $0, service: live) }
        XCTAssertFalse(saved)
        XCTAssertEqual(flow.error, text)
        XCTAssertNil(flow.question)
        XCTAssertEqual(Fake.writes.count, 1)
    }

    func testADescriptionOfAnotherVersionProvesNothing() async throws {
        Fake.typed = true
        for agent in [nil, "a1"] {
            for version in ["1.17.4", "2.0.0", "v1.17.3", "1.17.3-beta.1", "\"1.17.3\"", ""] {
                Fake.routes = [("http", true), ("tcp", true)]
                Fake.describes = version
                try await nothing("tcp", true, service(agent))
                let store = await loaded(service(agent))
                let tcp = try XCTUnwrap(store.routes.last)
                do {
                    try await store.delete(tcp, service: service(agent))
                    XCTFail("deleted with \(version)")
                } catch {
                    XCTAssertTrue(error.localizedDescription.hasPrefix(twinText), error.localizedDescription)
                }
                Fake.writes = []
            }
            Fake.describes = "1.17.3"
            try await everyCall("tcp", service(agent))
            Fake.writes = []
        }
    }

    func testAHostThatDoesNotTellItsVersionProvesNothing() async throws {
        Fake.typed = true
        Fake.routes = [("http", true), ("tcp", true)]
        for version in [(500, "{}"), (200, "{}"), (200, #"{"version":""}"#)] {
            Fake.version = version
            try await nothing("tcp", true, service())
        }
    }

    func testTheDescriptionSkipsEveryCache() async throws {
        Fake.typed = true
        Fake.routes = [("http", true), ("tcp", true)]
        try await everyCall("tcp", service())
        XCTAssertFalse(Fake.policies.isEmpty)
        XCTAssertTrue(Fake.policies.allSatisfy { $0 == .reloadIgnoringLocalAndRemoteCacheData })
    }

    func testRawYamlOfAnotherTypeDoesNotOpen() async throws {
        Fake.typed = true
        for routes in [[("http", true), ("tcp", true)], [("tcp", true)]] {
            Fake.routes = routes
            Fake.shown = #","proto":"http""#
            let store = await loaded(service())
            do {
                _ = try await store.raw(try XCTUnwrap(store.routes.last).key, service: service())
                XCTFail("opened")
            } catch {
                XCTAssertTrue(error.localizedDescription.hasPrefix("web has changed"), error.localizedDescription)
            }
        }
    }

    func testRawYamlWithoutATypeOrInCapitalsOpensAsBefore() async throws {
        Fake.routes = [("tcp", true)]
        let store = await loaded(service())
        let key = try XCTUnwrap(store.routes.first).key
        for shown in ["", #","proto":"""#, #","proto":null"#, #","proto":"TCP""#] {
            Fake.shown = shown
            let raw = try await store.raw(key, service: service())
            XCTAssertEqual(raw.raw, "x: {}")
        }
    }

    func testRawYamlOfEveryDemoRouteOpens() async throws {
        let store = RoutesStore()
        await store.load(service: DemoService(), cacheKey: nil)
        XCTAssertTrue(store.routes.contains { $0.protocol != "http" })
        for route in store.routes {
            let raw = try await store.raw(route.key, service: DemoService())
            XCTAssertFalse(raw.raw.isEmpty)
        }
    }

    func testTheVersionIsReadFromTheInfoBlock() {
        let head = "openapi: 3.1.0\ninfo:\n  title: API\n  version: 2.0.0-beta.3\n  description: |\n    text\n\n"
        let field = "                originalProtocol: { type: string }\n"
        XCTAssertTrue(ServerRules.knowsRouteType(head + field, hostVersion: "2.0.0-beta.3"))
        for version in [nil, "", "2.0.0-beta.2", "2.0.0", "v2.0.0-beta.3", "2.0.0-beta.30"] {
            XCTAssertFalse(ServerRules.knowsRouteType(head + field, hostVersion: version))
        }
        XCTAssertFalse(ServerRules.knowsRouteType("info:\n  title: API\npaths:\n  version: 1.0.0\n" + field, hostVersion: "1.0.0"))
    }

    func testTheVersionIsFoundInTheRealDescriptions() {
        let v1 = """
        openapi: 3.1.0
        info:
          title: Traefik Manager API
          version: 1.17.3
          description: |
            REST API powering the Traefik Manager web UI and official mobile app.

                        originalProtocol: { type: string, enum: [http, tcp, udp], description: The type the edited route has now. Needed when several routes have this ID }
        """
        let v2 = """
        openapi: 3.1.0
        info:
          title: Traefik Manager API
          version: 2.0.0-beta.2
          description: |
            REST API powering the Traefik Manager web UI and official mobile app.

                        originalProtocol: { type: string, enum: [http, tcp, udp], description: The type the edited route has now. Needed when several routes have this ID }
        """
        XCTAssertTrue(ServerRules.knowsRouteType(v1, hostVersion: "1.17.3"))
        XCTAssertTrue(ServerRules.knowsRouteType(v2, hostVersion: "2.0.0-beta.2"))
        XCTAssertFalse(ServerRules.knowsRouteType(v1, hostVersion: "2.0.0-beta.2"))
        XCTAssertFalse(ServerRules.knowsRouteType(v2, hostVersion: "1.17.3"))
    }

    func testALongDescriptionWithoutAVersionIsAnsweredQuickly() {
        let long = "info:\n" + String(repeating: "    more text\n", count: 400) + "      originalProtocol: x\n"
        let started = Date()
        XCTAssertFalse(ServerRules.knowsRouteType(long, hostVersion: "1.17.3"))
        XCTAssertLessThan(Date().timeIntervalSince(started), 5)
    }

    func testOnlyADescribedFieldProvesThatAServerReadsTheType() async throws {
        Fake.routes = [("http", true), ("tcp", true)]
        for spec in ["", "originalProtocol", "text: originalProtocol: x", "<p>originalProtocol</p>"] {
            Fake.spec = (200, spec)
            try await nothing("tcp", true, service())
        }
    }
}
