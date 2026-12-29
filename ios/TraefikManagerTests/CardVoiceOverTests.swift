import SwiftUI
import UIKit
import XCTest
@testable import TraefikManager

@MainActor
final class CardVoiceOverTests: XCTestCase {
    private var app: AppModel!
    private var window: UIWindow!

    override func setUp() async throws {
        let library = dlopen("/usr/lib/libAccessibility.dylib", RTLD_NOW)
        let on = try XCTUnwrap(dlsym(library, "_AXSSetAutomationEnabled"))
        unsafeBitCast(on, to: (@convention(c) (Int32) -> Void).self)(1)
        app = AppModel()
        await app.enterDemo()
    }

    override func tearDown() async throws {
        window?.isHidden = true
        window = nil
        await app.disconnect()
    }

    private func elements(_ object: NSObject) -> [NSObject] {
        if object.isAccessibilityElement { return [object] }
        let inner = (object.accessibilityElements as? [NSObject]) ?? (object as? UIView)?.subviews ?? []
        return inner.flatMap(elements)
    }

    private var shown: [NSObject] { elements(window) }

    private func label(_ element: NSObject) -> String { element.accessibilityLabel ?? "" }

    private func until(_ what: String, _ done: () -> Bool) async throws {
        for _ in 0 ..< 200 where !done() { try await Task.sleep(for: .milliseconds(50)) }
        XCTAssertTrue(done(), what)
    }

    private func card(_ destination: Destination, _ words: String...) async throws -> NSObject {
        app.selection = destination
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.first as? UIWindowScene)
        window = UIWindow(windowScene: scene)
        window.traitOverrides.horizontalSizeClass = .compact
        window.rootViewController = UIHostingController(rootView: MainShell().environment(app))
        window.makeKeyAndVisible()
        let fits: (NSObject) -> Bool = { one in words.allSatisfy { self.label(one).contains($0) } }
        try await until("one element with \(words)") { shown.filter(fits).count == 1 }
        try await Task.sleep(for: .milliseconds(700))
        XCTAssertFalse(shown.contains { label($0).isEmpty && $0.accessibilityTraits.contains(.button) }, "a button without a name")
        return try XCTUnwrap(shown.first(where: fits))
    }

    private func opens(_ card: NSObject, _ page: String) async throws {
        XCTAssertTrue(card.accessibilityTraits.contains(.button))
        XCTAssertTrue(card.accessibilityActivate())
        try await until("the page of \(page)") {
            shown.contains { label($0) == page && $0.accessibilityTraits.contains(.header) } && !shown.contains(card)
        }
    }

    func testARouteCardIsAButtonAndKeepsItsSwipeAction() async throws {
        let route = try await card(.routes, "dash.example.com", "healthy", "TLS")
        XCTAssertEqual(route.accessibilityCustomActions?.map(\.name), ["Disable"])
        try await opens(route, "dashboard")
        XCTAssertEqual(app.selection, .routes)
    }

    func testAMiddlewareCardIsAButton() async throws {
        try await opens(try await card(.middlewares, "crowdsec", "plugin"), "crowdsec")
    }

    func testAServiceCardIsAButtonAndSaysItIsManaged() async throws {
        try await opens(try await card(.services, "api-mirror", "healthy", "Managed"), "api-mirror")
        XCTAssertEqual(app.selection, .services)
    }

    func testAPluginCardIsAButtonBesideEditAndRemove() async throws {
        let plugin = try await card(.plugins, "crowdsec-bouncer", "github.com/maxlerebourg", "v1.3.5", "v1.4.6")
        for name in ["Edit crowdsec-bouncer", "Remove crowdsec-bouncer"] {
            XCTAssertEqual(shown.filter { label($0) == name && $0.accessibilityTraits.contains(.button) }.count, 1, name)
        }
        try await opens(plugin, "crowdsec-bouncer")
        XCTAssertEqual(app.selection, .plugins)
    }
}
