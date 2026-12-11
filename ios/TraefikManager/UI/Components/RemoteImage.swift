import SwiftUI
import UIKit

enum IconAuth {
    static func key(for url: URL, auth: Connection?) -> String? {
        guard let auth, let key = auth.apiKey, !key.isEmpty else { return nil }
        let base = auth.baseURL
        guard let scheme = url.scheme?.lowercased(), scheme == base.scheme?.lowercased(),
              let host = url.host()?.lowercased(), !host.isEmpty, host == base.host()?.lowercased(),
              let urlPort = port(of: url), urlPort == port(of: base),
              underBasePath(url, base: base)
        else { return nil }
        return key
    }

    static func request(for url: URL, auth: Connection?) -> URLRequest {
        var request = URLRequest(url: url, timeoutInterval: 15)
        if let key = key(for: url, auth: auth) {
            request.cachePolicy = .reloadIgnoringLocalCacheData
            request.setValue(key, forHTTPHeaderField: "X-Api-Key")
            request.setValue("fetch", forHTTPHeaderField: "X-Requested-With")
        }
        return request
    }

    private static func segments(_ url: URL) -> [String]? {
        guard let path = URLComponents(url: url, resolvingAgainstBaseURL: false)?.percentEncodedPath else { return nil }
        if path.isEmpty { return [] }
        var parts = path.split(separator: "/", omittingEmptySubsequences: false).map(String.init)
        guard parts.first == "" else { return nil }
        parts.removeFirst()
        if parts.last == "" { parts.removeLast() }
        return parts.contains("") ? nil : parts
    }

    private static func underBasePath(_ url: URL, base: URL) -> Bool {
        guard let path = segments(url), let prefix = segments(base) else { return false }
        let unsafe = path.contains { segment in
            guard let decoded = segment.removingPercentEncoding else { return true }
            return decoded == "." || decoded == ".." || decoded.contains("/") || decoded.contains("\\")
        }
        guard !unsafe, path.count >= prefix.count else { return false }
        return Array(path.prefix(prefix.count)) == prefix
    }

    private static func port(of url: URL) -> Int? {
        if let port = url.port { return port }
        switch url.scheme?.lowercased() {
        case "https": return 443
        case "http": return 80
        default: return nil
        }
    }
}

final class RefuseKeyedIconRedirects: NSObject, URLSessionTaskDelegate, Sendable {
    static let shared = RefuseKeyedIconRedirects()

    func urlSession(
        _ session: URLSession,
        task: URLSessionTask,
        willPerformHTTPRedirection response: HTTPURLResponse,
        newRequest request: URLRequest,
        completionHandler: @escaping @Sendable (URLRequest?) -> Void
    ) {
        completionHandler(nil)
    }
}

actor ImageLoader {
    static let shared: ImageLoader = {
        IconDiskCache.clearLegacyURLCache()
        return ImageLoader(disk: .standard)
    }()

    private struct Download: Sendable {
        let data: Data
        let image: UIImage
    }

    private let session: URLSession

    private let keyedSession: URLSession

    private let disk: IconDiskCache?

    private let maxIconBytes: Int

    static func keyedConfiguration() -> URLSessionConfiguration {
        let config = URLSessionConfiguration.ephemeral
        config.urlCache = nil
        config.requestCachePolicy = .reloadIgnoringLocalCacheData
        return config
    }

    init(
        session: URLSession = .shared,
        keyedSession: URLSession = URLSession(configuration: ImageLoader.keyedConfiguration()),
        disk: IconDiskCache? = nil,
        maxIconBytes: Int = 2 * 1024 * 1024
    ) {
        self.session = session
        self.keyedSession = keyedSession
        self.disk = disk
        self.maxIconBytes = maxIconBytes
    }

    private let cache = NSCache<NSURL, UIImage>()
    private var failed = Set<URL>()
    private var inFlight: [URL: Task<Download?, Never>] = [:]
    private var refreshing: [URL: Task<Void, Never>] = [:]
    private var owner: Connection?
    private var adopted = false
    private var generation = 0

    private func use(_ auth: Connection?) -> Bool {
        guard adopted else {
            adopt(auth)
            return true
        }
        return auth == owner
    }

    func adopt(_ auth: Connection?) {
        guard !adopted || auth != owner else { return }
        let changed = adopted
        adopted = true
        owner = auth
        disk?.keepOnly(auth)
        guard changed else { return }
        reset()
    }

    func clear() {
        adopted = true
        owner = nil
        reset()
        disk?.clear()
    }

    private func reset() {
        generation += 1
        cache.removeAllObjects()
        failed.removeAll()
        inFlight.removeAll()
        refreshing.removeAll()
    }

    func image(for url: URL, auth: Connection?) async -> UIImage? {
        guard use(auth) else { return nil }
        if let cached = cache.object(forKey: url as NSURL) { return cached }
        if let entry = disk?.read(url, auth: auth), let image = UIImage(data: entry.data) {
            cache.setObject(image, forKey: url as NSURL)
            if entry.stale { refresh(url, auth: auth) }
            return image
        }
        if failed.contains(url) { return nil }
        if let task = inFlight[url] { return await task.value?.image }
        let task = download(url, auth: auth, reload: false)
        let started = generation
        inFlight[url] = task
        let result = await task.value
        guard started == generation else { return result?.image }
        inFlight[url] = nil
        if let result {
            cache.setObject(result.image, forKey: url as NSURL)
            disk?.write(result.data, for: url, auth: auth)
        } else {
            failed.insert(url)
        }
        return result?.image
    }

    func image(for urls: [URL], auth: Connection?) async -> UIImage? {
        for url in urls {
            guard !Task.isCancelled else { return nil }
            if let image = await image(for: url, auth: auth) { return image }
        }
        return nil
    }

    private func refresh(_ url: URL, auth: Connection?) {
        guard refreshing[url] == nil else { return }
        let started = generation
        let task = download(url, auth: auth, reload: true)
        refreshing[url] = Task {
            let result = await task.value
            finishRefresh(url, auth: auth, started: started, result: result)
        }
    }

    private func finishRefresh(_ url: URL, auth: Connection?, started: Int, result: Download?) {
        guard started == generation else { return }
        refreshing[url] = nil
        guard let result else { return }
        cache.setObject(result.image, forKey: url as NSURL)
        disk?.write(result.data, for: url, auth: auth)
    }

    private func download(_ url: URL, auth: Connection?, reload: Bool) -> Task<Download?, Never> {
        guard let scheme = url.scheme?.lowercased(), scheme == "https" || scheme == "http" else {
            return Task { nil }
        }
        let limit = maxIconBytes
        var request = IconAuth.request(for: url, auth: auth)
        if reload { request.cachePolicy = .reloadIgnoringLocalCacheData }
        let keyed = request.value(forHTTPHeaderField: "X-Api-Key") != nil
        let session = keyed ? keyedSession : self.session
        return Task {
            guard let (data, response) = try? await session.data(
                      for: request, delegate: keyed ? RefuseKeyedIconRedirects.shared : nil),
                  (response as? HTTPURLResponse).map({ (200..<300).contains($0.statusCode) }) ?? true,
                  response.expectedContentLength <= Int64(limit), data.count <= limit
            else { return nil }
            return await Self.decode(data, mimeType: response.mimeType)
        }
    }

    private static func decode(_ data: Data, mimeType: String?) async -> Download? {
        if let image = UIImage(data: data) { return Download(data: data, image: image) }
        guard SVGIcon.looksLikeSVG(data, mimeType: mimeType),
              let image = await SVGIcon.render(data), let png = image.pngData()
        else { return nil }
        return Download(data: png, image: image)
    }

    func refreshesSettled() async {
        while let task = refreshing.values.first {
            await task.value
        }
    }
}

struct RemoteImage<Placeholder: View>: View {
    @Environment(AppModel.self) private var app
    let urls: [URL]
    @ViewBuilder var placeholder: Placeholder

    @State private var image: UIImage?

    var body: some View {
        Group {
            if let image {
                Image(uiImage: image).resizable().scaledToFit()
            } else {
                placeholder
            }
        }
        .task(id: urls) {
            image = nil
            guard !urls.isEmpty else { return }
            let loaded = await ImageLoader.shared.image(for: urls, auth: app.connection)
            guard !Task.isCancelled else { return }
            image = loaded
        }
    }
}
