import SwiftUI

/// One middleware: facts, YAML and actions. Port of `MiddlewareDetailPane`.
struct MiddlewareDetailView: View {
    @Environment(AppModel.self) private var app
    @Environment(\.dismiss) private var dismiss
    let key: MiddlewareKey
    let usage: [String: Int]
    var externalUsers: [String: [String]] = [:]
    @Binding var message: String?

    @State private var alone: Bool?
    @State private var editing = false
    @State private var confirmDelete = false
    @State private var leaving = false
    @State private var said: String?
    @State private var followed: MiddlewareKey?
    @State private var blocked: (message: String, routers: [String], external: [String])?

    private var shownKey: MiddlewareKey { followed ?? key }
    private var middleware: MiddlewareDef? { shown(app.routes.snapshot?.middlewares) }
    private var liveMiddleware: MiddlewareDef? { shown(app.routes.liveMiddlewares) }

    private func shown(_ all: [MiddlewareDef]?) -> MiddlewareDef? {
        guard let all else { return nil }
        if let chosen = all.chosen(shownKey) { return chosen }
        let named = all.filter { $0.name == shownKey.name }
        return alone == true && named.count == 1 ? named[0] : nil
    }

    var body: some View {
        detail.onChange(of: app.generation) {
            confirmDelete = false
            editing = false
            blocked = nil
        }
        .toast($message, hidden: leaving || message != said)
    }

    @ViewBuilder
    private var detail: some View {
        if let middleware {
            content(liveMiddleware ?? middleware)
                .onAppear { if alone == nil { alone = app.routes.snapshot?.middlewares.filter { $0.name == key.name }.count == 1 } }
        } else {
            ContentUnavailableView(
                "Select a middleware",
                systemImage: "hand.tap",
                description: Text("Pick one from the list to see its configuration.")
            )
        }
    }

    private func saved(_ item: SavedItem) {
        say(String(localized: "\(item.name) saved", locale: NumberFormat.locale))
        guard app.routes.error == nil else { return }
        let all = app.routes.snapshot?.middlewares ?? []
        if let found = item.middleware(in: all) {
            followed = found.key
            alone = all.count { $0.name == found.name } == 1
        } else {
            leaving = true
            dismiss()
        }
    }

    private func say(_ text: String) {
        said = text
        message = text
    }

    private func content(_ middleware: MiddlewareDef) -> some View {
        let usage = usage[middleware.key.used] ?? 0
        let externalUsers = externalUsers[middleware.key.used] ?? []
        return ScrollView {
            VStack(alignment: .leading, spacing: Spacing.md) {
                HStack(spacing: Spacing.sm) {
                    Image(systemName: MiddlewareTemplates.icon(for: middleware.kind))
                        .foregroundStyle(Palette.purple)
                    Text(middleware.name).font(.title2.weight(.semibold)).lineLimit(2)
                }
                DetailSection(title: String(localized: "Middleware"), systemImage: "info.circle", tint: Palette.purple) {
                    DetailRow(label: String(localized: "Name"), value: middleware.name, mono: true)
                    DetailRow(label: String(localized: "Protocol"), value: middleware.proto.rawValue.uppercased())
                    DetailRow(label: String(localized: "Kind"), value: middleware.kind, mono: true)
                    if !middleware.configFile.isEmpty {
                        DetailRow(label: String(localized: "Config file"), value: middleware.configFile, mono: true)
                    }
                    DetailRow(
                        label: String(localized: "Usage"),
                        value: usage == 0 ? String(localized: "unused") : String(localized: "used by \(usage) routes", locale: NumberFormat.locale),
                        last: externalUsers.isEmpty
                    )
                    if !externalUsers.isEmpty {
                        DetailRow(
                            label: String(localized: "Other providers"),
                            value: externalUsers.joined(separator: "\n"),
                            mono: true,
                            last: true
                        )
                    }
                }
                VStack(alignment: .leading, spacing: Spacing.sm) {
                    SectionLabel(text: String(localized: "Configuration"))
                    if let liveMiddleware {
                        Text(YamlHighlighter.attributed(liveMiddleware.yaml.trimmingCharacters(in: .newlines)))
                            .textSelection(.enabled)
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .padding(Spacing.md)
                            .background(Palette.card, in: RoundedRectangle(cornerRadius: Radius.md))
                            .overlay(RoundedRectangle(cornerRadius: Radius.md).strokeBorder(Palette.border))
                    } else if let error = app.routes.error, !app.routes.loading {
                        Text(error)
                            .font(.footnote)
                            .foregroundStyle(.secondary)
                            .frame(maxWidth: .infinity, alignment: .leading)
                    } else {
                        ProgressView().frame(maxWidth: .infinity)
                    }
                }
            }
            .padding(Spacing.lg)
            .frame(maxWidth: 820)
            .frame(maxWidth: .infinity)
        }
        .background(Palette.bg)
        .navigationTitle(middleware.name)
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .primaryAction) {
                Menu {
                    Button { editing = true } label: { Label("Edit middleware", systemImage: "pencil") }
                        .disabled(liveMiddleware == nil)
                    Button {
                        UIPasteboard.general.string = middleware.yaml
                        say(String(localized: "Copied"))
                    } label: {
                        Label("Copy YAML", systemImage: "doc.on.doc")
                    }
                    .disabled(liveMiddleware == nil)
                    Divider()
                    Button(role: .destructive) { confirmDelete = true } label: { Label("Delete middleware", systemImage: "trash") }
                } label: {
                    Image(systemName: "ellipsis.circle")
                }
                .accessibilityLabel("Actions")
            }
        }
        .shellSheet(isPresented: $editing) {
            NavigationStack {
                MiddlewareFormView(key: middleware.key) { saved($0) }
            }
        }
        .confirmationDialog(String(localized: "Delete \(middleware.name)?", locale: NumberFormat.locale), isPresented: $confirmDelete, titleVisibility: .visible) {
            Button("Delete", role: .destructive) { delete(middleware, force: false) }
        } message: {
            Text(verbatim: middleware.place + "\n\n" + String(localized: "Any route still referencing it will stop working."))
        }
        .alert("Still in use", isPresented: Binding(get: { blocked != nil }, set: { if !$0 { blocked = nil } })) {
            Button("Delete anyway", role: .destructive) { delete(middleware, force: true) }
            Button("Keep it", role: .cancel) {}
        } message: {
            if let blocked {
                Text(Self.blockedText(blocked.message, routers: blocked.routers, external: blocked.external))
            }
        }
    }

    private func delete(_ middleware: MiddlewareDef, force: Bool) {
        guard let service = app.service else { return }
        Task {
            do {
                let result = try await app.routes.delete(middleware, force: force, service: service)
                guard result.worked else {
                    say(result.message ?? result.error ?? String(localized: "Could not delete the middleware"))
                    return
                }
                leaving = true
                say(String(localized: "\(middleware.name) deleted", locale: NumberFormat.locale))
                dismiss()
                app.routes.noteExternalChange()
                await app.refreshRoutes()
            } catch let APIError.inUse(text, routers, _, external) {
                guard AppModel.same(service, app.service) else { return }
                blocked = (text ?? String(localized: "Could not delete the middleware"), routers, external.filter { routers.contains($0) })
            } catch {
                say(error.localizedDescription)
            }
        }
    }

    static func blockedText(_ message: String, routers: [String], external: [String]) -> String {
        guard !external.isEmpty else {
            return routers.isEmpty
                ? message
                : message + "\n" + String(localized: "Deleting it removes it from \(routers.joined(separator: ", ")).", locale: NumberFormat.locale)
        }
        var lines = [message]
        let fileCount = routers.count - external.count
        if fileCount > 0 {
            lines.append(String(localized: "Traefik Manager removes it from \(fileCount) routes in your config files.", locale: NumberFormat.locale))
        }
        lines.append(String(localized: "Traefik Manager cannot edit \(external.joined(separator: ", ")), because another provider such as Docker labels defines it. It stops working until you remove the middleware there.", locale: NumberFormat.locale))
        return lines.joined(separator: "\n")
    }
}
