import UIKit
import WebKit
import XCTest
@testable import TraefikManager

final class ProbeSchemeHandler: NSObject, WKURLSchemeHandler, @unchecked Sendable {
    nonisolated(unsafe) var hits: [URL] = []

    func webView(_ webView: WKWebView, start urlSchemeTask: WKURLSchemeTask) {
        if let url = urlSchemeTask.request.url { hits.append(url) }
        urlSchemeTask.didFailWithError(URLError(.cancelled))
    }

    func webView(_ webView: WKWebView, stop urlSchemeTask: WKURLSchemeTask) {}
}

@MainActor
final class SVGIconTests: XCTestCase {
    private let red = ##"<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 10 10"><rect width="10" height="10" fill="#ff0000"/></svg>"##

    private func center(_ image: UIImage) -> (r: UInt8, g: UInt8, b: UInt8, a: UInt8)? {
        guard let cg = image.cgImage else { return nil }
        var pixel = [UInt8](repeating: 0, count: 4)
        let ok = pixel.withUnsafeMutableBytes { buffer -> Bool in
            guard let context = CGContext(data: buffer.baseAddress, width: 1, height: 1, bitsPerComponent: 8, bytesPerRow: 4,
                                          space: CGColorSpaceCreateDeviceRGB(),
                                          bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue) else { return false }
            context.draw(cg, in: CGRect(x: -CGFloat(cg.width) / 2, y: -CGFloat(cg.height) / 2,
                                        width: CGFloat(cg.width), height: CGFloat(cg.height)))
            return true
        }
        return ok ? (pixel[0], pixel[1], pixel[2], pixel[3]) : nil
    }

    func testDetectsSVG() {
        XCTAssertTrue(SVGIcon.looksLikeSVG(Data(red.utf8), mimeType: nil))
        XCTAssertTrue(SVGIcon.looksLikeSVG(Data("\u{FEFF}  <?xml version=\"1.0\"?>\n<svg/>".utf8), mimeType: nil))
        XCTAssertTrue(SVGIcon.looksLikeSVG(Data("x".utf8), mimeType: "image/svg+xml"))
        XCTAssertFalse(SVGIcon.looksLikeSVG(Data("not an icon <svg/>".utf8), mimeType: "text/plain"))
        XCTAssertFalse(SVGIcon.wellFormed(Data("<html><svg/></html>".utf8)))
        XCTAssertFalse(SVGIcon.looksLikeSVG(Data([0x89, 0x50, 0x4E, 0x47]), mimeType: "image/png"))
        XCTAssertTrue(SVGIcon.looksLikeSVG(Data("<!-- made by hand -->\n<!DOCTYPE svg>\n<svg/>".utf8), mimeType: "text/plain"))
        let commented = "<?xml version=\"1.0\"?><!--" + String(repeating: "x", count: 2000) + "-->" + red
        XCTAssertTrue(SVGIcon.looksLikeSVG(Data(commented.utf8), mimeType: "text/plain"))
    }

    func testDeadlineEndsHungRender() async {
        let start = ContinuousClock.now
        let result = await SVGIcon.withDeadline(.milliseconds(200)) {
            try? await Task.sleep(for: .seconds(60))
            return UIImage()
        }
        XCTAssertNil(result)
        XCTAssertLessThan(ContinuousClock.now - start, .seconds(5))
        let next = await SVGIcon.render(Data(red.utf8))
        XCTAssertNotNil(next)
    }

    func testRendersSVGAtBoundedSize() async throws {
        let rendered = await SVGIcon.render(Data(red.utf8))
        let image = try XCTUnwrap(rendered)
        XCTAssertEqual(image.size.width, SVGIcon.side, accuracy: 1)
        XCTAssertEqual(image.size.height, SVGIcon.side, accuracy: 1)
        let pixel = try XCTUnwrap(center(image))
        XCTAssertGreaterThan(pixel.r, 200)
        XCTAssertLessThan(pixel.g, 60)
        XCTAssertGreaterThan(pixel.a, 200)
    }

    func testRefusesLargeSVG() async {
        let padding = String(repeating: " ", count: SVGIcon.maxBytes)
        let big = Data(red.replacingOccurrences(of: "<rect", with: "\(padding)<rect").utf8)
        XCTAssertGreaterThan(big.count, SVGIcon.maxBytes)
        let image = await SVGIcon.render(big)
        XCTAssertNil(image)
    }

    func testBrokenSVGGivesNothing() async {
        let image = await SVGIcon.render(Data("<svg xmlns=\"http://www.w3.org/2000/svg\"><nope".utf8))
        XCTAssertNil(image)
    }

    func testRefusesEntityDeclarations() async {
        let lol = """
        <?xml version="1.0"?><!DOCTYPE svg [<!ENTITY a "aaaaaaaaaa"><!ENTITY b "&a;&a;&a;&a;&a;&a;&a;&a;&a;&a;">]>\
        <svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 10 10"><rect width="10" height="10" fill="#ff0000"/><text>&b;</text></svg>
        """
        XCTAssertFalse(SVGIcon.wellFormed(Data(lol.utf8)))
        let image = await SVGIcon.render(Data(lol.utf8))
        XCTAssertNil(image)
        XCTAssertTrue(SVGIcon.wellFormed(Data(red.utf8)))
        XCTAssertFalse(SVGIcon.wellFormed(Data("<html><body/></html>".utf8)))
        let exported = "<?xml version=\"1.0\"?><!DOCTYPE svg PUBLIC \"-//W3C//DTD SVG 1.1//EN\" \"http://www.w3.org/Graphics/SVG/1.1/DTD/svg11.dtd\">" + red
        XCTAssertTrue(SVGIcon.wellFormed(Data(exported.utf8)))
    }

    private func declared(_ subset: String) -> Data {
        Data(("<?xml version=\"1.0\"?><!DOCTYPE svg [" + subset + "]>" + red).utf8)
    }

    func testRefusesUnparsedEntityDeclaration() {
        XCTAssertFalse(SVGIcon.wellFormed(declared("<!ENTITY pic SYSTEM \"x.png\" NDATA png>")))
    }

    func testRefusesNotationDeclaration() {
        XCTAssertFalse(SVGIcon.wellFormed(declared("<!NOTATION png SYSTEM \"image/png\">")))
    }

    func testRefusesAttributeDeclaration() {
        XCTAssertFalse(SVGIcon.wellFormed(declared("<!ATTLIST svg width CDATA \"10\">")))
    }

    func testTimedOutWorkIsCancelledAndWebViewReleased() async {
        let holder = SVGRender()
        weak var released: WKWebView?
        do {
            let view = WKWebView(frame: CGRect(x: 0, y: 0, width: 10, height: 10))
            holder.attach(view)
            released = view
        }
        var cancelled = false
        let result = await SVGIcon.withDeadline(.milliseconds(100), holder: holder) {
            do { try await Task.sleep(for: .seconds(30)) } catch { cancelled = true }
            return nil
        }
        XCTAssertNil(result)
        XCTAssertNil(holder.view)
        for _ in 0..<100 where released != nil || !cancelled { try? await Task.sleep(for: .milliseconds(20)) }
        XCTAssertNil(released)
        XCTAssertTrue(cancelled)
    }

    func testTimedOutRenderReleasesItsWebView() async {
        let holder = SVGRender()
        let result = await SVGIcon.rasterize(Data(red.utf8), deadline: .milliseconds(1), configure: nil, holder: holder)
        XCTAssertNil(result)
        XCTAssertNil(holder.view)
        for _ in 0..<150 where holder.lastView != nil { try? await Task.sleep(for: .milliseconds(20)) }
        XCTAssertNil(holder.lastView)
        let next = await SVGIcon.render(Data(red.utf8))
        XCTAssertNotNil(next)
    }

    func testNoScriptsOrExternalLoads() async {
        let probe = ProbeSchemeHandler()
        let svg = """
        <svg xmlns="http://www.w3.org/2000/svg" xmlns:xlink="http://www.w3.org/1999/xlink" viewBox="0 0 10 10">\
        <style>@import url("tmprobe://css/a.css"); rect{fill:url("tmprobe://css/b.png")}</style>\
        <rect width="10" height="10" fill="#00ff00"/>\
        <image href="tmprobe://img/a.png" width="10" height="10"/>\
        <image xlink:href="tmprobe://img/b.png" width="10" height="10"/>\
        <use href="tmprobe://use/c.svg#x"/>\
        <script>new Image().src="tmprobe://script/d.png";fetch("tmprobe://script/e")</script>\
        <foreignObject width="10" height="10"><iframe xmlns="http://www.w3.org/1999/xhtml" src="tmprobe://frame/f"></iframe></foreignObject>\
        </svg>
        """
        let image = await SVGIcon.render(Data(svg.utf8)) { $0.setURLSchemeHandler(probe, forURLScheme: "tmprobe") }
        try? await Task.sleep(for: .milliseconds(300))
        XCTAssertNotNil(image)
        XCTAssertEqual(probe.hits, [])
    }

    func testLoaderStoresRasterizedSVG() async throws {
        let root = FileManager.default.temporaryDirectory.appendingPathComponent("svg-cache-\(UUID().uuidString)", isDirectory: true)
        defer { try? FileManager.default.removeItem(at: root) }
        let disk = IconDiskCache(root: root)
        IconStubProtocol.seen = []
        IconStubProtocol.png = Data(red.utf8)
        let config = URLSessionConfiguration.ephemeral
        config.protocolClasses = [IconStubProtocol.self]
        let loader = ImageLoader(session: URLSession(configuration: config), disk: disk)
        let url = URL(string: "https://cdn.example.org/icon.svg")!
        let image = await loader.image(for: url, auth: nil)
        XCTAssertNotNil(image)
        let stored = try XCTUnwrap(disk.read(url, auth: nil))
        XCTAssertEqual(Array(stored.data.prefix(4)), [0x89, 0x50, 0x4E, 0x47])
        XCTAssertNotNil(UIImage(data: stored.data))
    }
}
