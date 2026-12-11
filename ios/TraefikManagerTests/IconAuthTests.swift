import UIKit
import XCTest
@testable import TraefikManager

final class IconAuthTests: XCTestCase {
    private func key(_ url: String, base: String) -> String? {
        IconAuth.key(for: URL(string: url)!, auth: Connection(baseURL: URL(string: base)!, apiKey: "secret", demo: false))
    }

    func testKeyOnlyForSameSchemeHostAndPort() {
        XCTAssertEqual(key("https://tm.example/api/dashboard/icon/a", base: "https://tm.example"), "secret")
        XCTAssertEqual(key("https://TM.example:443/x.png", base: "https://tm.example/"), "secret")
        XCTAssertEqual(key("http://tm.example/x.png", base: "HTTP://tm.example:80"), "secret")
        XCTAssertEqual(key("https://tm.example:5955/sub/x.png", base: "https://tm.example:5955/sub/"), "secret")
        XCTAssertNil(key("http://tm.example/x.png", base: "https://tm.example"))
        XCTAssertNil(key("https://tm.example:8443/x.png", base: "https://tm.example"))
        XCTAssertNil(key("https://tm.example/x.png", base: "https://tm.example:5955"))
        XCTAssertNil(key("https://tm.example.evil.test/x.png", base: "https://tm.example"))
        XCTAssertNil(key("https://other.example/x.png", base: "https://tm.example"))
    }

    func testKeyOnlyUnderServerBasePath() {
        XCTAssertEqual(key("https://h.example/tm/api/dashboard/icon/a", base: "https://h.example/tm"), "secret")
        XCTAssertEqual(key("https://h.example/tm/x.png", base: "https://h.example/tm/"), "secret")
        XCTAssertEqual(key("https://h.example/tm", base: "https://h.example/tm/"), "secret")
        XCTAssertEqual(key("https://h.example/a/b/x.png", base: "https://h.example/a/b"), "secret")
        XCTAssertEqual(key("https://h.example/any/x.png", base: "https://h.example/"), "secret")
        XCTAssertNil(key("https://h.example/other/x.png", base: "https://h.example/tm"))
        XCTAssertNil(key("https://h.example/tmx/x.png", base: "https://h.example/tm"))
        XCTAssertNil(key("https://h.example/x.png", base: "https://h.example/tm/"))
        XCTAssertNil(key("https://h.example/a/x.png", base: "https://h.example/a/b"))
        XCTAssertNil(key("https://h.example/tm/../other/x.png", base: "https://h.example/tm"))
        XCTAssertNil(key("https://h.example/tm/%2e%2e/other/x.png", base: "https://h.example/tm"))
        XCTAssertNil(key("https://h.example/tm/..%2Fother/x.png", base: "https://h.example/tm"))
        XCTAssertNil(key("https://h.example/tm/..%5Cother/x.png", base: "https://h.example/tm"))
        XCTAssertNil(key("https://h.example/TM/x.png", base: "https://h.example/tm"))
        XCTAssertNil(key("https://h.example//tm/x.png", base: "https://h.example/tm"))
        XCTAssertNil(key("https://h.example/tm//x.png", base: "https://h.example/tm"))
        XCTAssertEqual(key("https://h.example/x.png", base: "https://h.example"), "secret")
    }

    func testKeyedRequestSkipsLocalCache() {
        let auth = Connection(baseURL: URL(string: "https://tm.example")!, apiKey: "secret", demo: false)
        XCTAssertEqual(IconAuth.request(for: URL(string: "https://tm.example/i.png")!, auth: auth).cachePolicy,
                       .reloadIgnoringLocalCacheData)
        XCTAssertEqual(IconAuth.request(for: URL(string: "https://cdn.example/i.png")!, auth: auth).cachePolicy,
                       .useProtocolCachePolicy)
    }

    func testKeyedSessionHasNoURLCache() {
        let config = ImageLoader.keyedConfiguration()
        XCTAssertNil(config.urlCache)
        XCTAssertEqual(config.requestCachePolicy, .reloadIgnoringLocalCacheData)
    }

    func testNoKeyWithoutConnectionOrKey() {
        let url = URL(string: "https://tm.example/x.png")!
        XCTAssertNil(IconAuth.key(for: url, auth: nil))
        XCTAssertNil(IconAuth.key(for: url, auth: Connection(baseURL: URL(string: "https://tm.example")!, apiKey: "", demo: false)))
        XCTAssertNil(IconAuth.key(for: url, auth: Connection(baseURL: URL(string: "https://tm.example")!, apiKey: nil, demo: false)))
    }

    func testRequestCarriesKeyOnlyForServer() {
        let auth = Connection(baseURL: URL(string: "https://tm.example")!, apiKey: "secret", demo: false)
        XCTAssertEqual(IconAuth.request(for: URL(string: "https://tm.example/i.png")!, auth: auth)
            .value(forHTTPHeaderField: "X-Api-Key"), "secret")
        XCTAssertNil(IconAuth.request(for: URL(string: "https://tm.example:8443/i.png")!, auth: auth)
            .value(forHTTPHeaderField: "X-Api-Key"))
    }
}

class IconStubProtocol: URLProtocol {
    nonisolated(unsafe) static var seen: [(url: URL, key: String?)] = []
    nonisolated(unsafe) static var keyedSessionURLs: [URL] = []
    nonisolated(unsafe) static var png = Data()

    override class func canInit(with request: URLRequest) -> Bool { true }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }

    override func startLoading() {
        let url = request.url!
        IconStubProtocol.seen.append((url, request.value(forHTTPHeaderField: "X-Api-Key")))
        if type(of: self) == KeyedIconStubProtocol.self { IconStubProtocol.keyedSessionURLs.append(url) }
        if let target = IconStubProtocol.redirect(for: url) {
            let response = HTTPURLResponse(url: url, statusCode: 302, httpVersion: "HTTP/1.1",
                                           headerFields: ["Location": target.absoluteString])!
            var next = URLRequest(url: target)
            next.allHTTPHeaderFields = request.allHTTPHeaderFields
            client?.urlProtocol(self, wasRedirectedTo: next, redirectResponse: response)
            client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
            client?.urlProtocol(self, didLoad: Data())
            client?.urlProtocolDidFinishLoading(self)
            return
        }
        let response = HTTPURLResponse(url: url, statusCode: 200, httpVersion: "HTTP/1.1",
                                       headerFields: ["Content-Type": "image/png"])!
        client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
        client?.urlProtocol(self, didLoad: IconStubProtocol.png)
        client?.urlProtocolDidFinishLoading(self)
    }

    override func stopLoading() {}

    private static func redirect(for url: URL) -> URL? {
        switch url.absoluteString {
        case "https://tm.example.com/api/dashboard/icon/a": URL(string: "https://other.example.net/steal.png")
        case "https://cdn.example.org/icon.png": URL(string: "https://tm.example.com/final.png")
        default: nil
        }
    }
}

final class KeyedIconStubProtocol: IconStubProtocol {}

final class IconLoaderRedirectTests: XCTestCase {
    private var loader: ImageLoader!
    private let auth = Connection(baseURL: URL(string: "https://tm.example.com")!, apiKey: "secret", demo: false)

    override func setUp() {
        super.setUp()
        IconStubProtocol.seen = []
        IconStubProtocol.keyedSessionURLs = []
        IconStubProtocol.png = UIGraphicsImageRenderer(size: CGSize(width: 2, height: 2)).pngData { ctx in
            UIColor.red.setFill()
            ctx.fill(CGRect(x: 0, y: 0, width: 2, height: 2))
        }
        let config = URLSessionConfiguration.ephemeral
        config.protocolClasses = [IconStubProtocol.self]
        let keyed = ImageLoader.keyedConfiguration()
        keyed.protocolClasses = [KeyedIconStubProtocol.self]
        loader = ImageLoader(session: URLSession(configuration: config), keyedSession: URLSession(configuration: keyed))
    }

    func testKeyedIconUsesKeyedSessionOnly() async {
        _ = await loader.image(for: URL(string: "https://tm.example.com/i.png")!, auth: auth)
        _ = await loader.image(for: URL(string: "https://cdn.example.org/final.png")!, auth: auth)
        XCTAssertEqual(IconStubProtocol.keyedSessionURLs.map(\.absoluteString), ["https://tm.example.com/i.png"])
    }

    func testConnectionChangeClearsMemoryCache() async {
        let url = URL(string: "https://tm.example.com/i.png")!
        let other = Connection(baseURL: URL(string: "https://tm.example.com")!, apiKey: "other", demo: false)
        let first = await loader.image(for: url, auth: auth)
        let second = await loader.image(for: url, auth: auth)
        XCTAssertNotNil(first)
        XCTAssertNotNil(second)
        XCTAssertEqual(IconStubProtocol.seen.count, 1)
        await loader.adopt(other)
        let switched = await loader.image(for: url, auth: other)
        XCTAssertNotNil(switched)
        XCTAssertEqual(IconStubProtocol.seen.map(\.key), ["secret", "other"])
    }

    func testKeyedIconDoesNotFollowRedirect() async {
        let image = await loader.image(for: URL(string: "https://tm.example.com/api/dashboard/icon/a")!, auth: auth)
        XCTAssertNil(image)
        XCTAssertEqual(IconStubProtocol.seen.first?.key, "secret")
        XCTAssertFalse(IconStubProtocol.seen.contains { $0.url.host() == "other.example.net" })
    }

    func testPublicIconFollowsRedirectWithoutKey() async {
        let image = await loader.image(for: URL(string: "https://cdn.example.org/icon.png")!, auth: auth)
        XCTAssertNotNil(image)
        XCTAssertEqual(IconStubProtocol.seen.map { $0.url.host() }, ["cdn.example.org", "tm.example.com"])
        XCTAssertTrue(IconStubProtocol.seen.allSatisfy { $0.key == nil })
    }
}
