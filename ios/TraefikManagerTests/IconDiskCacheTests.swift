import UIKit
import XCTest
@testable import TraefikManager

final class IconDiskCacheTests: XCTestCase {
    private var root: URL!
    private var disk: IconDiskCache!
    private let url = URL(string: "https://tm.example.com/api/dashboard/icon/grafana")!
    private let auth = Connection(baseURL: URL(string: "https://tm.example.com")!, apiKey: "super-secret-key-123", demo: false)
    private let other = Connection(baseURL: URL(string: "https://tm.example.com")!, apiKey: "another-key-456", demo: false)

    private static func png(_ color: UIColor) -> Data {
        UIGraphicsImageRenderer(size: CGSize(width: 2, height: 2)).pngData { ctx in
            color.setFill()
            ctx.fill(CGRect(x: 0, y: 0, width: 2, height: 2))
        }
    }

    private func loader(maxIconBytes: Int = 2 * 1024 * 1024) -> ImageLoader {
        let config = URLSessionConfiguration.ephemeral
        config.protocolClasses = [IconStubProtocol.self]
        let keyed = ImageLoader.keyedConfiguration()
        keyed.protocolClasses = [KeyedIconStubProtocol.self]
        return ImageLoader(session: URLSession(configuration: config), keyedSession: URLSession(configuration: keyed), disk: disk, maxIconBytes: maxIconBytes)
    }

    private func allPaths() -> [String] {
        let walker = FileManager.default.enumerator(at: root, includingPropertiesForKeys: nil)
        return (walker?.allObjects as? [URL] ?? []).map(\.path)
    }

    private func age(_ file: URL, by seconds: TimeInterval) throws {
        try FileManager.default.setAttributes([.modificationDate: Date().addingTimeInterval(-seconds)], ofItemAtPath: file.path)
    }

    override func setUpWithError() throws {
        try super.setUpWithError()
        root = FileManager.default.temporaryDirectory.appendingPathComponent("icon-cache-\(UUID().uuidString)", isDirectory: true)
        disk = IconDiskCache(root: root)
        IconStubProtocol.seen = []
        IconStubProtocol.keyedSessionURLs = []
        IconStubProtocol.png = Self.png(.red)
    }

    override func tearDownWithError() throws {
        try? FileManager.default.removeItem(at: root)
        try super.tearDownWithError()
    }

    func testDiskHitSurvivesNewLoaderWithoutNetwork() async {
        let first = await loader().image(for: url, auth: auth)
        XCTAssertNotNil(first)
        XCTAssertEqual(IconStubProtocol.seen.count, 1)
        let relaunched = await loader().image(for: url, auth: auth)
        XCTAssertNotNil(relaunched)
        XCTAssertEqual(IconStubProtocol.seen.count, 1)
    }

    func testUnkeyedIconAlsoCachedOnDisk() async {
        let cdn = URL(string: "https://cdn.example.org/final.png")!
        _ = await loader().image(for: cdn, auth: auth)
        let again = await loader().image(for: cdn, auth: auth)
        XCTAssertNotNil(again)
        XCTAssertEqual(IconStubProtocol.seen.count, 1)
        XCTAssertNotNil(disk.read(cdn, auth: auth))
    }

    func testScopedByConnection() async {
        _ = await loader().image(for: url, auth: auth)
        XCTAssertNotNil(disk.read(url, auth: auth))
        XCTAssertNil(disk.read(url, auth: other))
        let otherBase = Connection(baseURL: URL(string: "https://tm2.example.com")!, apiKey: auth.apiKey, demo: false)
        XCTAssertNil(disk.read(url, auth: otherBase))
        XCTAssertNotEqual(IconDiskCache.scope(for: auth), IconDiskCache.scope(for: other))
        XCTAssertNotEqual(IconDiskCache.scope(for: auth), IconDiskCache.scope(for: otherBase))
        let switched = await loader().image(for: url, auth: other)
        XCTAssertNotNil(switched)
        XCTAssertEqual(IconStubProtocol.seen.map(\.key), [auth.apiKey, other.apiKey])
    }

    func testConnectionChangeDeletesOtherConnectionsIcons() async {
        let loader = loader()
        _ = await loader.image(for: url, auth: auth)
        XCTAssertTrue(FileManager.default.fileExists(atPath: disk.folder(for: auth).path))
        await loader.adopt(other)
        _ = await loader.image(for: url, auth: other)
        XCTAssertFalse(FileManager.default.fileExists(atPath: disk.folder(for: auth).path))
        XCTAssertNotNil(disk.read(url, auth: other))
    }

    func testStartupWithNewConnectionDeletesOldIcons() async {
        _ = await loader().image(for: url, auth: auth)
        _ = await loader().image(for: url, auth: other)
        XCTAssertFalse(FileManager.default.fileExists(atPath: disk.folder(for: auth).path))
    }

    func testSameConnectionKeepsCache() async {
        let loader = loader()
        _ = await loader.image(for: url, auth: auth)
        let same = Connection(baseURL: URL(string: "https://tm.example.com")!, apiKey: "super-secret-key-123", demo: false)
        let again = await loader.image(for: url, auth: same)
        XCTAssertNotNil(again)
        XCTAssertEqual(IconStubProtocol.seen.count, 1)
        XCTAssertNotNil(disk.read(url, auth: auth))
    }

    func testOtherConnectionRefusedUntilAdopted() async {
        let loader = loader()
        _ = await loader.image(for: url, auth: auth)
        let refused = await loader.image(for: url, auth: other)
        XCTAssertNil(refused)
        XCTAssertEqual(IconStubProtocol.seen.map(\.key), [auth.apiKey])
        XCTAssertNil(disk.read(url, auth: other))
        XCTAssertNotNil(disk.read(url, auth: auth))
    }

    func testOldConnectionRefusedAfterClear() async {
        let loader = loader()
        _ = await loader.image(for: url, auth: auth)
        await loader.clear()
        let late = await loader.image(for: url, auth: auth)
        XCTAssertNil(late)
        XCTAssertEqual(IconStubProtocol.seen.count, 1)
        XCTAssertFalse(FileManager.default.fileExists(atPath: root.path))
    }

    func testOversizedIconRefused() async {
        let image = await loader(maxIconBytes: 64).image(for: url, auth: auth)
        XCTAssertNil(image)
        XCTAssertNil(disk.read(url, auth: auth))
    }

    func testNonHTTPIconRefused() async throws {
        let file = FileManager.default.temporaryDirectory.appendingPathComponent("icon-\(UUID().uuidString).png")
        try IconStubProtocol.png.write(to: file)
        defer { try? FileManager.default.removeItem(at: file) }
        let image = await loader().image(for: file, auth: auth)
        XCTAssertNil(image)
        XCTAssertTrue(IconStubProtocol.seen.isEmpty)
        XCTAssertNil(disk.read(file, auth: auth))
    }

    func testClearRemovesEverything() async {
        let loader = loader()
        _ = await loader.image(for: url, auth: auth)
        await loader.clear()
        XCTAssertFalse(FileManager.default.fileExists(atPath: root.path))
    }

    func testKeyNeverInPath() async {
        _ = await loader().image(for: url, auth: auth)
        let paths = allPaths()
        XCTAssertFalse(paths.isEmpty)
        for path in paths {
            XCTAssertFalse(path.contains("super-secret-key-123"))
            XCTAssertFalse(path.contains("tm.example.com"))
            XCTAssertFalse(path.contains("grafana"))
        }
        let scope = IconDiskCache.scope(for: auth)
        XCTAssertFalse(scope.contains("super-secret"))
        XCTAssertTrue(IconDiskCache.fileName(for: URL(string: "https://x.example/../../etc/passwd")!).allSatisfy { $0.isHexDigit })
    }

    func testFilesExcludedFromBackup() async throws {
        _ = await loader().image(for: url, auth: auth)
        let file = disk.file(for: url, auth: auth)
        XCTAssertEqual(try file.resourceValues(forKeys: [.isExcludedFromBackupKey]).isExcludedFromBackup, true)
        XCTAssertEqual(try root.resourceValues(forKeys: [.isExcludedFromBackupKey]).isExcludedFromBackup, true)
    }

    func testStaleIconServedThenReplaced() async throws {
        let old = Self.png(.blue)
        disk.write(old, for: url, auth: auth)
        try age(disk.file(for: url, auth: auth), by: 2 * 24 * 60 * 60)
        XCTAssertEqual(disk.read(url, auth: auth)?.stale, true)
        let loader = loader()
        let shown = await loader.image(for: url, auth: auth)
        XCTAssertEqual(shown?.pngData(), UIImage(data: old)?.pngData())
        await loader.refreshesSettled()
        XCTAssertEqual(IconStubProtocol.seen.count, 1)
        let fresh = disk.read(url, auth: auth)
        XCTAssertEqual(fresh?.data, IconStubProtocol.png)
        XCTAssertEqual(fresh?.stale, false)
    }

    func testFreshIconNotRefreshed() async {
        disk.write(Self.png(.blue), for: url, auth: auth)
        let loader = loader()
        _ = await loader.image(for: url, auth: auth)
        await loader.refreshesSettled()
        XCTAssertTrue(IconStubProtocol.seen.isEmpty)
    }

    func testSizeCapDeletesOldest() throws {
        let data = Data(repeating: 7, count: 1000)
        var capped = IconDiskCache(root: root)
        capped.maxBytes = 3000
        let urls = (0..<4).map { URL(string: "https://cdn.example.org/\($0).png")! }
        for (index, item) in urls.prefix(3).enumerated() {
            capped.write(data, for: item, auth: auth)
            try age(capped.file(for: item, auth: auth), by: TimeInterval(1000 - index * 100))
        }
        capped.write(data, for: urls[3], auth: auth)
        XCTAssertNil(capped.read(urls[0], auth: auth))
        XCTAssertNotNil(capped.read(urls[1], auth: auth))
        XCTAssertNotNil(capped.read(urls[2], auth: auth))
        XCTAssertNotNil(capped.read(urls[3], auth: auth))
    }

    func testLegacyURLCacheClearedOnce() throws {
        let suite = "icon-cache-test-\(UUID().uuidString)"
        let defaults = try XCTUnwrap(UserDefaults(suiteName: suite))
        defer { defaults.removePersistentDomain(forName: suite) }
        let cache = URLCache(memoryCapacity: 1_000_000, diskCapacity: 0)
        let request = URLRequest(url: url)
        let response = HTTPURLResponse(url: url, statusCode: 200, httpVersion: "HTTP/1.1", headerFields: nil)!
        cache.storeCachedResponse(CachedURLResponse(response: response, data: Data([1])), for: request)
        IconDiskCache.clearLegacyURLCache(defaults: defaults, cache: cache)
        XCTAssertNil(cache.cachedResponse(for: request))
        cache.storeCachedResponse(CachedURLResponse(response: response, data: Data([1])), for: request)
        IconDiskCache.clearLegacyURLCache(defaults: defaults, cache: cache)
        XCTAssertNotNil(cache.cachedResponse(for: request))
    }
}
