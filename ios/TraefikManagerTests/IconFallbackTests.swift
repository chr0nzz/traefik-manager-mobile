import UIKit
import XCTest
@testable import TraefikManager

class FallbackStubProtocol: URLProtocol {
    nonisolated(unsafe) static var seen: [String] = []
    nonisolated(unsafe) static var keys: [String: String?] = [:]
    nonisolated(unsafe) static var images: Set<String> = []
    nonisolated(unsafe) static var png = Data()

    static let loginPage = Data(##"<!DOCTYPE html><html><head><meta charset="UTF-8"><title>Sign in</title></head><body><svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 1 1"><rect width="1" height="1"/></svg><form></form></body></html>"##.utf8)

    override class func canInit(with request: URLRequest) -> Bool { true }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }

    override func startLoading() {
        let url = request.url!
        let text = url.absoluteString
        FallbackStubProtocol.seen.append(text)
        FallbackStubProtocol.keys[text] = request.value(forHTTPHeaderField: "X-Api-Key")
        if url.host() == "gated.example.net" {
            let target = URL(string: "https://login.example.net/login")!
            let response = HTTPURLResponse(url: url, statusCode: 302, httpVersion: "HTTP/1.1",
                                           headerFields: ["Location": target.absoluteString])!
            client?.urlProtocol(self, wasRedirectedTo: URLRequest(url: target), redirectResponse: response)
            client?.urlProtocolDidFinishLoading(self)
            return
        }
        if url.host() == "login.example.net" {
            reply(url, 200, "text/html; charset=utf-8", FallbackStubProtocol.loginPage)
            return
        }
        if FallbackStubProtocol.images.contains(text) {
            reply(url, 200, "image/png", FallbackStubProtocol.png)
        } else {
            reply(url, 404, "text/plain", Data())
        }
    }

    private func reply(_ url: URL, _ status: Int, _ type: String, _ body: Data) {
        let response = HTTPURLResponse(url: url, statusCode: status, httpVersion: "HTTP/1.1",
                                       headerFields: ["Content-Type": type])!
        client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
        client?.urlProtocol(self, didLoad: body)
        client?.urlProtocolDidFinishLoading(self)
    }

    override func stopLoading() {}
}

final class KeyedFallbackStubProtocol: FallbackStubProtocol {}

final class IconFallbackTests: XCTestCase {
    private let base = URL(string: "https://tm.example.com")!
    private let auth = Connection(baseURL: URL(string: "https://tm.example.com")!, apiKey: "secret", demo: false)
    private var loader: ImageLoader!

    override func setUp() {
        super.setUp()
        FallbackStubProtocol.seen = []
        FallbackStubProtocol.keys = [:]
        FallbackStubProtocol.images = []
        FallbackStubProtocol.png = UIGraphicsImageRenderer(size: CGSize(width: 2, height: 2)).pngData { ctx in
            UIColor.red.setFill()
            ctx.fill(CGRect(x: 0, y: 0, width: 2, height: 2))
        }
        let config = URLSessionConfiguration.ephemeral
        config.protocolClasses = [FallbackStubProtocol.self]
        let keyed = ImageLoader.keyedConfiguration()
        keyed.protocolClasses = [KeyedFallbackStubProtocol.self]
        loader = ImageLoader(session: URLSession(configuration: config), keyedSession: URLSession(configuration: keyed))
    }

    private func config(_ json: String) throws -> DashboardConfig {
        try JSONDecoder().decode(DashboardConfig.self, from: Data(json.utf8))
    }

    private func route(_ id: String, _ name: String) -> Route {
        var route = Route(id: id, name: name)
        route.serviceName = name
        return route
    }

    func testShorterSlugsMatchWeb() {
        XCTAssertEqual(RouteIcons.shorterSlugs("jellyfin-private"), ["jellyfin"])
        XCTAssertEqual(RouteIcons.shorterSlugs("firefox-sync"), ["firefox"])
        XCTAssertEqual(RouteIcons.shorterSlugs("home-assistant-core-dev"), ["home-assistant-core", "home-assistant", "home"])
        XCTAssertEqual(RouteIcons.shorterSlugs("start"), [])
        XCTAssertEqual(RouteIcons.shorterSlugs(""), [])
        XCTAssertEqual(RouteIcons.shorterSlugs("-x"), [])
        XCTAssertEqual(RouteIcons.shorterSlugs("a--b"), ["a-", "a"])
    }

    func testAutoSlugTriesShorterSlugsOnTheServer() throws {
        let urls = RouteIcons.urls(for: route("jellyfin-private@file", "jellyfin-private"), config: DashboardConfig(), baseURL: base)
        XCTAssertEqual(urls.map(\.absoluteString), [
            "https://tm.example.com/api/dashboard/icon/jellyfin-private",
            "https://tm.example.com/api/dashboard/icon/jellyfin",
        ])
        let single = RouteIcons.urls(for: route("start@file", "start"), config: DashboardConfig(), baseURL: base)
        XCTAssertEqual(single.map(\.absoluteString), ["https://tm.example.com/api/dashboard/icon/start"])
    }

    func testCustomAndSlugOverridesFallBackToShorterAutoSlug() throws {
        let config = try config(#"{"route_overrides":{"v.yml::vellum-dev":{"icon_type":"url","icon_url":"https://gated.example.net/icon.svg"},"o.yml::flint-three":{"icon_type":"slug","icon_slug":"openwrt"}}}"#)
        let custom = RouteIcons.urls(for: route("v.yml::vellum-dev", "vellum-dev"), config: config, baseURL: base)
        XCTAssertEqual(custom.map(\.absoluteString), [
            "https://gated.example.net/icon.svg",
            "https://tm.example.com/api/dashboard/icon/vellum",
        ])
        let slug = RouteIcons.urls(for: route("o.yml::flint-three", "flint-three"), config: config, baseURL: base)
        XCTAssertEqual(slug.map(\.absoluteString), [
            "https://tm.example.com/api/dashboard/icon/openwrt",
            "https://tm.example.com/api/dashboard/icon/flint",
        ])
    }

    func testEmptyCustomURLFallsBackToSlugIcon() throws {
        let config = try config(#"{"route_overrides":{"vant-studio.yml::vant-studio":{"display_name":"Vant Studio","icon_type":"url"}}}"#)
        let urls = RouteIcons.urls(for: route("vant-studio.yml::vant-studio", "vant-studio"), config: config, baseURL: base)
        XCTAssertEqual(urls.map(\.absoluteString), [
            "https://tm.example.com/api/dashboard/icon/vant-studio",
            "https://tm.example.com/api/dashboard/icon/vant",
        ])
    }

    func testSlugOverrideIsCleanedLikeTheServer() throws {
        let cases: [(String, String?)] = [
            ("../api/settings", "apisettings"),
            ("a/b", "ab"),
            ("%2e%2e", "2e2e"),
            ("UPPER_case.png", "uppercasepng"),
            ("..", nil),
            ("/", nil),
            ("?x=1#y", "x1y"),
        ]
        for (raw, expected) in cases {
            var override = RouteOverride()
            override.iconType = "slug"
            override.iconSlug = raw
            var config = DashboardConfig()
            config.routeOverrides["r"] = override
            let urls = RouteIcons.urls(for: route("r", "home-lab-app"), config: config, baseURL: base)
            let wanted = (expected.map { ["https://tm.example.com/api/dashboard/icon/\($0)"] } ?? []) + [
                "https://tm.example.com/api/dashboard/icon/home",
            ]
            XCTAssertEqual(urls.map(\.absoluteString), wanted, raw)
            for url in urls {
                XCTAssertEqual(url.host(), "tm.example.com", raw)
                XCTAssertTrue(url.path().hasPrefix("/api/dashboard/icon/"), raw)
                XCTAssertNil(url.query(), raw)
                XCTAssertNil(url.fragment(), raw)
                XCTAssertEqual(url.pathComponents.count, 5, raw)
            }
        }
    }

    func testRowURLsNeedIconsOnAndALiveConnection() {
        let r = route("jellyfin-private@file", "jellyfin-private")
        let on = RouteIconContext(enabled: true, config: DashboardConfig())
        XCTAssertEqual(RouteIcons.rowURLs(for: r, context: on, connection: auth).count, 2)
        XCTAssertEqual(RouteIcons.rowURLs(for: r, context: RouteIconContext(), connection: auth), [])
        XCTAssertEqual(RouteIcons.rowURLs(for: r, context: on, connection: nil), [])
        XCTAssertEqual(RouteIcons.rowURLs(for: r, context: on, connection: Connection(baseURL: base, apiKey: nil, demo: true)), [])
    }

    func testMonogramMatchesWeb() {
        XCTAssertEqual(Monogram.letters("Home Assistant"), "HO")
        XCTAssertEqual(Monogram.letters("ny-backup"), "NY")
        XCTAssertEqual(Monogram.letters("x"), "X")
        XCTAssertEqual(Monogram.letters("-1a"), "1A")
        XCTAssertEqual(Monogram.letters("é日本9"), "9")
        XCTAssertEqual(Monogram.letters("日本"), "?")
        XCTAssertEqual(Monogram.letters(""), "?")
    }

    func testLoaderUsesShorterSlugWhenTheFullSlugIsMissing() async {
        FallbackStubProtocol.images = ["https://tm.example.com/api/dashboard/icon/jellyfin"]
        let urls = RouteIcons.urls(for: route("jellyfin-private@file", "jellyfin-private"), config: DashboardConfig(), baseURL: base)
        let image = await loader.image(for: urls, auth: auth)
        XCTAssertNotNil(image)
        XCTAssertEqual(FallbackStubProtocol.seen, [
            "https://tm.example.com/api/dashboard/icon/jellyfin-private",
            "https://tm.example.com/api/dashboard/icon/jellyfin",
        ])
    }

    func testLoaderStopsAtTheFirstIconThatLoads() async {
        FallbackStubProtocol.images = [
            "https://tm.example.com/api/dashboard/icon/a-b",
            "https://tm.example.com/api/dashboard/icon/a",
        ]
        let urls = ["https://tm.example.com/api/dashboard/icon/a-b", "https://tm.example.com/api/dashboard/icon/a"].compactMap(URL.init(string:))
        let image = await loader.image(for: urls, auth: auth)
        XCTAssertNotNil(image)
        XCTAssertEqual(FallbackStubProtocol.seen, ["https://tm.example.com/api/dashboard/icon/a-b"])
    }

    func testGatedCustomIconFallsThroughWithoutRenderingTheLoginPage() async {
        FallbackStubProtocol.images = []
        let config = try? config(#"{"route_overrides":{"m.yml::machine-dev":{"icon_type":"url","icon_url":"https://gated.example.net/favicon.svg"}}}"#)
        let urls = RouteIcons.urls(for: route("m.yml::machine-dev", "machine-dev"), config: config ?? DashboardConfig(), baseURL: base)
        let image = await loader.image(for: urls, auth: auth)
        XCTAssertNil(image)
        XCTAssertEqual(FallbackStubProtocol.seen, [
            "https://gated.example.net/favicon.svg",
            "https://login.example.net/login",
            "https://tm.example.com/api/dashboard/icon/machine",
        ])
        XCTAssertEqual(FallbackStubProtocol.keys["https://gated.example.net/favicon.svg"], .some(nil))
        XCTAssertEqual(FallbackStubProtocol.keys["https://login.example.net/login"], .some(nil))
        XCTAssertEqual(FallbackStubProtocol.keys["https://tm.example.com/api/dashboard/icon/machine"], .some("secret"))
        let again = await loader.image(for: urls, auth: auth)
        XCTAssertNil(again)
        XCTAssertEqual(FallbackStubProtocol.seen.count, 3)
    }

    func testGatedCustomIconFallsThroughToTheServerIcon() async {
        FallbackStubProtocol.images = ["https://tm.example.com/api/dashboard/icon/machine"]
        let config = try? config(#"{"route_overrides":{"m.yml::machine-dev":{"icon_type":"url","icon_url":"https://gated.example.net/favicon.svg"}}}"#)
        let urls = RouteIcons.urls(for: route("m.yml::machine-dev", "machine-dev"), config: config ?? DashboardConfig(), baseURL: base)
        let image = await loader.image(for: urls, auth: auth)
        XCTAssertNotNil(image)
        XCTAssertEqual(FallbackStubProtocol.seen.last, "https://tm.example.com/api/dashboard/icon/machine")
    }
}
