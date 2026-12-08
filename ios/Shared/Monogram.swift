import SwiftUI

struct Monogram: View {
    let name: String
    let size: CGFloat

    static func letters(_ name: String) -> String {
        let kept = name.unicodeScalars.filter { $0.isASCII && CharacterSet.alphanumerics.contains($0) }
        let letters = String(String.UnicodeScalarView(kept.prefix(2))).uppercased()
        return letters.isEmpty ? "?" : letters
    }

    var body: some View {
        Text(verbatim: Self.letters(name))
            .font(.system(size: size, weight: .bold, design: .monospaced))
            .tracking(-0.02 * size)
            .foregroundStyle(Palette.muted)
            .opacity(0.7)
            .lineLimit(1)
            .accessibilityHidden(true)
    }
}
