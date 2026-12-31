import SwiftUI
import UIKit
import XCTest
@testable import TraefikManager

final class HeldAnswerProtocol: URLProtocol, @unchecked Sendable {
    nonisolated(unsafe) static var hold: String?
    nonisolated(unsafe) static var held: [(HeldAnswerProtocol, Thread)] = []
    private static let lock = NSLock()

    static var waiting: Int { lock.withLock { held.count } }

    static func release() {
        let ready = lock.withLock {
            defer { held = []; hold = nil }
            return held
        }
        for (request, thread) in ready { request.perform(#selector(answer), on: thread, with: nil, waitUntilDone: false) }
    }

    override class func canInit(with request: URLRequest) -> Bool { request.url?.host == "late.invalid" }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }

    private var onAgent: Bool { request.url?.path.contains("/a1/") ?? false }

    override func startLoading() {
        let waits = Self.lock.withLock {
            guard !onAgent, let hold = Self.hold, request.url?.path.contains(hold) == true else { return false }
            Self.held.append((self, Thread.current))
            return true
        }
        if !waits { answer() }
    }

    @objc private func answer() {
        let path = request.url?.path ?? ""
        let entries = onAgent ? 1 : 3
        let body: String
        switch path {
        case "/api/agents":
            body = #"{"agents":[{"id":"a1","name":"a1","url":"http://a1.invalid"}]}"#
        case _ where path.hasSuffix("/traefik/certs"):
            body = #"{"certs":[\#((0 ..< entries).map { #"{"resolver":"le","main":"c\#($0).example.com"}"# }.joined(separator: ","))]}"#
        case _ where path.hasSuffix("/traefik/plugins"):
            body = #"{"plugins":[\#((0 ..< entries).map { #"{"name":"p\#($0)","moduleName":"github.com/x/p\#($0)","version":"v1.0.0"}"# }.joined(separator: ","))]}"#
        case _ where path.hasSuffix("/routes") && request.httpMethod == "GET":
            body = #"{"apps":[{"id":"a.yml::web","name":"web","protocol":"http","enabled":true,"configFile":"a.yml","provider":"file","rule":"Host(`x`)"}],"middlewares":[]}"#
        case "/api/manager/version":
            body = #"{"version":"2.0.0-beta.2"}"#
        default:
            body = #"{"ok":true}"#
        }
        let response = HTTPURLResponse(url: request.url!, statusCode: 200, httpVersion: "HTTP/1.1", headerFields: ["Content-Type": "application/json"])!
        client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
        client?.urlProtocol(self, didLoad: Data(body.utf8))
        client?.urlProtocolDidFinishLoading(self)
    }

    override func stopLoading() {}
}

@MainActor
final class LateAnswerTests: XCTestCase {
    private let address = URL(string: "http://late.invalid")!

    override func setUp() async throws {
        HeldAnswerProtocol.release()
        URLProtocol.registerClass(HeldAnswerProtocol.self)
    }

    override func tearDown() async throws {
        HeldAnswerProtocol.release()
        URLProtocol.unregisterClass(HeldAnswerProtocol.self)
        await AppModel().disconnect()
    }

    private func until(_ what: String, _ done: () -> Bool) async throws {
        for _ in 0 ..< 200 where !done() { try await Task.sleep(for: .milliseconds(50)) }
        XCTAssertTrue(done(), what)
    }

    private func lateCount(_ destination: Destination, hold: String, load: (AppModel) async throws -> Void) async throws {
        let app = AppModel()
        await app.connect(baseURL: address, apiKey: nil)
        XCTAssertEqual(app.listCounts[destination], 3)
        HeldAnswerProtocol.hold = hold
        try await load(app)
        try await until("the old server was asked") { HeldAnswerProtocol.waiting > 0 }
        await app.switchServer(to: "a1")
        XCTAssertEqual(app.listCounts[destination], 1)
        HeldAnswerProtocol.release()
        try await Task.sleep(for: .milliseconds(700))
        XCTAssertEqual(app.listCounts[destination], 1)
    }

    private func refreshButton(in view: UIView) -> UIBarButtonItem? {
        if let bar = view as? UINavigationBar {
            return bar.items?.last?.trailingItemGroups.flatMap(\.barButtonItems).last { $0.action != nil }
        }
        return view.subviews.lazy.compactMap { self.refreshButton(in: $0) }.first
    }

    private func lateScreen(_ destination: Destination, hold: String, _ screen: some View) async throws {
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.first as? UIWindowScene)
        let window = UIWindow(windowScene: scene)
        window.frame = CGRect(x: 0, y: 0, width: 390, height: 844)
        try await lateCount(destination, hold: "/nothing") { app in
            window.rootViewController = UIHostingController(rootView: NavigationStack { screen }.environment(app))
            window.makeKeyAndVisible()
            try await until("the refresh button is shown") { refreshButton(in: window) != nil }
            try await Task.sleep(for: .milliseconds(500))
            HeldAnswerProtocol.hold = hold
            let button = try XCTUnwrap(refreshButton(in: window))
            _ = button.target?.perform(button.action, with: button)
        }
        window.isHidden = true
    }

    func testALateCertificateCountIsDropped() async throws {
        try await lateCount(.certificates, hold: "/traefik/certs") { app in Task { await app.refresh() } }
    }

    func testALatePluginCountIsDropped() async throws {
        try await lateCount(.plugins, hold: "/traefik/plugins") { app in Task { await app.refresh() } }
    }

    func testTheCertificatesScreenDoesNotCountForAnotherServer() async throws {
        try await lateScreen(.certificates, hold: "/traefik/certs", CertificatesView())
    }

    func testThePluginsScreenDoesNotCountForAnotherServer() async throws {
        try await lateScreen(.plugins, hold: "/traefik/plugins", PluginsView())
    }

    private func lateWrite(hold: String, _ write: @escaping @MainActor (RoutesStore, Route, TMService) async throws -> Void) async throws -> RoutesStore {
        let host = LiveService(client: APIClient(baseURL: address, apiKey: nil, agentId: nil))
        let store = RoutesStore()
        await store.load(service: host, cacheKey: nil)
        let route = try XCTUnwrap(store.routes.first)
        HeldAnswerProtocol.hold = hold
        let late = Task { try await write(store, route, host) }
        try await until("the write was sent") { HeldAnswerProtocol.waiting > 0 }
        store.reset()
        await store.load(service: host.scoped(to: "a1"), cacheKey: nil)
        HeldAnswerProtocol.release()
        try await late.value
        return store
    }

    func testALateToggleDoesNotChangeAnotherServer() async throws {
        let store = try await lateWrite(hold: "/toggle") { try await $0.toggle($1, service: $2) }
        XCTAssertEqual(store.routes.map(\.enabled), [true])
        XCTAssertEqual(store.changes, 0)
    }

    func testALateDeleteDoesNotChangeAnotherServer() async throws {
        let store = try await lateWrite(hold: "/delete") { try await $0.delete($1, service: $2) }
        XCTAssertEqual(store.routes.map(\.name), ["web"])
        XCTAssertEqual(store.changes, 0)
    }

    func testAToggleAndDeleteOnTheSameServerStillCount() async throws {
        let host = LiveService(client: APIClient(baseURL: address, apiKey: nil, agentId: nil))
        let store = RoutesStore()
        await store.load(service: host, cacheKey: nil)
        try await store.toggle(try XCTUnwrap(store.routes.first), service: host)
        XCTAssertEqual(store.routes.map(\.enabled), [false])
        await store.load(service: host, cacheKey: nil)
        try await store.delete(try XCTUnwrap(store.routes.first), service: host)
        XCTAssertTrue(store.routes.isEmpty)
        XCTAssertEqual(store.changes, 2)
    }
}
