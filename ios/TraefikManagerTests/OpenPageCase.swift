import SwiftUI
import UIKit
import XCTest
@testable import TraefikManager

struct NotReached: LocalizedError { var errorDescription: String? }

private struct WholeApp: View {
    var body: some View { RootView().tint(AccentTheme.shared.tint) }
}

@MainActor
class OpenPageCase: XCTestCase {
    typealias Fake = PlacedManagerProtocol
    private(set) var app: AppModel!
    private(set) var window: UIWindow!

    override func setUp() async throws {
        Fake.reset()
        URLProtocol.registerClass(PlacedManagerProtocol.self)
        let on = try XCTUnwrap(dlsym(dlopen("/usr/lib/libAccessibility.dylib", RTLD_NOW), "_AXSSetAutomationEnabled"))
        unsafeBitCast(on, to: (@convention(c) (Int32) -> Void).self)(1)
    }

    override func tearDown() async throws {
        window?.isHidden = true
        window = nil
        await app?.disconnect()
        URLProtocol.unregisterClass(PlacedManagerProtocol.self)
    }

    private func until(_ what: String, _ done: () -> Bool) async throws {
        for _ in 0 ..< 200 where !done() { try await Task.sleep(for: .milliseconds(50)) }
        if !done() { throw NotReached(errorDescription: "\(what), shown: \(texts)") }
    }

    func show(_ destination: Destination, _ width: UIUserInterfaceSizeClass = .compact, _ style: UIUserInterfaceStyle = .light) async throws {
        app = AppModel()
        await app.connect(baseURL: URL(string: "http://placed.invalid")!, apiKey: nil)
        app.selection = destination
        window = UIWindow(windowScene: try XCTUnwrap(UIApplication.shared.connectedScenes.first as? UIWindowScene))
        window.traitOverrides.horizontalSizeClass = width
        window.overrideUserInterfaceStyle = style
        window.rootViewController = UIHostingController(rootView: WholeApp().environment(app))
        window.makeKeyAndVisible()
    }

    private func elements(_ object: NSObject) -> [NSObject] {
        if (object as? UIView)?.isHidden == true { return [] }
        if object.isAccessibilityElement { return [object] }
        return ((object.accessibilityElements as? [NSObject]) ?? (object as? UIView)?.subviews ?? []).flatMap(elements)
    }

    var texts: [String] { window.map(elements)?.compactMap(\.accessibilityLabel) ?? [] }

    func shows(_ words: String) -> Bool { texts.contains { $0.contains(words) } }

    func times(_ words: String) -> Int { texts.count { $0 == words } }

    func press(_ label: String) throws {
        let found = try XCTUnwrap(window.map(elements)?.first { $0.accessibilityLabel == label }, "\(label) in \(texts)")
        _ = found.accessibilityActivate()
    }

    func open(_ words: String) async throws {
        try await until("the card \(words)") { shows(words) }
        let found = try XCTUnwrap(window.map(elements)?.first { ($0.accessibilityLabel ?? "").contains(words) })
        _ = found.accessibilityActivate()
        try await until("the page") { pages > 1 && shows("Actions") }
        try await Task.sleep(for: .milliseconds(600))
    }

    func openRow(_ words: String) async throws {
        try await until("the card \(words)") { shows(words) }
        try await Task.sleep(for: .milliseconds(500))
        let cells = all(UICollectionViewCell.self, in: window).filter { cell in elements(cell).contains { ($0.accessibilityLabel ?? "").contains(words) } }
        let cell = try XCTUnwrap(cells.first)
        let list = try XCTUnwrap(sequence(first: cell as UIView, next: \.superview).lazy.compactMap { $0 as? UICollectionView }.first)
        let row = try XCTUnwrap(list.indexPath(for: cell))
        list.delegate?.collectionView?(list, didSelectItemAt: row)
        try await until("the page") { pages > 1 && shows("Actions") }
        try await Task.sleep(for: .milliseconds(600))
    }

    private func all<T: UIView>(_ type: T.Type, in view: UIView) -> [T] {
        ((view as? T).map { [$0] } ?? []) + view.subviews.flatMap { all(type, in: $0) }
    }

    private var bars: [UINavigationBar] { window.map { all(UINavigationBar.self, in: $0) }?.filter { $0.window != nil } ?? [] }

    private var everywhere: [NSObject] {
        let windows = UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.flatMap(\.windows)
        return windows.filter { !$0.isHidden }.flatMap(elements)
    }

    func choose(_ title: String) async throws {
        try press("Actions")
        try await until("\(title) in \(everywhere.compactMap(\.accessibilityLabel))") { everywhere.contains { $0.accessibilityLabel == title } }
        try await Task.sleep(for: .milliseconds(400))
        let item = try XCTUnwrap(everywhere.first { $0.accessibilityLabel == title } as? UIView)
        let views = sequence(first: item, next: \.superview)
        let list = try XCTUnwrap(views.first { $0.responds(to: Selector(("displayedMenu"))) }, title)
        let menu = try XCTUnwrap(list.value(forKey: "displayedMenu") as? UIMenu)
        let action = try XCTUnwrap(actions(menu).first { $0.title == title }, title)
        all(UIButton.self, in: window).forEach { $0.contextMenuInteraction?.dismissMenu() }
        try await until("the menu closes") { !everywhere.contains { $0.accessibilityLabel == title } }
        try await Task.sleep(for: .milliseconds(600))
        action.performWithSender(nil, target: nil)
        try await Task.sleep(for: .milliseconds(400))
    }

    private func actions(_ menu: UIMenu) -> [UIAction] {
        menu.children.flatMap { child in (child as? UIMenu).map(actions) ?? [child as? UIAction].compactMap { $0 } }
    }

    var pages: Int { bars.last?.items?.count ?? 0 }

    var title: String? { bars.last { ($0.items?.count ?? 0) > 1 }?.topItem?.title }

    private var saveItem: UIBarButtonItem? {
        guard app.sheet != nil else { return nil }
        return bars.last?.topItem?.trailingItemGroups.flatMap(\.barButtonItems).last { $0.action != nil && $0.isEnabled }
    }

    var canSave: Bool { saveItem != nil }

    func pressSave() throws {
        let item = try XCTUnwrap(saveItem)
        _ = item.target?.perform(item.action, with: item)
    }

    func fill(_ now: String, _ text: String) throws {
        let fields = window.map { all(UITextField.self, in: $0) } ?? []
        let field = try XCTUnwrap(fields.first { $0.text == now }, "\(now) in \(fields.map(\.text))")
        field.becomeFirstResponder()
        field.selectAll(nil)
        field.insertText(text)
        field.sendActions(for: .editingChanged)
    }

    func back() {
        func stacks(_ controller: UIViewController) -> [UINavigationController] {
            ((controller as? UINavigationController).map { [$0] } ?? []) + controller.children.flatMap(stacks)
        }
        window.rootViewController.map(stacks)?.last { $0.viewControllers.count > 1 }?.popViewController(animated: false)
    }
}
