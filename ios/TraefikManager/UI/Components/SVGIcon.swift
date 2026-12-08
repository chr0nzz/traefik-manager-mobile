import UIKit
import WebKit

@MainActor
enum SVGIcon {
    static let maxBytes = 1024 * 1024
    static let side: CGFloat = 128
    static let timeout: Duration = .seconds(5)
    static let deadline: Duration = .seconds(10)

    private static var previous: Task<UIImage?, Never>?

    nonisolated static func looksLikeSVG(_ data: Data, mimeType: String?) -> Bool {
        if mimeType?.lowercased() == "image/svg+xml" { return true }
        let head = String(decoding: data.prefix(8192), as: UTF8.self)
            .trimmingCharacters(in: CharacterSet.whitespacesAndNewlines.union(CharacterSet(charactersIn: "\u{FEFF}")))
            .lowercased()
        return head.hasPrefix("<") && head.contains("<svg")
    }

    typealias Configure = @MainActor @Sendable (WKWebViewConfiguration) -> Void

    nonisolated static func render(_ data: Data, configure: Configure? = nil) async -> UIImage? {
        guard !data.isEmpty, data.count <= maxBytes, wellFormed(data) else { return nil }
        return await queued(data, configure: configure)
    }

    private static func queued(_ data: Data, configure: Configure?) async -> UIImage? {
        let before = previous
        let task = Task { @MainActor () -> UIImage? in
            _ = await before?.value
            return await withDeadline(deadline) { await draw(data, configure: configure) }
        }
        previous = task
        return await task.value
    }

    static func withDeadline(_ limit: Duration, _ work: @escaping @MainActor () async -> UIImage?) async -> UIImage? {
        let once = Once()
        return await withCheckedContinuation { continuation in
            once.waiter = continuation
            Task { @MainActor in once.finish(await work()) }
            Task { @MainActor in
                guard (try? await Task.sleep(for: limit)) != nil else { return }
                once.finish(nil)
            }
        }
    }

    nonisolated static func wellFormed(_ data: Data) -> Bool {
        let check = SVGRootCheck()
        let parser = XMLParser(data: data)
        parser.shouldResolveExternalEntities = false
        parser.shouldProcessNamespaces = true
        parser.delegate = check
        return parser.parse() && check.root == "svg" && !check.refused
    }

    static func html(for data: Data) -> String {
        let px = Int(side)
        return """
        <!doctype html><html><head>\
        <meta http-equiv="Content-Security-Policy" content="default-src 'none'; img-src data:; style-src 'unsafe-inline'">\
        <meta name="viewport" content="width=\(px),initial-scale=1">\
        <style>html,body{margin:0;padding:0;background:transparent;width:\(px)px;height:\(px)px;overflow:hidden}\
        img{display:block;width:\(px)px;height:\(px)px;object-fit:contain}</style>\
        </head><body><img alt="" src="data:image/svg+xml;base64,\(data.base64EncodedString())"></body></html>
        """
    }

    private static func draw(_ data: Data, configure: Configure?) async -> UIImage? {
        let config = WKWebViewConfiguration()
        config.websiteDataStore = .nonPersistent()
        config.defaultWebpagePreferences.allowsContentJavaScript = false
        config.preferences.javaScriptCanOpenWindowsAutomatically = false
        config.suppressesIncrementalRendering = true
        config.mediaTypesRequiringUserActionForPlayback = .all
        configure?(config)
        let view = WKWebView(frame: CGRect(x: 0, y: 0, width: side, height: side), configuration: config)
        view.isOpaque = false
        view.backgroundColor = .clear
        view.scrollView.backgroundColor = .clear
        view.scrollView.isScrollEnabled = false
        let gate = LoadGate()
        view.navigationDelegate = gate
        defer {
            view.stopLoading()
            view.navigationDelegate = nil
        }
        view.loadHTMLString(html(for: data), baseURL: nil)
        guard await gate.finished(within: timeout) else { return nil }
        let snapshot = WKSnapshotConfiguration()
        snapshot.rect = CGRect(x: 0, y: 0, width: side, height: side)
        snapshot.snapshotWidth = NSNumber(value: Double(side))
        snapshot.afterScreenUpdates = true
        guard let image = try? await view.takeSnapshot(configuration: snapshot), hasInk(image) else { return nil }
        return image
    }

    static func hasInk(_ image: UIImage) -> Bool {
        guard let cg = image.cgImage else { return false }
        let side = 32
        var pixels = [UInt8](repeating: 0, count: side * side * 4)
        let drawn = pixels.withUnsafeMutableBytes { buffer -> Bool in
            guard let context = CGContext(
                data: buffer.baseAddress, width: side, height: side, bitsPerComponent: 8, bytesPerRow: side * 4,
                space: CGColorSpaceCreateDeviceRGB(), bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue
            ) else { return false }
            context.draw(cg, in: CGRect(x: 0, y: 0, width: side, height: side))
            return true
        }
        guard drawn else { return false }
        return stride(from: 3, to: pixels.count, by: 4).contains { pixels[$0] > 8 }
    }
}

@MainActor
private final class Once {
    var waiter: CheckedContinuation<UIImage?, Never>?

    func finish(_ image: UIImage?) {
        waiter?.resume(returning: image)
        waiter = nil
    }
}

@MainActor
private final class LoadGate: NSObject, WKNavigationDelegate {
    private var done: Bool?
    private var waiter: CheckedContinuation<Bool, Never>?
    private var started = false

    func finished(within timeout: Duration) async -> Bool {
        if let done { return done }
        let timer = Task { @MainActor [weak self] in
            guard (try? await Task.sleep(for: timeout)) != nil else { return }
            self?.settle(false)
        }
        defer { timer.cancel() }
        return await withCheckedContinuation { waiter = $0 }
    }

    private func settle(_ value: Bool) {
        guard done == nil else { return }
        done = value
        waiter?.resume(returning: value)
        waiter = nil
    }

    func webView(_ webView: WKWebView, decidePolicyFor navigationAction: WKNavigationAction) async -> WKNavigationActionPolicy {
        guard !started, navigationAction.targetFrame?.isMainFrame == true else { return .cancel }
        started = true
        return .allow
    }

    func webView(_ webView: WKWebView, didFinish navigation: WKNavigation!) { settle(true) }

    func webView(_ webView: WKWebView, didFail navigation: WKNavigation!, withError error: Error) { settle(false) }

    func webView(_ webView: WKWebView, didFailProvisionalNavigation navigation: WKNavigation!, withError error: Error) {
        settle(false)
    }

    func webViewWebContentProcessDidTerminate(_ webView: WKWebView) { settle(false) }
}

private final class SVGRootCheck: NSObject, XMLParserDelegate {
    var root: String?
    var refused = false

    func parser(_ parser: XMLParser, didStartElement elementName: String, namespaceURI: String?,
                qualifiedName qName: String?, attributes attributeDict: [String: String] = [:]) {
        if root == nil { root = elementName.lowercased() }
    }

    func parser(_ parser: XMLParser, foundElementDeclarationWithName elementName: String, model: String) {
        refuse(parser)
    }

    func parser(_ parser: XMLParser, foundInternalEntityDeclarationWithName name: String, value: String?) {
        refuse(parser)
    }

    func parser(_ parser: XMLParser, foundExternalEntityDeclarationWithName name: String, publicID: String?, systemID: String?) {
        refuse(parser)
    }

    func parser(_ parser: XMLParser, foundUnparsedEntityDeclarationWithName name: String, publicID: String?,
                systemID: String?, notationName: String?) {
        refuse(parser)
    }

    func parser(_ parser: XMLParser, foundNotationDeclarationWithName name: String, publicID: String?, systemID: String?) {
        refuse(parser)
    }

    func parser(_ parser: XMLParser, foundAttributeDeclarationWithName attributeName: String, forElement elementName: String,
                type: String?, defaultValue: String?) {
        refuse(parser)
    }

    func parser(_ parser: XMLParser, resolveExternalEntityName name: String, systemID: String?) -> Data? {
        refuse(parser)
        return nil
    }

    private func refuse(_ parser: XMLParser) {
        refused = true
        parser.abortParsing()
    }
}
