import SwiftUI
import XCTest
@testable import TraefikManager

@MainActor
final class AccentTests: XCTestCase {
    private struct Row: Decodable {
        var name: String
        var mode: String
        var accent: String
        var bg: String
        var card: String
        var shade: String
    }

    private let theme = AccentTheme()
    private let address = URL(string: "https://accent.example.com")!
    private let clay = ServerAccent(dark: "#e0987a", light: "#9c4a2a")!
    private var key: String { SnapshotStore.key(baseURL: address, agentId: nil) }

    override func setUp() async throws {
        SnapshotStore.claim(address)
        ConfirmStubProtocol.seen = []
        ConfirmStubProtocol.reply = (200, ##"{"ok":true,"ui_prefs":{},"accent":{"dark":"#e0987a","light":"#9c4a2a"}}"##)
    }

    override func tearDown() async throws { SnapshotStore.clear() }

    private func service() -> LiveService {
        let configuration = URLSessionConfiguration.ephemeral
        configuration.protocolClasses = [ConfirmStubProtocol.self]
        let client = APIClient(baseURL: address, apiKey: "k", agentId: nil,
                               languageTag: { nil }, session: URLSession(configuration: configuration))
        return LiveService(client: client)
    }

    private func refresh() async { await theme.refresh(service: service(), key: key) { true } }

    private func kept() -> ServerAccent? {
        let next = AccentTheme()
        next.restore(key: key)
        return next.server
    }

    func testEveryShadeIsTheOneOfTheWeb() throws {
        let url = try XCTUnwrap(Bundle(for: AccentTests.self).url(forResource: "accent-shades", withExtension: "json"))
        let rows = try JSONDecoder().decode([Row].self, from: Data(contentsOf: url))
        XCTAssertGreaterThan(rows.count, 60)
        for row in rows {
            let shade = AccentShade.readable(AccentShade.parse(row.accent), bg: AccentShade.parse(row.bg),
                                             card: AccentShade.parse(row.card), dark: row.mode == "dark")
            XCTAssertEqual(String(format: "#%06x", shade), row.shade, "\(row.name) \(row.mode) \(row.accent)")
            let colors = AccentColors.from(ServerAccent(dark: row.accent, light: row.accent)!)
            for side in [\Palette.Pair.dark, \Palette.Pair.light] {
                XCTAssertGreaterThanOrEqual(AccentShade.ratio(colors.onAccent[keyPath: side], colors.accent[keyPath: side]), 4.5, row.name)
                XCTAssertGreaterThanOrEqual(AccentShade.ratio(colors.onSelected[keyPath: side], colors.selected[keyPath: side]), 4.5, row.name)
            }
        }
    }

    func testTheTableUsesTheSurfacesOfTheApp() throws {
        XCTAssertEqual(Palette.bgHex, Palette.Pair(light: 0xF6F8FA, dark: 0x0D1117))
        XCTAssertEqual(Palette.cardHex, Palette.Pair(light: 0xFFFFFF, dark: 0x161B22))
    }

    func testTheAccentOfTheServerIsShownAndKept() async {
        await refresh()
        XCTAssertEqual(theme.server, clay)
        XCTAssertNotNil(theme.tint)
        XCTAssertEqual(kept(), clay)
        XCTAssertEqual(ConfirmStubProtocol.seen.map(\.path), ["/api/settings/ui"])
    }

    func testAFailureKeepsTheAccent() async {
        await refresh()
        for status in [401, 500] {
            ConfirmStubProtocol.reply = (status, "{}")
            await refresh()
            XCTAssertEqual(theme.server, clay)
            XCTAssertEqual(kept(), clay)
        }
    }

    func testAnAnswerWithoutAValidAccentGoesBackToBlue() async {
        for body in [##"{"ok":true,"ui_prefs":{}}"##, ##"{"ok":true,"ui_prefs":{},"accent":{"dark":"red","light":"#9c4a2a"}}"##] {
            ConfirmStubProtocol.reply = (200, ##"{"ok":true,"accent":{"dark":"#e0987a","light":"#9c4a2a"}}"##)
            await refresh()
            XCTAssertEqual(theme.server, clay)
            ConfirmStubProtocol.reply = (200, body)
            await refresh()
            XCTAssertNil(theme.server)
            XCTAssertNil(theme.tint)
            XCTAssertEqual(theme.colors, .builtIn)
            XCTAssertNil(kept())
        }
    }

    func testAnotherAddressOrADisconnectDeletesTheKeptAccent() async {
        await refresh()
        SnapshotStore.claim(URL(string: "https://other.example.com")!)
        SnapshotStore.claim(address)
        XCTAssertNil(kept())
        await refresh()
        XCTAssertEqual(kept(), clay)
        SnapshotStore.clear()
        theme.restore(key: nil)
        XCTAssertNil(theme.server)
        XCTAssertNil(kept())
    }

    func testALateAnswerOfAnotherServerIsDropped() async {
        await theme.refresh(service: service(), key: key) { false }
        XCTAssertNil(theme.server)
        XCTAssertNil(kept())
    }

    func testDemoModeStaysBlue() async {
        await theme.refresh(service: DemoService(), key: nil) { true }
        XCTAssertNil(theme.server)
        XCTAssertEqual(AccentColors.builtIn.accent, Palette.blueHex)
    }

    func testOnlyTwoFullHexColoursAreTaken() throws {
        func parsed(_ json: String) throws -> ServerAccent? {
            ServerAccent(try JSONDecoder().decode(JSONValue.self, from: Data(json.utf8)))
        }
        XCTAssertEqual(try parsed(##"{"dark":"#e0987a","light":"#9c4a2a"}"##), clay)
        for json in ["null", ##""#e0987a""##, "[]", "{}", ##"{"dark":"#e0987a"}"##, ##"{"dark":"#e0987a","light":""}"##,
                     ##"{"dark":"#e0987a","light":"#fff"}"##, ##"{"dark":"#e0987a","light":"9c4a2a"}"##,
                     ##"{"dark":"#e0987a","light":"#9c4a2g"}"##, ##"{"dark":"#e0987a","light":"#9c4a2a\n"}"##,
                     ##"{"dark":"#e0987a","light":"#9c4a2aff"}"##, ##"{"dark":123456,"light":"#9c4a2a"}"##] {
            XCTAssertNil(try parsed(json), json)
        }
        XCTAssertNil(ServerAccent(nil))
    }

    func testBlueIsOnlyUsedWhereItMeansSomething() throws {
        let root = URL(filePath: #filePath).deletingLastPathComponent().deletingLastPathComponent().appending(path: "TraefikManager")
        let files = FileManager.default.enumerator(at: root, includingPropertiesForKeys: nil)?.compactMap { $0 as? URL } ?? []
        var found: [String: Int] = [:]
        for file in files where file.pathExtension == "swift" && file.lastPathComponent != "AccentTheme.swift" {
            let count = try String(contentsOf: file, encoding: .utf8).components(separatedBy: "Palette.blue").count - 1
            if count > 0 { found[file.lastPathComponent] = count }
        }
        XCTAssertEqual(found, [
            "AppearanceView.swift": 2, "CrowdSecView.swift": 1, "HomeView.swift": 2, "LogDetailView.swift": 1, "LogSignalCards.swift": 2,
            "NotificationHistoryView.swift": 1, "PluginsView.swift": 1, "RouteDetailView.swift": 2, "RouteMapView.swift": 3,
            "ServiceDetailView.swift": 2, "TransportTlsEditor.swift": 1, "WorldMap.swift": 1, "YamlEditor.swift": 1,
        ])
    }
}
