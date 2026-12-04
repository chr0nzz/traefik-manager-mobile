import SwiftUI

enum Bidi {
    static let listSeparator = " · "
    static let rtlListSeparator = " \u{2022} "

    static func ltr(_ text: String) -> String { "\u{2066}\(text)\u{2069}" }

    static func contentOrLtr(_ text: String) -> String { "\u{2068}\(text)\u{2069}" }

    static func list(_ text: String, direction: LayoutDirection) -> String {
        guard direction == .rightToLeft else { return text }
        return text.components(separatedBy: listSeparator).map { "\u{2067}\($0)\u{2069}" }.joined(separator: rtlListSeparator)
    }
}
