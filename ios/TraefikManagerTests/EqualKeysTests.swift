import SwiftUI
import UIKit
import XCTest
@testable import TraefikManager

@MainActor
final class EqualKeysTests: XCTestCase {
    private typealias Fake = PlacedManagerProtocol
    private var app: AppModel?
    private var window: UIWindow?
    private let first = PlacedManagerProtocol.Row(id: "a.yml::web", file: "a.yml")
    private let second = PlacedManagerProtocol.Row(id: "a.yml::web", file: "a.yml", target: "10.0.0.2:80")

    override func setUp() async throws {
        Fake.reset()
        URLProtocol.registerClass(PlacedManagerProtocol.self)
        let on = try XCTUnwrap(dlsym(dlopen("/usr/lib/libAccessibility.dylib", RTLD_NOW), "_AXSSetAutomationEnabled"))
        unsafeBitCast(on, to: (@convention(c) (Int32) -> Void).self)(1)
    }

    override func tearDown() async throws {
        URLProtocol.unregisterClass(PlacedManagerProtocol.self)
        window?.isHidden = true
        window = nil
        await (app ?? AppModel()).disconnect()
    }

    private func service(_ agent: String?) -> LiveService {
        let configuration = URLSessionConfiguration.ephemeral
        configuration.protocolClasses = [PlacedManagerProtocol.self]
        var client = APIClient(baseURL: URL(string: "http://placed.invalid")!, apiKey: nil, agentId: agent)
        client.session = URLSession(configuration: configuration)
        return LiveService(client: client)
    }

    private func refused(_ what: String, _ kind: String = "route", _ name: String = "web", _ work: () async throws -> Void) async {
        do {
            try await work()
            XCTFail("\(what) was not refused")
        } catch {
            XCTAssertTrue(error.localizedDescription.hasPrefix("Another \(kind) named \(name) exists"), "\(what): \(error.localizedDescription)")
        }
        XCTAssertEqual(Fake.writes.count, 0, what)
    }

    func testNothingChangesOneOfTwoEqualRoutes() async throws {
        for (agent, knows) in [(nil, false), (nil, true), ("a1", false), ("a1", true)] as [(String?, Bool)] {
            Fake.reset()
            Fake.typed = knows
            Fake.placed = knows
            Fake.rows = [first, second]
            let live = service(agent)
            let store = RoutesStore()
            await store.load(service: live, cacheKey: nil)
            let route = try XCTUnwrap(store.routes.first)
            let edits: [(String, (inout RouteForm) -> Void)] = [
                ("edit", { _ in }), ("rename", { $0.name = "other" }), ("move", { $0.configFile = "c.yml" }), ("type", { $0.protocol = .tcp }),
            ]
            for (what, change) in edits {
                let model = RouteFormModel()
                await model.load(service: live, editing: route.key)
                XCTAssertTrue(model.error?.hasPrefix("Another route named web exists") == true, "\(what) opens with \(model.error ?? "nil")")
                var form = model.form
                change(&form)
                await refused(what) { try await RoutesStore.requireEdit(route.key, form: form, service: live) }
            }
            let model = RouteFormModel()
            await model.load(service: live, editing: route.key)
            model.form.advancedRule = true
            model.form.httpRule = "Host(`x`)"
            model.form.backends = [BackendServer(host: "10.0.0.7", port: "80")]
            let saved = await model.save(service: live)
            XCTAssertFalse(saved)
            XCTAssertEqual(Fake.writes.count, 0)
            await refused("switch") { try await store.toggle(route, service: live) }
            await refused("delete") { try await store.delete(route, service: live) }
            await refused("raw save") { try await store.saveRaw(route.key, save: RawRouteSave(content: "x"), service: live) }
            XCTAssertEqual(store.routes.filter(\.enabled).count, 2)
        }
    }

    func testNothingChangesOneOfTwoEqualMiddlewares() async throws {
        let allow = #"{"name":"allow","type":"http","configFile":"a.yml","yaml":"headers: {}"}"#
        Fake.middlewares = [allow, allow]
        let live = service(nil)
        let store = RoutesStore()
        await store.load(service: live, cacheKey: nil)
        let all = try XCTUnwrap(store.snapshot?.middlewares)
        XCTAssertEqual(all.count, 2)
        await refused("delete", "middleware", "allow") { _ = try await store.delete(all[0], force: true, service: live) }
        let model = MiddlewareFormModel()
        await model.load(service: live, editing: all[0].key, middlewares: all)
        let saved = await model.save(service: live)
        XCTAssertFalse(saved)
        XCTAssertTrue(model.error?.hasPrefix("Another middleware named allow exists") == true, model.error ?? "nil")
        XCTAssertEqual(Fake.writes.count, 0)
    }

    private func elements(_ object: NSObject) -> [NSObject] {
        if object.isAccessibilityElement { return [object] }
        return ((object.accessibilityElements as? [NSObject]) ?? (object as? UIView)?.subviews ?? []).flatMap(elements)
    }

    private func cards(_ words: String) -> [NSObject] {
        window.map(elements)?.filter { ($0.accessibilityLabel ?? "").contains(words) } ?? []
    }

    private func until(_ what: String, _ done: () -> Bool) async throws {
        for _ in 0 ..< 200 where !done() { try await Task.sleep(for: .milliseconds(50)) }
        XCTAssertTrue(done(), what)
    }

    private func show(_ destination: Destination, _ width: UIUserInterfaceSizeClass = .compact) async throws {
        let app = AppModel()
        self.app = app
        await app.connect(baseURL: URL(string: "http://placed.invalid")!, apiKey: nil)
        app.selection = destination
        let window = UIWindow(windowScene: try XCTUnwrap(UIApplication.shared.connectedScenes.first as? UIWindowScene))
        window.traitOverrides.horizontalSizeClass = width
        window.rootViewController = UIHostingController(rootView: MainShell().environment(app))
        window.makeKeyAndVisible()
        self.window = window
    }

    func testBothEqualRoutesShowAndTheSwipeActionIsRefused() async throws {
        Fake.rows = [first, second]
        try await show(.routes)
        try await until("the first card") { cards("10.0.0.1").count == 1 }
        try await until("the second card") { cards("10.0.0.2").count == 1 }
        let action = try XCTUnwrap(cards("10.0.0.2").first?.accessibilityCustomActions?.first { $0.name == "Disable" })
        if let handler = action.actionHandler {
            _ = handler(action)
        } else {
            _ = (action.target as? NSObject)?.perform(action.selector, with: action)
        }
        try await until("why not") { !cards("Another route named web exists").isEmpty }
        XCTAssertEqual(Fake.writes.count, 0)
    }

    func testBothEqualMiddlewaresShow() async throws {
        Fake.middlewares = ["headers", "buffering"].map { #"{"name":"allow","type":"http","configFile":"a.yml","yaml":"\#($0): {}"}"# }
        try await show(.middlewares)
        try await until("the first card") { cards("headers").count == 1 }
        try await until("the second card") { cards("buffering").count == 1 }
    }
}
