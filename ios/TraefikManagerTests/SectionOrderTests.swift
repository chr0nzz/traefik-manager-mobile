import XCTest
@testable import TraefikManager

final class SectionOrderTests: XCTestCase {
    private struct Case: Decodable {
        var name: String
        var custom: [String]
        var shown: [String]
        var order: [String]
        var expected: [String]
    }

    private let builtIn = ["Media": "plex", "Monitoring": "grafana", "Security": "authelia", "Home": "esphome"]

    private func cases() throws -> [Case] {
        let url = try XCTUnwrap(Bundle(for: SectionOrderTests.self).url(forResource: "section-order", withExtension: "json"))
        return try JSONDecoder().decode([Case].self, from: Data(contentsOf: url))
    }

    private func config(_ item: Case, order: [String]?) -> DashboardConfig {
        var config = DashboardConfig()
        config.customGroups = item.custom.map { CustomGroup(name: $0) }
        for name in item.shown where item.custom.contains(name) && name != "Empty" {
            var override = RouteOverride()
            override.group = name
            config.routeOverrides["r-\(name)"] = override
        }
        config.groupOrder = order
        return config
    }

    private func routes(_ item: Case) throws -> [Route] {
        try item.shown.filter { $0 != "Empty" }.map {
            let json = #"{"id":"r-\#($0)","name":"\#(builtIn[$0] ?? "zzz-\($0)")"}"#
            return try JSONDecoder().decode(Route.self, from: Data(json.utf8))
        }
    }

    func testSectionsFollowTheOrderOfTheWeb() throws {
        let all = try cases()
        XCTAssertGreaterThan(all.count, 4)
        for item in all {
            let names = LauncherBuilder.build(routes: try routes(item), config: config(item, order: item.order), includeHidden: false).map(\.name)
            XCTAssertEqual(names, item.expected.filter { $0 != "Empty" }, item.name)
        }
    }

    func testWithoutAnOrderTheSectionsStayAsTheyWere() throws {
        let item = try XCTUnwrap(try cases().first)
        for order in [nil, []] as [[String]?] {
            let names = LauncherBuilder.build(routes: try routes(item), config: config(item, order: order), includeHidden: false).map(\.name)
            XCTAssertEqual(names, ["Lab", "Kids", "Media", "Monitoring", "Other"])
        }
    }

    func testTheOrderIsReadAndKeptButNotSentBack() async throws {
        let json = #"{"custom_groups":[{"name":"Lab"}],"group_order":["Other","Lab"]}"#
        let config = try JSONDecoder().decode(DashboardConfig.self, from: Data(json.utf8))
        XCTAssertEqual(config.groupOrder, ["Other", "Lab"])
        let cached = try JSONDecoder().decode(DashboardConfig.self, from: JSONEncoder().encode(config))
        XCTAssertEqual(cached.groupOrder, ["Other", "Lab"])

        ConfirmStubProtocol.seen = []
        ConfirmStubProtocol.reply = (200, #"{"ok":true}"#)
        let configuration = URLSessionConfiguration.ephemeral
        configuration.protocolClasses = [ConfirmStubProtocol.self]
        let client = APIClient(baseURL: URL(string: "https://tm.example.com")!, apiKey: "k", agentId: nil,
                               languageTag: { nil }, session: URLSession(configuration: configuration))
        _ = try await LiveService(client: client).saveDashboardConfig(config)
        let sent = try JSONSerialization.jsonObject(with: ConfirmStubProtocol.seen[0].body) as? [String: Any]
        XCTAssertNil(sent?["group_order"])
        XCTAssertNotNil(sent?["custom_groups"])
    }
}
