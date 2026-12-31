import SwiftUI
import UIKit
import XCTest
@testable import TraefikManager

final class RefusingProtocol: URLProtocol, @unchecked Sendable {
    nonisolated(unsafe) static var routes = ""
    nonisolated(unsafe) static var accepts = false
    nonisolated(unsafe) static var writes = 0
    static let taken = "A route named web already exists"

    override class func canInit(with request: URLRequest) -> Bool { request.url?.host == "refusing.invalid" }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }

    override func startLoading() {
        let path = request.url?.path ?? ""
        var answer = (200, "{}")
        if request.httpMethod != "GET" {
            Self.writes += 1
            answer = Self.accepts ? (200, #"{"ok":true,"name":"x"}"#) : (409, #"{"ok":false,"message":"\#(Self.taken)"}"#)
        } else if path.hasSuffix("/routes") {
            answer = (200, #"{"apps":[\#(Self.routes)],"middlewares":[{"name":"auth","type":"http","configFile":"a.yml","yaml":"\#((0 ..< 60).map { "k\($0): v" }.joined(separator: "\\n"))"}]}"#)
        } else if path == "/api/manager/version" {
            answer = (200, #"{"version":"2.0.0-beta.2"}"#)
        }
        let response = HTTPURLResponse(url: request.url!, statusCode: answer.0, httpVersion: "HTTP/1.1", headerFields: ["Content-Type": "application/json"])!
        client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
        client?.urlProtocol(self, didLoad: Data(answer.1.utf8))
        client?.urlProtocolDidFinishLoading(self)
    }

    override func stopLoading() {}
}

@MainActor
final class FormRefusalTests: XCTestCase {
    private let web = #"{"id":"a.yml::web","name":"web","protocol":"http","enabled":true,"configFile":"a.yml","provider":"file","rule":"Host(`x`)","target":"10.0.0.1:80"}"#

    override func setUp() async throws {
        RefusingProtocol.routes = web
        RefusingProtocol.accepts = false
        RefusingProtocol.writes = 0
        URLProtocol.registerClass(RefusingProtocol.self)
    }

    override func tearDown() async throws {
        URLProtocol.unregisterClass(RefusingProtocol.self)
        await AppModel().disconnect()
    }

    private func until(_ what: String, _ done: () -> Bool) async throws {
        for _ in 0 ..< 200 where !done() { try await Task.sleep(for: .milliseconds(50)) }
        XCTAssertTrue(done(), what)
    }

    private func find<T: UIView>(_ type: T.Type, in view: UIView) -> T? {
        (view as? T) ?? view.subviews.lazy.compactMap { self.find(type, in: $0) }.first
    }

    private func saveButton(in view: UIView) -> UIBarButtonItem? {
        find(UINavigationBar.self, in: view)?.items?.last?.trailingItemGroups.flatMap(\.barButtonItems).last { $0.action != nil && $0.isEnabled }
    }

    private func bottom(of list: UIScrollView) -> CGFloat {
        list.contentSize.height - list.bounds.height + list.adjustedContentInset.bottom
    }

    private func shown(_ form: some View, height: CGFloat = 340) async throws -> UIWindow {
        let app = AppModel()
        await app.connect(baseURL: URL(string: "http://refusing.invalid")!, apiKey: nil)
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.first as? UIWindowScene)
        let window = UIWindow(windowScene: scene)
        window.frame = CGRect(x: 0, y: 0, width: 390, height: height)
        window.rootViewController = UIHostingController(rootView: NavigationStack { form }.environment(app))
        window.makeKeyAndVisible()
        try await until("the form is shown") { (find(UICollectionView.self, in: window)?.numberOfSections ?? 0) > 1 && saveButton(in: window) != nil }
        try await Task.sleep(for: .milliseconds(500))
        return window
    }

    private func refusedTwice(_ form: some View) async throws {
        let window = try await shown(form)
        defer { window.isHidden = true }
        let list = try XCTUnwrap(find(UICollectionView.self, in: window))
        for round in 0 ..< 2 {
            try await until("the message is scrolled away") {
                list.setContentOffset(CGPoint(x: 0, y: bottom(of: list)), animated: false)
                list.layoutIfNeeded()
                return list.contentOffset.y > 100 - list.adjustedContentInset.top
            }
            try await Task.sleep(for: .milliseconds(400))
            let button = try XCTUnwrap(saveButton(in: window))
            _ = button.target?.perform(button.action, with: button)
            try await until("the refusal is in view, round \(round)") {
                list.contentOffset.y <= 40 - list.adjustedContentInset.top && saveButton(in: window) != nil
            }
        }
    }

    func testARefusedRouteShowsWhyTwiceInARow() async throws {
        try await refusedTwice(RouteFormView(routeKey: RouteKey(routeId: "a.yml::web", proto: "http", enabled: true, configFile: "a.yml")))
    }

    func testAnIncompleteRouteShowsWhyTwiceInARow() async throws {
        try await refusedTwice(RouteFormView(routeKey: nil))
    }

    func testARouteThatIsGoneShowsWhyTwiceInARow() async throws {
        RefusingProtocol.routes = ""
        try await refusedTwice(RouteFormView(routeKey: RouteKey(routeId: "a.yml::web", proto: "http", enabled: true, configFile: "a.yml")))
    }

    func testARefusedMiddlewareShowsWhyTwiceInARow() async throws {
        try await refusedTwice(MiddlewareFormView(key: MiddlewareKey(type: "http", name: "auth", configFile: "a.yml")))
    }

    func testARefusedServiceShowsWhyTwiceInARow() async throws {
        try await refusedTwice(ServiceEditorView(draft: ServiceDraft()) { _ in })
    }

    func testAMiddlewareThatCouldNotBeLoadedKeepsSayingSo() async throws {
        let configuration = URLSessionConfiguration.ephemeral
        configuration.protocolClasses = [RefusingProtocol.self]
        var client = APIClient(baseURL: URL(string: "http://refusing.invalid")!, apiKey: nil, agentId: nil)
        client.session = URLSession(configuration: configuration)
        let service = LiveService(client: client)
        let model = MiddlewareFormModel()
        await model.load(service: service, editing: MiddlewareKey(type: "http", name: "lost", configFile: "a.yml"), middlewares: [])
        let reason = try XCTUnwrap(model.error)
        XCTAssertTrue(reason.contains("lost"), reason)
        model.setProtocol(.tcp)
        XCTAssertEqual(model.error, reason)
        model.setProtocol(.http)
        model.selectTemplate("basicAuth")
        XCTAssertEqual(model.error, reason)
        model.setWizardText("users", "a:b")
        XCTAssertEqual(model.error, reason)
        let saved = await model.save(service: service)
        XCTAssertFalse(saved)
        XCTAssertEqual(model.error, reason)
    }

    private func sentOnce(_ form: some View) async throws {
        RefusingProtocol.accepts = true
        let window = try await shown(form)
        defer { window.isHidden = true }
        let button = try XCTUnwrap(saveButton(in: window))
        _ = button.target?.perform(button.action, with: button)
        try await until("the save was sent") { RefusingProtocol.writes == 1 }
        for _ in 0 ..< 30 {
            if let again = saveButton(in: window) { _ = again.target?.perform(again.action, with: again) }
            try await Task.sleep(for: .milliseconds(50))
        }
        XCTAssertEqual(RefusingProtocol.writes, 1)
    }

    func testASavedRouteIsSentOnce() async throws {
        try await sentOnce(RouteFormView(routeKey: RouteKey(routeId: "a.yml::web", proto: "http", enabled: true, configFile: "a.yml")))
    }

    func testASavedMiddlewareIsSentOnce() async throws {
        try await sentOnce(MiddlewareFormView(key: MiddlewareKey(type: "http", name: "auth", configFile: "a.yml")))
    }

    func testASavedServiceIsSentOnce() async throws {
        try await sentOnce(ServiceEditorView(draft: ServiceDraft(name: "api", children: [ServiceChildDraft(address: "10.0.0.1:80")])) { _ in })
    }
}
