import XCTest
@testable import TraefikManager

@MainActor
final class MiddlewareTwinSaveTests: XCTestCase {
    private typealias Fake = TwinManagerProtocol
    private let http = MiddlewareKey(type: "http", name: "allow", configFile: "a.yml")
    private let tcp = MiddlewareKey(type: "tcp", name: "allow", configFile: "a.yml")

    override func setUp() async throws {
        Fake.middlewares = [Fake.http, Fake.tcp]
        Fake.version = "2.0.0-beta.2"
        Fake.writes = []
    }

    override func tearDown() async throws { Fake.version = "2.0.0-beta.2" }

    private var service: LiveService {
        let configuration = URLSessionConfiguration.ephemeral
        configuration.protocolClasses = [TwinManagerProtocol.self]
        var client = APIClient(baseURL: URL(string: "http://twins.invalid")!, apiKey: nil, agentId: nil)
        client.session = URLSession(configuration: configuration)
        return LiveService(client: client)
    }

    private func sent(_ name: String) -> String? {
        URLComponents(string: Fake.writes.last ?? "")?.queryItems?.last { $0.name == name }?.value
    }

    private func delete(_ key: MiddlewareKey) async -> String? {
        do { _ = try await RoutesStore.delete(key, force: false, service: service); return nil } catch { return error.localizedDescription }
    }

    private func edit(_ key: MiddlewareKey, _ change: (inout MiddlewareForm) -> Void = { _ in }) async -> String? {
        let model = MiddlewareFormModel()
        await model.load(service: service, editing: key, middlewares: nil)
        change(&model.form)
        return await model.save(service: service) ? nil : model.error
    }

    private func refused(_ said: String?, _ place: String) {
        XCTAssertTrue(said?.hasPrefix("Another middleware named allow exists (\(place))") == true, said ?? "nothing was refused")
        XCTAssertEqual(Fake.writes, [])
    }

    func testAServerThatKnowsTheTypeIsToldIt() async {
        for version in ["1.17.3", "2.0.0-beta.2"] {
            Fake.version = version
            for key in [http, tcp] {
                let said = await delete(key)
                XCTAssertNil(said)
                XCTAssertEqual([sent("mwProtocol"), sent("configFile")], [key.type, "a.yml"])
            }
        }
    }

    func testAnOlderServerIsNotAskedToDeleteOneOfTwoTypes() async {
        for version in ["1.17.2", "1.9.0", "", "nonsense"] {
            Fake.version = version
            refused(await delete(tcp), "HTTP · a.yml")
            refused(await delete(http), "TCP · a.yml")
        }
        Fake.middlewares = [Fake.http]
        refused(await delete(tcp), "HTTP · a.yml")
    }

    func testAnEditReachesTheChosenType() async {
        for (key, kind) in [(http, "headers"), (tcp, "ipAllowList")] {
            let said = await edit(key)
            XCTAssertNil(said)
            XCTAssertEqual([sent("mwProtocol"), sent("originalMwProtocol"), sent("originalMwId")], [key.type, key.type, "allow"])
            XCTAssertTrue(sent("middlewareContent")?.hasPrefix(kind) == true)
        }
    }

    func testNothingIsSentForOneOfTwoEqualMiddlewares() async {
        Fake.middlewares = [Fake.http, Fake.http]
        refused(await delete(http), "HTTP · a.yml")
        refused(await edit(http), "HTTP · a.yml")
        refused(await edit(http) { $0.name = "other" }, "HTTP · a.yml")
    }

    func testAMoveOntoItsNamesakeIsRefused() async {
        Fake.middlewares = [Fake.http, ("http", "b.yml", "buffering")]
        refused(await edit(http) { $0.configFile = "b.yml" }, "HTTP · b.yml")
        let said = await edit(http)
        XCTAssertNil(said)
        XCTAssertEqual(sent("configFile"), "a.yml")
    }

    func testAMiddlewareWithOneNameIsSentAsBeforeOnAnyServer() async {
        Fake.middlewares = [Fake.tcp]
        for version in ["1.9.0", "1.17.3", ""] {
            Fake.version = version
            let deleted = await delete(tcp)
            XCTAssertNil(deleted)
            XCTAssertTrue(Fake.writes.last?.hasPrefix("/delete-middleware/allow?") == true)
            let saved = await edit(tcp) { $0.name = "renamed"; $0.configFile = "b.yml"; $0.protocol = .http }
            XCTAssertNil(saved)
            XCTAssertEqual([sent("middlewareName"), sent("originalMwId"), sent("configFile"), sent("mwProtocol"), sent("originalMwProtocol")],
                           ["renamed", "allow", "b.yml", "http", "tcp"])
        }
    }
}
