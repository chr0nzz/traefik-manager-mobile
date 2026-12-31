import XCTest
@testable import TraefikManager

final class WriteRequestTests: XCTestCase {
    private func service() -> LiveService {
        let configuration = URLSessionConfiguration.ephemeral
        configuration.protocolClasses = [ConfirmStubProtocol.self]
        let client = APIClient(baseURL: URL(string: "https://tm.example.com")!, apiKey: "k", agentId: nil,
                               languageTag: { nil }, session: URLSession(configuration: configuration))
        return LiveService(client: client)
    }

    override func setUp() {
        super.setUp()
        ConfirmStubProtocol.seen = []
        ConfirmStubProtocol.reply = (200, #"{"ok":true}"#)
    }

    private func fields(_ index: Int) -> [String: String] {
        var components = URLComponents()
        components.percentEncodedQuery = String(decoding: ConfirmStubProtocol.seen[index].body, as: UTF8.self)
        return Dictionary(uniqueKeysWithValues: (components.queryItems ?? []).map { ($0.name, $0.value ?? "") })
    }

    private func decoded<T: Decodable>(_ json: String) throws -> T {
        try JSONDecoder().decode(T.self, from: Data(json.utf8))
    }

    func testDeletingARouteNamesItsProtocolAndState() async throws {
        let live: Route = try decoded(#"{"id":"same","name":"same","protocol":"tcp","enabled":true}"#)
        let disabled: Route = try decoded(#"{"id":"same","name":"same","protocol":"http","enabled":false}"#)
        _ = try await service().deleteRoute(live)
        _ = try await service().deleteRoute(disabled)
        XCTAssertEqual(fields(0)["protocol"], "tcp")
        XCTAssertEqual(fields(0)["enabled"], "true")
        XCTAssertEqual(fields(1)["protocol"], "http")
        XCTAssertEqual(fields(1)["enabled"], "false")
    }

    func testDeletingAMiddlewareNamesItsProtocolWhenForcedToo() async throws {
        let tcp: MiddlewareDef = try decoded(#"{"name":"allow","type":"tcp","configFile":"a.yml"}"#)
        let untyped: MiddlewareDef = try decoded(#"{"name":"allow","type":""}"#)
        _ = try await service().deleteMiddleware(tcp, force: false)
        _ = try await service().deleteMiddleware(tcp, force: true)
        _ = try await service().deleteMiddleware(untyped, force: false)
        XCTAssertEqual(fields(0)["mwProtocol"], "tcp")
        XCTAssertNil(fields(0)["force"])
        XCTAssertEqual(fields(1)["mwProtocol"], "tcp")
        XCTAssertEqual(fields(1)["force"], "true")
        XCTAssertEqual(fields(2)["mwProtocol"], "http")
    }
}
