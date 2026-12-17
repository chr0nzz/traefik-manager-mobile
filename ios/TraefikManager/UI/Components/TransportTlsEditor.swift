import SwiftUI

struct TransportTlsEditor: View {
    @Binding var value: TransportTlsForm
    let withCurves: Bool
    @State private var confirmStrict = false

    var body: some View {
        TlsVersionPicker(label: String(localized: "Min TLS version"), selection: $value.minVersion)
        TlsVersionPicker(label: String(localized: "Max TLS version"), selection: $value.maxVersion)
        TlsLinesField(
            label: String(localized: "Cipher suites"),
            help: String(localized: "One per line. Only applies to TLS 1.2 and older. Leave empty to use Traefik defaults."),
            text: $value.cipherSuites,
            choices: TransportTls.cipherSuites,
            placeholder: "TLS_ECDHE_RSA_WITH_AES_256_GCM_SHA384"
        )
        if withCurves {
            TlsLinesField(
                label: String(localized: "Curve preferences"),
                help: String(localized: "One per line, most preferred first. Leave empty to use Traefik defaults."),
                text: $value.curves,
                choices: TransportTls.curveChoices,
                placeholder: "X25519MLKEM768"
            )
            VStack(alignment: .leading, spacing: Spacing.xs) {
                PqBadge(pqClass: value.pqClass)
                HStack(spacing: Spacing.xs) {
                    Button(String(localized: "Post-quantum (compatible)")) { value = value.pqCompatible() }
                    Button(String(localized: "Post-quantum only")) { confirmStrict = true }
                }
                .buttonStyle(.bordered)
                .font(.footnote)
            }
            .confirmationDialog(String(localized: "Post-quantum only"), isPresented: $confirmStrict, titleVisibility: .visible) {
                Button(String(localized: "Apply"), role: .destructive) { value = value.pqStrict() }
                Button("Cancel", role: .cancel) {}
            } message: {
                Text("Backends without TLS 1.3 and a post-quantum key exchange are refused, so their routes stop working.")
            }
        }
        if value.strict(withCurves: withCurves) {
            Label {
                Text("Backends without TLS 1.3 or a post-quantum key exchange are refused.")
            } icon: {
                Image(systemName: "exclamationmark.triangle")
            }
            .font(.caption)
            .foregroundStyle(Palette.yellow)
        }
    }
}

struct PqBadge: View {
    let pqClass: PqClass

    var body: some View {
        let (label, color): (String, Color) = switch pqClass {
        case .strict: (String(localized: "Post-quantum only"), Palette.green)
        case .preferred: (String(localized: "Post-quantum preferred"), Palette.blue)
        case .classic: (String(localized: "Classic only"), Palette.yellow)
        case .default: (String(localized: "Traefik default"), Palette.muted)
        }
        Text(label)
            .font(.footnote.weight(.semibold))
            .foregroundStyle(color)
            .padding(.horizontal, 12)
            .padding(.vertical, 6)
            .background(color.opacity(0.12), in: RoundedRectangle(cornerRadius: 8))
            .overlay(RoundedRectangle(cornerRadius: 8).stroke(color.opacity(0.3), lineWidth: 1))
    }
}

private struct TlsVersionPicker: View {
    let label: String
    @Binding var selection: String

    var body: some View {
        Picker(label, selection: $selection) {
            Text("Default").tag("")
            ForEach(TransportTls.versions, id: \.self) { version in
                Text(verbatim: TransportTls.label(version)).tag(version)
            }
            if !selection.isEmpty && !TransportTls.versions.contains(selection) {
                Text(verbatim: selection).tag(selection)
            }
        }
    }
}

private struct TlsLinesField: View {
    let label: String
    let help: String
    @Binding var text: String
    let choices: [String]
    let placeholder: String

    var body: some View {
        let present = TransportTls.lines(text)
        let remaining = choices.filter { !present.contains($0) }
        VStack(alignment: .leading, spacing: 2) {
            HStack {
                Text(label).font(.caption).foregroundStyle(Palette.muted)
                Spacer()
                Menu {
                    ForEach(remaining, id: \.self) { choice in
                        Button {
                            text = (present + [choice]).joined(separator: "\n")
                        } label: {
                            Text(verbatim: choice)
                        }
                    }
                } label: {
                    Image(systemName: "plus.circle")
                }
                .disabled(remaining.isEmpty)
                .accessibilityLabel(Text("Add from the list"))
            }
            TextField(placeholder, text: $text, axis: .vertical)
                .font(.callout.monospaced())
                .lineLimit(2...8)
                .textInputAutocapitalization(.never)
                .autocorrectionDisabled()
            Text(help).font(.caption2).foregroundStyle(Palette.muted)
        }
    }
}
