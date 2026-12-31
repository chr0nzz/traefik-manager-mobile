import SwiftUI
import UIKit
import XCTest
@testable import TraefikManager

private struct QuestionHost: View {
    let flow: RawSaveFlow

    var body: some View { Color.clear.rawSaveQuestion(flow) { _ in } }
}

@MainActor
final class RawSaveTests: XCTestCase {
    private let shared = #"{"ok":false,"needsConfirm":true,"sharedChanges":[{"name":"auth","file":"shared.yml","usedBy":{"count":5,"routes":["a","b","c"]}},{"name":"gzip","file":"shared.yml","usedBy":{"count":1,"routes":["a"]}},{"name":"idle","file":"other.yml","usedBy":{"count":0,"routes":[]}}]}"#
    private let copied = #"{"ok":false,"renamedCopy":{"from":"auth","to":"auth2","file":"shared.yml","usedBy":{"count":2,"routes":["a","b"]}}}"#

    private func service() -> LiveService {
        let configuration = URLSessionConfiguration.ephemeral
        configuration.protocolClasses = [ConfirmStubProtocol.self]
        let client = APIClient(baseURL: URL(string: "https://tm.example.com")!, apiKey: "k", agentId: nil,
                               languageTag: { nil }, session: URLSession(configuration: configuration))
        return LiveService(client: client)
    }

    private func send(_ save: RawRouteSave) async throws {
        _ = try await service().saveRouteRaw("a.yml::web", save: save)
    }

    private func body(_ index: Int) -> [String: Any] {
        (try? JSONSerialization.jsonObject(with: ConfirmStubProtocol.seen[index].body)) as? [String: Any] ?? [:]
    }

    override func setUp() async throws {
        ConfirmStubProtocol.seen = []
        ConfirmStubProtocol.reply = (200, #"{"ok":true}"#)
    }

    func testTheFingerprintsOfTheLoadGoBackWithTheSave() async throws {
        ConfirmStubProtocol.reply = (200, #"{"raw":"http: {}","configFile":"a.yml","proto":"http","fingerprints":{"a.yml":"f1","shared.yml":"f2"}}"#)
        let raw = try await service().routeRaw(RouteKey(routeId: "a.yml::web", proto: "http", enabled: true))
        ConfirmStubProtocol.reply = (200, #"{"ok":true}"#)
        let flow = RawSaveFlow()
        let saved = await flow.start(RawRouteSave(content: "x", fingerprints: raw.fingerprints), send: send)
        XCTAssertTrue(saved)
        XCTAssertEqual(body(1)["fingerprints"] as? [String: String], ["a.yml": "f1", "shared.yml": "f2"])
        XCTAssertEqual(body(1)["applyShared"] as? Bool, false)
        XCTAssertEqual(body(1)["applyRename"] as? Bool, false)
    }

    func testBothQuestionsAreAskedAndTheFirstYesIsKept() async throws {
        let flow = RawSaveFlow()
        ConfirmStubProtocol.reply = (409, copied)
        var saved = await flow.start(RawRouteSave(content: "x"), send: send)
        XCTAssertFalse(saved)
        guard case let .copy(copy)? = flow.question else { return XCTFail("no copy question") }
        XCTAssertEqual(copy.notes, ["auth stays as it is in shared.yml", "auth2 is created in this route's own file",
                                    "2 other routes still use auth: a, b"])
        ConfirmStubProtocol.reply = (409, shared)
        saved = await flow.confirm(.copy(copy), send: send)
        XCTAssertFalse(saved)
        guard case let .shared(changes)? = flow.question else { return XCTFail("no shared question") }
        XCTAssertEqual(changes.map(\.note), ["auth, defined in shared.yml, used by 5 routes including a, b, c",
                                             "gzip, defined in shared.yml, used by 1 route: a", "idle, defined in other.yml"])
        ConfirmStubProtocol.reply = (200, #"{"ok":true}"#)
        saved = await flow.confirm(.shared(changes), send: send)
        XCTAssertTrue(saved)
        XCTAssertFalse(flow.saving)
        XCTAssertEqual((0..<3).map { body($0)["applyRename"] as? Bool }, [false, true, true])
        XCTAssertEqual((0..<3).map { body($0)["applyShared"] as? Bool }, [false, false, true])
        XCTAssertEqual((0..<3).map { body($0)["content"] as? String }, ["x", "x", "x"])
    }

    func testCancelSavesNothingAndForgetsTheYes() async throws {
        let flow = RawSaveFlow()
        ConfirmStubProtocol.reply = (409, copied)
        _ = await flow.start(RawRouteSave(content: "x"), send: send)
        flow.cancel()
        XCTAssertNil(flow.question)
        XCTAssertNil(flow.error)
        XCTAssertFalse(flow.saving)
        XCTAssertEqual(ConfirmStubProtocol.seen.count, 1)
        ConfirmStubProtocol.reply = (200, #"{"ok":true}"#)
        _ = await flow.start(RawRouteSave(content: "x"), send: send)
        XCTAssertEqual(body(1)["applyRename"] as? Bool, false)
    }

    func testAStaleFileShowsTheTextOfTheServer() async throws {
        let flow = RawSaveFlow()
        ConfirmStubProtocol.reply = (409, #"{"ok":false,"stale":"shared.yml","error":"shared.yml changed on disk."}"#)
        let saved = await flow.start(RawRouteSave(content: "x"), send: send)
        XCTAssertFalse(saved)
        XCTAssertNil(flow.question)
        XCTAssertEqual(flow.error, "shared.yml changed on disk.")
    }

    func testItStopsAfterThreeAttempts() async throws {
        let flow = RawSaveFlow()
        ConfirmStubProtocol.reply = (409, shared)
        _ = await flow.start(RawRouteSave(content: "x"), send: send)
        for _ in 0..<2 {
            guard let question = flow.question else { return XCTFail("no question") }
            _ = await flow.confirm(question, send: send)
        }
        XCTAssertNil(flow.question)
        XCTAssertNotNil(flow.error)
        XCTAssertFalse(flow.saving)
        XCTAssertEqual(ConfirmStubProtocol.seen.count, 3)
    }

    func testADeleteThatNeedsConfirmingStaysAnInUseRefusal() async {
        ConfirmStubProtocol.reply = (409, #"{"ok":false,"needsConfirm":true,"message":"hidden"}"#)
        do {
            _ = try await service().deleteService("web", force: false)
            XCTFail("expected a refusal")
        } catch {
            XCTAssertEqual(error as? APIError, .inUse(message: "hidden", routers: [], parents: []))
        }
    }

    func testTheSecondQuestionIsShownAfterTheFirst() async throws {
        let flow = RawSaveFlow()
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
        let window = UIWindow(windowScene: scene)
        let host = UIHostingController(rootView: QuestionHost(flow: flow))
        window.rootViewController = host
        window.makeKeyAndVisible()
        try await Task.sleep(for: .milliseconds(500))
        defer { window.isHidden = true }
        ConfirmStubProtocol.reply = (409, copied)
        _ = await flow.start(RawRouteSave(content: "x"), send: send)
        let first = try await alert(on: host, titled: "Rename it everywhere, or copy it for this route?")
        XCTAssertTrue(first.message?.contains("auth2 is created") == true)
        ConfirmStubProtocol.reply = (409, shared)
        let question = try XCTUnwrap(flow.question)
        _ = await flow.confirm(question, send: send)
        let second = try await alert(on: host, titled: "Save changes to shared definitions?")
        XCTAssertEqual(second.actions.map(\.title), ["Save everywhere", "Cancel"])
        XCTAssertTrue(second.message?.contains("used by 5 routes including a, b, c") == true)
        flow.cancel()
    }

    private func alert(on host: UIViewController, titled title: String) async throws -> UIAlertController {
        for _ in 0..<60 {
            if let shown = host.presentedViewController as? UIAlertController, shown.title == title { return shown }
            try await Task.sleep(for: .milliseconds(50))
        }
        XCTFail("no alert titled \(title), shown: \(String(describing: (host.presentedViewController as? UIAlertController)?.title))")
        throw CancellationError()
    }

    func testTheCountedNotesReadRightInEveryLanguage() throws {
        let formats: [(key: String, count: Int, text: (String, Int) -> String)] = [
            ("%@, defined in %@, used by %lld routes: %@", 2, { String(format: $0, locale: .current, "auth", "s.yml", $1, "web") }),
            ("%@, defined in %@, used by %lld routes including %@", 2, { String(format: $0, locale: .current, "auth", "s.yml", $1, "web") }),
            ("%lld other routes still use %@: %@", 0, { String(format: $0, locale: .current, $1, "auth", "web") }),
        ]
        let languages = Bundle.main.localizations.filter { $0 != "Base" }
        XCTAssertGreaterThan(languages.count, 10)
        for language in languages {
            guard let path = Bundle.main.path(forResource: language, ofType: "lproj"), let bundle = Bundle(path: path) else { continue }
            for format in formats {
                let raw = bundle.localizedString(forKey: format.key, value: nil, table: nil)
                if !language.hasPrefix("en") { XCTAssertNotEqual(raw, format.key, language) }
                for count in [1, 2, 5] {
                    let text = format.text(raw, count)
                    XCTAssertTrue(text.contains("auth"), "\(language): \(text)")
                    XCTAssertTrue(text.contains("web"), "\(language): \(text)")
                    XCTAssertFalse(text.contains("%"), "\(language): \(text)")
                }
            }
        }
    }
}
