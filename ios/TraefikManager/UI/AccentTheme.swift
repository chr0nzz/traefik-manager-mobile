import Observation
import SwiftUI

struct AccentColors: Hashable, Sendable {
    var accent: Palette.Pair
    var onAccent: Palette.Pair
    var selected: Palette.Pair
    var onSelected: Palette.Pair

    static let builtIn = AccentColors(
        accent: Palette.blueHex,
        onAccent: Palette.Pair(light: 0xFFFFFF, dark: 0xFFFFFF),
        selected: Palette.secondaryContainerHex,
        onSelected: Palette.onSecondaryContainerHex
    )

    static let ink = Palette.Pair(light: 0xFFFFFF, dark: 0x04141D)

    static func from(_ server: ServerAccent) -> AccentColors {
        func shade(_ hex: String, _ side: KeyPath<Palette.Pair, UInt32>, dark: Bool) -> UInt32 {
            AccentShade.readable(AccentShade.parse(hex), bg: Palette.bgHex[keyPath: side], card: Palette.cardHex[keyPath: side], dark: dark)
        }
        let accent = Palette.Pair(light: shade(server.light, \.light, dark: false), dark: shade(server.dark, \.dark, dark: true))
        return AccentColors(
            accent: accent,
            onAccent: ink,
            selected: Palette.Pair(light: AccentShade.mix(Palette.cardHex.light, accent.light, 0.2),
                                   dark: AccentShade.mix(Palette.cardHex.dark, accent.dark, 0.25)),
            onSelected: Palette.textHex
        )
    }
}

@MainActor
@Observable
final class AccentTheme {
    static let shared = AccentTheme()
    static let snapshotName = "accent"

    private(set) var server: ServerAccent?

    var colors: AccentColors { server.map(AccentColors.from) ?? .builtIn }

    var tint: Color? { server == nil ? nil : Palette.accent }

    func restore(key: String?) {
        server = key.flatMap { SnapshotStore.read(ServerAccent.self, name: Self.snapshotName, key: $0) }
    }

    func refresh(service: TMService, key: String?, isCurrent: () -> Bool) async {
        guard let key, let answer = try? await service.uiPrefs(), isCurrent() else { return }
        let accent = ServerAccent(answer.accent)
        if server != accent { server = accent }
        SnapshotStore.write(accent, name: Self.snapshotName, key: key)
    }
}

@MainActor
extension Palette {
    static var accent: Color { color(AccentTheme.shared.colors.accent) }
    static var onAccent: Color { color(AccentTheme.shared.colors.onAccent) }
    static var selected: Color { color(AccentTheme.shared.colors.selected) }
    static var onSelected: Color { color(AccentTheme.shared.colors.onSelected) }
}

private struct ProminentButton: ViewModifier {
    func body(content: Content) -> some View {
        if AccentTheme.shared.server == nil {
            content.buttonStyle(.borderedProminent)
        } else {
            content.buttonStyle(.borderedProminent).foregroundStyle(Palette.onAccent)
        }
    }
}

private struct OnAccentRow: ViewModifier {
    @Environment(\.backgroundProminence) private var prominence
    let selected: Bool

    func body(content: Content) -> some View {
        if selected {
            content.labelStyle(SelectedLabel(ink: prominence == .increased ? Palette.color(AccentColors.ink) : Palette.text))
        } else {
            content
        }
    }
}

private struct SelectedLabel: LabelStyle {
    let ink: Color

    func makeBody(configuration: Configuration) -> some View {
        Label {
            configuration.title.foregroundStyle(ink)
        } icon: {
            configuration.icon.foregroundStyle(ink)
        }
    }
}

extension View {
    func onAccentRow(_ selected: Bool) -> some View { modifier(OnAccentRow(selected: selected)) }

    func prominentButton() -> some View { modifier(ProminentButton()) }
}
