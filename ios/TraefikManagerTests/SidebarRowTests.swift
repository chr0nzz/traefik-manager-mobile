import SwiftUI
import UIKit
import XCTest
@testable import TraefikManager

@MainActor
final class SidebarRowTests: OpenPageCase {
    private func until(_ what: String, _ done: () -> Bool) async throws {
        for _ in 0 ..< 200 where !done() { try await Task.sleep(for: .milliseconds(50)) }
        if !done() { throw NotReached(errorDescription: "\(what), shown: \(texts)") }
    }

    private func cells(_ view: UIView) -> [UICollectionViewCell] {
        (view as? UICollectionView)?.visibleCells ?? view.subviews.flatMap(cells)
    }

    private var selected: UICollectionViewCell? { cells(window).first { $0.configurationState.isSelected } }

    private func luminance(_ pixel: (UInt8, UInt8, UInt8)) -> Double {
        func linear(_ part: UInt8) -> Double {
            let value = Double(part) / 255
            return value <= 0.04045 ? value / 12.92 : pow((value + 0.055) / 1.055, 2.4)
        }
        return 0.2126 * linear(pixel.0) + 0.7152 * linear(pixel.1) + 0.0722 * linear(pixel.2)
    }

    private func contrast(of area: CGRect) throws -> (Double, String) {
        let format = UIGraphicsImageRendererFormat()
        format.scale = 2
        format.preferredRange = .standard
        let image = UIGraphicsImageRenderer(size: area.size, format: format).image { _ in
            window.drawHierarchy(in: CGRect(x: -area.minX, y: -area.minY, width: window.bounds.width, height: window.bounds.height), afterScreenUpdates: true)
        }
        let cg = try XCTUnwrap(image.cgImage)
        var data = [UInt8](repeating: 0, count: cg.width * cg.height * 4)
        let context = try XCTUnwrap(CGContext(data: &data, width: cg.width, height: cg.height, bitsPerComponent: 8, bytesPerRow: cg.width * 4,
                                              space: CGColorSpace(name: CGColorSpace.sRGB)!, bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue))
        context.draw(cg, in: CGRect(x: 0, y: 0, width: cg.width, height: cg.height))
        var counts: [UInt32: Int] = [:]
        for at in stride(from: 0, to: data.count, by: 4) { counts[UInt32(data[at]) << 16 | UInt32(data[at + 1]) << 8 | UInt32(data[at + 2]), default: 0] += 1 }
        func split(_ rgb: UInt32) -> (UInt8, UInt8, UInt8) { (UInt8(rgb >> 16 & 255), UInt8(rgb >> 8 & 255), UInt8(rgb & 255)) }
        let ground = try XCTUnwrap(counts.max { $0.value < $1.value }?.key)
        let back = luminance(split(ground))
        let best = counts.keys.map { rgb in
            let ink = luminance(split(rgb))
            return (max(ink, back) + 0.05) / (min(ink, back) + 0.05)
        }.max() ?? 1
        return (best, String(format: "#%06x", ground))
    }

    private let accents: [(String, String)] = [
        ("", ""), ("#858b94", "#63686e"), ("#24a1de", "#0969da"), ("#e0987a", "#9c4a2a"), ("#8fb4e8", "#3a5f96"), ("#5fb8c9", "#0f6b7d"),
        ("#24a1de", "#0860c4"), ("#d9480f", "#d9480f"), ("#ffff00", "#ffff00"), ("#000000", "#000000"), ("#ffffff", "#ffffff"),
    ]

    private func searchField(_ view: UIView) -> UISearchTextField? {
        if let field = view as? UISearchTextField { return field }
        for next in view.subviews { if let field = searchField(next) { return field } }
        return nil
    }

    private func measure(_ state: String, _ accent: String) async throws {
        try await Task.sleep(for: .milliseconds(400))
        let cell = try XCTUnwrap(selected)
        let area = cell.convert(cell.bounds.insetBy(dx: 14, dy: 8), to: window)
        let words = CGRect(x: area.minX + 36, y: area.minY, width: 90, height: area.height)
        let icon = CGRect(x: area.minX, y: area.minY, width: 30, height: area.height)
        let count = CGRect(x: area.maxX - 26, y: area.minY, width: 26, height: area.height)
        for (part, place) in [("words", words), ("icon", icon), ("count", count)] {
            let (value, ground) = try contrast(of: place)
            XCTAssertGreaterThan(value, 4.5, "\(part) of \(accent), \(state), on \(ground)")
        }
    }

    func testTheSelectedRowIsReadable() async throws {
        try XCTSkipUnless(UIDevice.current.userInterfaceIdiom == .pad, "the sidebar is an iPad layout")
        Fake.services = (1 ... 8).map { #"{"name":"api\#($0)@file","provider":"file","status":"disabled","error":["x"],"loadBalancer":{"servers":[]}}"# }
        for style in [UIUserInterfaceStyle.light, .dark] {
            for (dark, light) in accents {
                Fake.accent = dark.isEmpty ? "" : ##","accent":{"dark":"\##(dark)","light":"\##(light)"}"##
                try await show(.services, .regular, style)
                try await until("the accent \(dark)") { AccentTheme.shared.server?.dark == (dark.isEmpty ? nil : dark) }
                try await until("the selected row") { selected != nil && searchField(window) != nil }
                await app.refreshDashboard()
                try await until("the alerts") { app.navBadges[.services]?.alerts == 8 }
                try await measure("focused", style == .dark ? dark : light)
                window.traitOverrides.activeAppearance = .inactive
                try await measure("window not active", style == .dark ? dark : light)
                window.traitOverrides.activeAppearance = .active
                searchField(window)?.becomeFirstResponder()
                try await measure("greyed out", style == .dark ? dark : light)
                window.traitOverrides.activeAppearance = .inactive
                try await measure("greyed out, window not active", style == .dark ? dark : light)
                window.isHidden = true
                await app.disconnect()
            }
        }
    }
}
