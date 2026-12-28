import SwiftUI
import UIKit

/// Brand palette shared with the Android app (`Palette.kt`), resolving light/dark automatically.
enum Palette {
    struct Pair: Hashable, Sendable {
        var light: UInt32
        var dark: UInt32
    }

    static let bgHex = Pair(light: 0xF6F8FA, dark: 0x0D1117)
    static let cardHex = Pair(light: 0xFFFFFF, dark: 0x161B22)
    static let textHex = Pair(light: 0x1F2328, dark: 0xE6EDF3)
    static let blueHex = Pair(light: 0x0969DA, dark: 0x24A1DE)
    static let secondaryContainerHex = Pair(light: 0xCCE5F6, dark: 0x1C3A50)
    static let onSecondaryContainerHex = Pair(light: 0x003A57, dark: 0x9ECFEF)

    static let bg = color(bgHex)
    static let card = color(cardHex)
    static let border = color(Pair(light: 0xD0D7DE, dark: 0x30363D))
    static let text = color(textHex)
    static let muted = color(Pair(light: 0x636E7B, dark: 0x7D8590))
    static let blue = color(blueHex)
    static let green = color(Pair(light: 0x1A7F37, dark: 0x22C55E))
    static let yellow = color(Pair(light: 0x9A6700, dark: 0xF59E0B))
    static let red = color(Pair(light: 0xCF222E, dark: 0xEF4444))
    static let orange = color(Pair(light: 0xBC4C00, dark: 0xF0883E))
    static let purple = color(Pair(light: 0x8250DF, dark: 0xA371F7))
    static let teal = color(Pair(light: 0x0E7069, dark: 0x1ABC9C))
    static let secondaryContainer = color(secondaryContainerHex)
    static let onSecondaryContainer = color(onSecondaryContainerHex)

    static func color(_ pair: Pair) -> Color {
        Color(UIColor { traits in
            UIColor(hex: traits.userInterfaceStyle == .dark ? pair.dark : pair.light)
        })
    }
}

enum Spacing {
    static let xs: CGFloat = 4
    static let sm: CGFloat = 8
    static let md: CGFloat = 12
    static let lg: CGFloat = 16
    static let xl: CGFloat = 24
    static let xxl: CGFloat = 32
}

enum Radius {
    static let sm: CGFloat = 8
    static let md: CGFloat = 10
    static let lg: CGFloat = 16
}

private extension UIColor {
    convenience init(hex: UInt32) {
        self.init(
            red: CGFloat((hex >> 16) & 0xFF) / 255,
            green: CGFloat((hex >> 8) & 0xFF) / 255,
            blue: CGFloat(hex & 0xFF) / 255,
            alpha: 1
        )
    }
}
