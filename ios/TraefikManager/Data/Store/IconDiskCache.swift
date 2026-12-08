import CryptoKit
import Foundation

struct IconDiskCache: Sendable {
    struct Entry {
        let data: Data
        let stale: Bool
    }

    let root: URL
    var maxAge: TimeInterval = 24 * 60 * 60
    var maxBytes = 50 * 1024 * 1024

    static let standard = IconDiskCache(
        root: FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask)[0]
            .appendingPathComponent("icons", isDirectory: true)
    )

    static func digest(_ text: String) -> String {
        SHA256.hash(data: Data(text.utf8)).map { String(format: "%02x", $0) }.joined()
    }

    static func scope(for auth: Connection?) -> String {
        guard let auth else { return digest("none") }
        let base = digest("\(auth.demo ? "demo" : "live")|\(auth.baseURL.absoluteString)")
        let key = digest("icon-key|\(auth.apiKey ?? "")")
        return "\(base)-\(key)"
    }

    static func fileName(for url: URL) -> String {
        digest(url.absoluteString)
    }

    func folder(for auth: Connection?) -> URL {
        root.appendingPathComponent(Self.scope(for: auth), isDirectory: true)
    }

    func file(for url: URL, auth: Connection?) -> URL {
        folder(for: auth).appendingPathComponent(Self.fileName(for: url), isDirectory: false)
    }

    func read(_ url: URL, auth: Connection?, now: Date = Date()) -> Entry? {
        let path = file(for: url, auth: auth)
        guard let data = try? Data(contentsOf: path), !data.isEmpty else { return nil }
        let modified = (try? path.resourceValues(forKeys: [.contentModificationDateKey]))?.contentModificationDate ?? .distantPast
        return Entry(data: data, stale: now.timeIntervalSince(modified) > maxAge)
    }

    func write(_ data: Data, for url: URL, auth: Connection?) {
        let manager = FileManager.default
        let folder = folder(for: auth)
        do {
            try manager.createDirectory(
                at: folder,
                withIntermediateDirectories: true,
                attributes: [.protectionKey: FileProtectionType.completeUntilFirstUserAuthentication]
            )
            var rootURL = root
            var rootValues = URLResourceValues()
            rootValues.isExcludedFromBackup = true
            try? rootURL.setResourceValues(rootValues)
            var target = folder.appendingPathComponent(Self.fileName(for: url), isDirectory: false)
            try data.write(to: target, options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication])
            var values = URLResourceValues()
            values.isExcludedFromBackup = true
            try? target.setResourceValues(values)
        } catch {
            return
        }
        trim()
    }

    func keepOnly(_ auth: Connection?) {
        let keep = Self.scope(for: auth)
        let manager = FileManager.default
        guard let folders = try? manager.contentsOfDirectory(at: root, includingPropertiesForKeys: nil) else { return }
        for folder in folders where folder.lastPathComponent != keep {
            try? manager.removeItem(at: folder)
        }
    }

    func clear() {
        try? FileManager.default.removeItem(at: root)
    }

    func trim() {
        let keys: [URLResourceKey] = [.isRegularFileKey, .fileSizeKey, .contentModificationDateKey]
        guard let walker = FileManager.default.enumerator(at: root, includingPropertiesForKeys: keys) else { return }
        var files: [(url: URL, size: Int, modified: Date)] = []
        var total = 0
        for case let url as URL in walker {
            guard let values = try? url.resourceValues(forKeys: Set(keys)), values.isRegularFile == true else { continue }
            let size = values.fileSize ?? 0
            total += size
            files.append((url, size, values.contentModificationDate ?? .distantPast))
        }
        guard total > maxBytes else { return }
        for entry in files.sorted(by: { $0.modified < $1.modified }) {
            guard total > maxBytes else { break }
            if (try? FileManager.default.removeItem(at: entry.url)) != nil { total -= entry.size }
        }
    }

    static func clearLegacyURLCache(defaults: UserDefaults = .standard, cache: URLCache = .shared) {
        let flag = "icons.legacyURLCacheCleared"
        guard !defaults.bool(forKey: flag) else { return }
        cache.removeAllCachedResponses()
        defaults.set(true, forKey: flag)
    }
}
