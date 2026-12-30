import SwiftUI
import UIKit
import XCTest
@testable import TraefikManager

final class TwinManagerProtocol: URLProtocol, @unchecked Sendable {
    nonisolated(unsafe) static var middlewares: [(type: String, file: String, kind: String)] = []
    nonisolated(unsafe) static var others: [String] = []
    nonisolated(unsafe) static var version = "2.0.0-beta.2"
    nonisolated(unsafe) static var writes: [String] = []

    static let http = (type: "http", file: "a.yml", kind: "headers")
    static let tcp = (type: "tcp", file: "a.yml", kind: "ipAllowList")

    override class func canInit(with request: URLRequest) -> Bool { request.url?.host == "twins.invalid" }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }

    override func startLoading() {
        let path = request.url?.path ?? ""
        var body = "{}"
        if request.httpMethod != "GET" {
            var data = Data()
            if let stream = request.httpBodyStream {
                stream.open()
                var buffer = [UInt8](repeating: 0, count: 4096)
                while case let count = stream.read(&buffer, maxLength: buffer.count), count > 0 { data.append(contentsOf: buffer[0 ..< count]) }
            }
            Self.writes.append(path + "?" + String(decoding: request.httpBody ?? data, as: UTF8.self))
            body = #"{"ok":true}"#
        } else if path.hasSuffix("/routes") {
            let others = Self.others.map { #"{"name":"\#($0)","type":"http","configFile":"\#(Self.middlewares.first?.file ?? "")","yaml":"headers: {}"}"# }
            let all = others + Self.middlewares.map { #"{"name":"allow","type":"\#($0.type)","configFile":"\#($0.file)","yaml":"\#($0.kind):\n  a: b"}"#.replacingOccurrences(of: "\n", with: "\\n") }
            let route = { (id: String, proto: String) in #"{"id":"\#(id)","name":"\#(id)","protocol":"\#(proto)","enabled":true,"provider":"file","middlewares":["allow"]}"# }
            body = #"{"apps":[\#(route("web", "http")),\#(route("api", "http")),\#(route("db", "tcp"))],"middlewares":[\#(all.joined(separator: ","))]}"#
        } else if path == "/api/manager/version" {
            body = #"{"version":"\#(Self.version)"}"#
        }
        let response = HTTPURLResponse(url: request.url!, statusCode: 200, httpVersion: "HTTP/1.1", headerFields: ["Content-Type": "application/json"])!
        client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
        client?.urlProtocol(self, didLoad: Data(body.utf8))
        client?.urlProtocolDidFinishLoading(self)
    }

    override func stopLoading() {}
}

@MainActor
final class MiddlewareTwinListTests: XCTestCase {
    private typealias Fake = TwinManagerProtocol
    private var app: AppModel!
    private var window: UIWindow!

    override func setUp() async throws {
        let on = try XCTUnwrap(dlsym(dlopen("/usr/lib/libAccessibility.dylib", RTLD_NOW), "_AXSSetAutomationEnabled"))
        unsafeBitCast(on, to: (@convention(c) (Int32) -> Void).self)(1)
        URLProtocol.registerClass(TwinManagerProtocol.self)
        Fake.middlewares = [Fake.http, Fake.tcp]
        Fake.writes = []
        app = AppModel()
        await app.connect(baseURL: URL(string: "http://twins.invalid")!, apiKey: nil)
    }

    override func tearDown() async throws {
        URLProtocol.unregisterClass(TwinManagerProtocol.self)
        window?.isHidden = true
        window = nil
        await app.disconnect()
    }

    private func elements(_ object: NSObject) -> [NSObject] {
        if object.isAccessibilityElement { return [object] }
        return ((object.accessibilityElements as? [NSObject]) ?? (object as? UIView)?.subviews ?? []).flatMap(elements)
    }

    private func showing(_ words: String...) -> [NSObject] {
        elements(window).filter { one in words.allSatisfy { ((one.accessibilityLabel ?? "") + " " + (one.accessibilityValue ?? "")).contains($0) } }
    }

    private func until(_ what: String, _ done: () -> Bool) async throws {
        for _ in 0 ..< 200 where !done() { try await Task.sleep(for: .milliseconds(50)) }
        XCTAssertTrue(done(), what)
    }

    private func show() async throws {
        app.selection = .middlewares
        window = UIWindow(windowScene: try XCTUnwrap(UIApplication.shared.connectedScenes.first as? UIWindowScene))
        window.traitOverrides.horizontalSizeClass = .compact
        window.rootViewController = UIHostingController(rootView: MainShell().environment(app))
        window.makeKeyAndVisible()
    }

    private func opens(_ words: [String], _ kind: String, not other: String) async throws {
        try await show()
        try await until("the card with \(words)") { showing("allow", words[0], words[1]).count == 1 }
        try await Task.sleep(for: .milliseconds(700))
        XCTAssertTrue(try XCTUnwrap(showing("allow", words[0], words[1]).first).accessibilityActivate())
        try await until("the page") { !showing("Config file").isEmpty || !showing("a.yml").isEmpty }
        try await Task.sleep(for: .milliseconds(500))
        XCTAssertFalse(showing(kind).isEmpty, "the page of the \(kind)")
        XCTAssertTrue(showing(other).isEmpty, "not the \(other)")
    }

    func testTheTCPCardOpensTheTCPMiddleware() async throws { try await opens(["ipAllowList", "used by 1 route"], "ipAllowList", not: "headers") }

    func testTheHTTPCardOpensTheHTTPMiddleware() async throws { try await opens(["headers", "used by 2 routes"], "headers", not: "ipAllowList") }

    func testTwoEqualMiddlewaresBothShow() async throws {
        Fake.middlewares = [Fake.http, ("http", "a.yml", "buffering")]
        try await show()
        try await until("both cards") { showing("allow", "headers").count == 1 && showing("allow", "buffering").count == 1 }
    }
}
