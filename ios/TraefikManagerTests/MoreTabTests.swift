import SwiftUI
import UIKit
import XCTest
@testable import TraefikManager

@MainActor
final class MoreTabTests: XCTestCase {
    private var app: AppModel!
    private var window: UIWindow!

    override func setUp() async throws {
        app = AppModel()
        await app.enterDemo()
    }

    override func tearDown() async throws {
        window?.isHidden = true
        window = nil
        await app.disconnect()
    }

    private func until(_ what: String, _ done: () -> Bool) async throws {
        for _ in 0 ..< 200 where !done() { try await Task.sleep(for: .milliseconds(50)) }
        XCTAssertTrue(done(), what)
    }

    private func open(_ destination: Destination) async throws {
        app.selection = destination
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.first as? UIWindowScene)
        window = UIWindow(windowScene: scene)
        window.traitOverrides.horizontalSizeClass = .compact
        window.rootViewController = UIHostingController(rootView: MainShell().environment(app))
        window.makeKeyAndVisible()
        try await until("\(destination) is open under More") { depth == 2 }
    }

    private func stacks(_ controller: UIViewController) -> [UINavigationController] {
        ((controller as? UINavigationController).map { [$0] } ?? []) + controller.children.flatMap(stacks)
    }

    private var stack: UINavigationController? {
        window.rootViewController.map(stacks)?.last { $0.viewIfLoaded?.window != nil }
    }

    private var depth: Int { stack?.viewControllers.count ?? 0 }

    private func list(in view: UIView) -> UICollectionView? {
        (view as? UICollectionView) ?? view.subviews.lazy.compactMap { self.list(in: $0) }.first
    }

    private func openFirstRow() async throws {
        let before = depth
        try await until("the rows are shown") {
            (stack?.topViewController?.view).flatMap(list)?.indexPathsForVisibleItems.isEmpty == false
        }
        try await Task.sleep(for: .milliseconds(700))
        let rows = try XCTUnwrap((stack?.topViewController?.view).flatMap(list))
        for row in rows.indexPathsForVisibleItems.sorted() where depth == before {
            rows.delegate?.collectionView?(rows, didSelectItemAt: row)
            try await Task.sleep(for: .milliseconds(700))
        }
        XCTAssertEqual(depth, before + 1, "a row opens its page")
    }

    private func back() async throws {
        let before = depth
        stack?.popViewController(animated: false)
        try await until("back") { depth == before - 1 }
        try await Task.sleep(for: .milliseconds(400))
    }

    private func resize(_ width: UIUserInterfaceSizeClass) async throws {
        window.traitOverrides.horizontalSizeClass = width
        try await Task.sleep(for: .milliseconds(1000))
    }

    private func opensARow(_ destination: Destination) async throws {
        try await open(destination)
        try await openFirstRow()
        XCTAssertEqual(app.selection, destination)
        try await back()
        XCTAssertEqual(app.selection, destination)
        try await openFirstRow()
    }

    func testSettingsRowsOpen() async throws { try await opensARow(.settings) }

    func testServiceRowsOpen() async throws { try await opensARow(.services) }

    func testPluginRowsOpen() async throws { try await opensARow(.plugins) }

    func testTheScreenSurvivesAResizeWithAPageOpen() async throws {
        try await open(.settings)
        try await openFirstRow()
        try await resize(.regular)
        XCTAssertEqual(app.selection, .settings)
        app.selection = .plugins
        try await resize(.compact)
        try await until("the screen chosen in the sidebar") { depth == 2 }
        XCTAssertEqual(app.selection, .plugins)
        try await openFirstRow()
        XCTAssertEqual(app.selection, .plugins)
    }

    func testTheListOfMoreKeepsTheLastScreenAndOpensAnother() async throws {
        try await open(.settings)
        try await back()
        XCTAssertEqual(depth, 1)
        XCTAssertEqual(app.selection, .settings)
        try await openFirstRow()
        XCTAssertNotEqual(app.selection, .settings)
        XCTAssertFalse(app.selection.primary)
    }

    func testAnotherServerKeepsTheScreenAndClosesThePageOfTheOldOne() async throws {
        try await open(.services)
        try await openFirstRow()
        await app.switchServer(to: try XCTUnwrap(app.servers.last?.agentId))
        try await until("the screen without the old page") { depth == 2 }
        XCTAssertEqual(app.selection, .services)
        try await openFirstRow()
    }

    func testAScreenTheServerDoesNotHaveIsLeft() async throws {
        let host = app.destinations
        let agent = try XCTUnwrap(app.servers.last?.agentId)
        await app.switchServer(to: agent)
        let missing = try XCTUnwrap(host.first { !$0.primary && !app.destinations.contains($0) })
        await app.switchServer(to: nil)
        try await open(missing)
        await app.switchServer(to: agent)
        try await until("the list of More") { depth == 1 }
        try await openFirstRow()
        XCTAssertTrue(app.destinations.contains(app.selection))
    }
}
