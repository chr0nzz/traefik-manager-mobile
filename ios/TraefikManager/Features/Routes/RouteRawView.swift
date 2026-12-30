import SwiftUI

/// Edit a route's YAML directly. Port of `RouteRawScreen`.
struct RouteRawView: View {
    @Environment(AppModel.self) private var app
    @Environment(\.dismiss) private var dismiss
    let routeKey: RouteKey
    /// Called with `true` after a successful save, `false` on cancel.
    var onFinish: (Bool) -> Void

    @State private var content = ""
    @State private var configFile = ""
    @State private var loading = true
    @State private var fingerprints: JSONObject = [:]
    @State private var flow = RawSaveFlow()
    @State private var bound: TMService?
    @State private var loadError: String?

    var body: some View {
        Group {
            if loading {
                ProgressView().frame(maxWidth: .infinity, maxHeight: .infinity)
            } else if let loadError {
                ContentUnavailableView {
                    Label("Could not load the YAML", systemImage: "exclamationmark.triangle")
                } description: {
                    Text(loadError)
                }
            } else {
                VStack(spacing: 0) {
                    if let error = flow.error {
                        Text(error)
                            .font(.footnote)
                            .foregroundStyle(Palette.red)
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .padding(.horizontal, Spacing.lg)
                            .padding(.vertical, Spacing.sm)
                    }
                    YamlEditor(text: $content, editable: !flow.saving)
                        .background(Palette.card)
                }
            }
        }
        .background(Palette.bg)
        .navigationTitle("Raw YAML")
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .principal) {
                VStack(spacing: 0) {
                    Text("Raw YAML").font(.headline)
                    if !configFile.isEmpty {
                        Text(configFile).font(.caption2.monospaced()).foregroundStyle(Palette.muted)
                    }
                }
            }
            ToolbarItem(placement: .cancellationAction) {
                Button("Cancel") { finish(false) }
            }
            ToolbarItem(placement: .confirmationAction) {
                if flow.saving {
                    ProgressView()
                } else {
                    Button("Save", action: save).disabled(loading || loadError != nil)
                }
            }
        }
        .interactiveDismissDisabled(flow.saving)
        .task { await load() }
        .rawSaveQuestion(flow) { question in send { await flow.confirm(question, send: $0) } }
    }

    private func load() async {
        guard bound == nil, let service = app.service else { return }
        bound = service
        do {
            let raw = try await app.routes.raw(routeKey, service: service)
            content = raw.raw
            configFile = raw.configFile
            fingerprints = raw.fingerprints
        } catch {
            loadError = error.localizedDescription
        }
        loading = false
    }

    private func save() {
        guard !content.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else {
            flow.error = String(localized: "The YAML is empty")
            return
        }
        let save = RawRouteSave(content: content, fingerprints: fingerprints)
        send { await flow.start(save, send: $0) }
    }

    private func send(_ attempt: @escaping (RawSaveFlow.Send) async -> Bool) {
        guard let service = bound else { return }
        Task {
            let saved = await attempt {
                try app.stillOn(service)
                try await app.routes.saveRaw(routeKey, save: $0, service: service)
                await app.refreshRoutes(health: false)
            }
            if saved { finish(true) }
        }
    }

    /// Closes itself as well as telling the caller, since the caller may have been rebuilt
    /// (fold or unfold) while this sheet stayed open.
    private func finish(_ saved: Bool) {
        onFinish(saved)
        dismiss()
    }
}

extension View {
    func rawSaveQuestion(_ flow: RawSaveFlow, onConfirm: @escaping (RawSaveQuestion) -> Void) -> some View {
        alert(
            flow.question?.title ?? "",
            isPresented: Binding(get: { flow.question != nil }, set: { _ in }),
            presenting: flow.question
        ) { question in
            Button(question.confirmLabel) { onConfirm(question) }
            Button("Cancel", role: .cancel) { flow.cancel() }
        } message: { question in
            Text(verbatim: question.text)
        }
    }
}
