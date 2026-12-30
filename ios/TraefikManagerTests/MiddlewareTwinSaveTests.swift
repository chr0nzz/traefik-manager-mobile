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
        Fake.others = []
    }

    override func tearDown() async throws {
        Fake.version = "2.0.0-beta.2"
        Fake.others = []
    }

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
        do {
            let one = try JSONDecoder().decode(MiddlewareDef.self, from: Data(#"{"name":"\#(key.name)","type":"\#(key.type)","configFile":"\#(key.configFile)"}"#.utf8))
            _ = try await RoutesStore().delete(one, force: false, service: service)
            return nil
        } catch {
            return error.localizedDescription
        }
    }

    private func edit(_ key: MiddlewareKey, _ change: (inout MiddlewareForm) -> Void = { _ in }) async -> String? {
        let model = MiddlewareFormModel()
        await model.load(service: service, editing: key, middlewares: nil)
        change(&model.form)
        return await model.save(service: service) ? nil : model.error
    }

    private func refused(_ said: String?, _ place: String, _ advice: String = "Rename one of them in its config file first.") {
        XCTAssertTrue(said?.hasPrefix("Another middleware named allow exists (\(place))") == true, said ?? "nothing was refused")
        XCTAssertTrue(said?.hasSuffix(advice) == true, said ?? "nothing was refused")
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
            refused(await delete(tcp), "HTTP · a.yml", "Update Traefik Manager first.")
            refused(await delete(http), "TCP · a.yml", "Update Traefik Manager first.")
        }
        Fake.middlewares = [Fake.http]
        let gone = await delete(tcp)
        XCTAssertTrue(gone?.hasPrefix("allow has changed on the server or is gone") == true, gone ?? "nothing was refused")
        XCTAssertEqual(Fake.writes, [])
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
        taken(await edit(http) { $0.configFile = "b.yml" })
        let said = await edit(http)
        XCTAssertNil(said)
        XCTAssertEqual(sent("configFile"), "a.yml")
    }

    private func taken(_ said: String?, _ name: String = "allow") {
        XCTAssertEqual(said, "A middleware named \(name) already exists")
        XCTAssertEqual(Fake.writes, [])
    }

    private func create(_ type: MiddlewareProtocol, _ file: String, _ yaml: String = "ipAllowList: {}") async -> String? {
        let model = MiddlewareFormModel()
        await model.load(service: service, editing: nil, middlewares: nil)
        model.form = MiddlewareForm(name: "allow", protocol: type, configFile: file)
        model.yaml = yaml
        return await model.save(service: service) ? nil : model.error
    }

    func testATypeChangeOntoTheTwinIsRefused() async {
        for file in ["a.yml", ""] {
            Fake.middlewares = [("http", file, "headers"), ("tcp", file, "ipAllowList")]
            let key = MiddlewareKey(type: "http", name: "allow", configFile: file)
            taken(await edit(key) { $0.protocol = .tcp; $0.configFile = "a.yml" })
            let said = await edit(key) { $0.configFile = "a.yml" }
            XCTAssertNil(said, "the edited one is not its own twin")
            Fake.writes = []
        }
    }

    func testARenameOntoATakenNameIsRefused() async {
        for file in ["a.yml", ""] {
            Fake.middlewares = [("http", file, "headers")]
            Fake.others = ["other"]
            taken(await edit(MiddlewareKey(type: "http", name: "other", configFile: file)) { $0.name = " allow "; $0.configFile = "a.yml" })
        }
    }

    func testANewMiddlewareDoesNotReplaceOne() async {
        for file in ["a.yml", ""] {
            Fake.middlewares = [("http", file, "headers")]
            taken(await create(.http, "a.yml"))
        }
        Fake.middlewares = [Fake.tcp]
        taken(await create(.http, "a.yml", "tcp:\n  middlewares:\n    allow:\n      ipAllowList: {}"))
    }

    func testOnlyTheOutermostKeyOfABlockNamesTheType() throws {
        let twin = try JSONDecoder().decode([MiddlewareDef].self, from: Data(#"[{"name":"allow","type":"tcp","configFile":"a.yml"}]"#.utf8))
        let body = "middlewares:\n    allow:\n      ipAllowList: {}"
        let blocks = [
            "tcp:\n  \(body)", "  tcp:\n    middlewares:\n      allow:\n        ipAllowList: {}", " \n\n tcp:\n   middlewares: {}",
            "\"tcp\":\n  \(body)", "'tcp':\n  \(body)", "tcp :\n  \(body)", "{tcp: {middlewares: {allow: {ipAllowList: {}}}}}",
            "{ \"tcp\": {middlewares: {}}}", "{\n  tcp: {middlewares: {}}\n}", "---\ntcp:\n  \(body)", "--- {tcp: {middlewares: {}}}",
            "# mine\n---\n\n# more\n  tcp:\n    middlewares: {}", "tcp:\r\n  middlewares: {}",
        ]
        let contents = [
            "ipAllowList: {}", "# tcp: is not used here\nheaders: {}", "headers: {} # tcp:", "---\nheaders: {}",
            "plugin:\n  mine:\n    tcp:\n      port: 1\n    http: x", "  plugin:\n    mine:\n      tcp: 1", "plugin:\n tcp: 1", "plugin:\n  \"tcp\": 1",
            "headers:\n  customRequestHeaders:\n    tcp: x", "{plugin: {tcp: 1}}", "tcpish: {}", "headers:\n  note: |\n    tcp:\n      x",
        ]
        let isTCP = { (yaml: String) in
            (try? MiddlewareTwins.requireFree(MiddlewareForm(name: "allow", protocol: .http, yaml: yaml, configFile: "a.yml"), edited: nil, in: twin)) == nil
        }
        XCTAssertEqual(blocks.filter { !isTCP($0) }, [])
        XCTAssertEqual(contents.filter(isTCP), [])
        XCTAssertNoThrow(try MiddlewareTwins.requireFree(
            MiddlewareForm(name: "allow", protocol: .tcp, yaml: "  'http' :\n    middlewares: {}", configFile: "a.yml"), edited: nil, in: twin
        ))
    }

    func testWhatReplacesNothingIsSent() async {
        Fake.middlewares = [Fake.http]
        Fake.others = ["other"]
        for said in [await create(.tcp, "a.yml"), await create(.http, "b.yml"),
                     await edit(http) { $0.name = "free" }, await edit(http) { $0.protocol = .tcp }, await edit(http) { $0.configFile = "b.yml" },
                     await edit(MiddlewareKey(type: "http", name: "other", configFile: "a.yml")) { $0.name = "allow"; $0.protocol = .tcp }] {
            XCTAssertNil(said)
        }
        XCTAssertEqual(Fake.writes.count, 6)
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
