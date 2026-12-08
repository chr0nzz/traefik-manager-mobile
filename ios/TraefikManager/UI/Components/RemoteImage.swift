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
            request.setValue(key, forHTTPHeaderField: "X-Api-Key")
            request.setValue("fetch", forHTTPHeaderField: "X-Requested-With")
        }
        return request
    }

    private static func segments(_ url: URL) -> [String]? {
        guard let path = URLComponents(url: url, resolvingAgainstBaseURL: false)?.percentEncodedPath else { return nil }
        return path.split(separator: "/", omittingEmptySubsequences: true).map(String.init)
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
    static let shared = ImageLoader()

    private let session: URLSession

    init(session: URLSession = .shared) {
        self.session = session
    }

    private let cache = NSCache<NSURL, UIImage>()
    private var failed = Set<URL>()
    private var inFlight: [URL: Task<UIImage?, Never>] = [:]

    func image(for url: URL, auth: Connection?) async -> UIImage? {
        if let cached = cache.object(forKey: url as NSURL) { return cached }
        if failed.contains(url) { return nil }
        if let task = inFlight[url] { return await task.value }
        let session = self.session
        let task = Task<UIImage?, Never> {
            let request = IconAuth.request(for: url, auth: auth)
            let keyed = request.value(forHTTPHeaderField: "X-Api-Key") != nil
            guard let (data, response) = try? await session.data(
                      for: request, delegate: keyed ? RefuseKeyedIconRedirects.shared : nil),
                  (response as? HTTPURLResponse).map({ (200..<300).contains($0.statusCode) }) ?? true
            else { return nil }
            return UIImage(data: data)
        }
        inFlight[url] = task
        let image = await task.value
        inFlight[url] = nil
        if let image { cache.setObject(image, forKey: url as NSURL) } else { failed.insert(url) }
        return image
    }
}

struct RemoteImage<Placeholder: View>: View {
    @Environment(AppModel.self) private var app
    let url: URL?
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
        .task(id: url) {
            image = nil
            guard let url else { return }
            image = await ImageLoader.shared.image(for: url, auth: app.connection)
        }
    }
}
