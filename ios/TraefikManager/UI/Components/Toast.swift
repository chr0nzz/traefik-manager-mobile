import SwiftUI

/// Brief bottom message, the iOS stand-in for Android's snackbar.
struct ToastModifier: ViewModifier {
    @Binding var message: String?
    var leaving = false
    @State private var onScreen = true

    func body(content: Content) -> some View {
        content.overlay(alignment: .bottom) {
            if let message, onScreen, !leaving {
                Text(message)
                    .font(.subheadline.weight(.medium))
                    .foregroundStyle(.white)
                    .padding(.horizontal, Spacing.lg)
                    .padding(.vertical, Spacing.md)
                    .background(.black.opacity(0.82), in: Capsule())
                    .padding(.bottom, Spacing.xl)
                    .padding(.horizontal, Spacing.lg)
                    .transition(.move(edge: .bottom).combined(with: .opacity))
                    .accessibilityAddTraits(.updatesFrequently)
                    .task(id: message) {
                        UIAccessibility.post(notification: .announcement, argument: message)
                        guard (try? await Task.sleep(for: .seconds(2.5))) != nil else { return }
                        withAnimation { self.message = nil }
                    }
            }
        }
        .animation(.spring(duration: 0.3), value: message)
        .onAppear { onScreen = true }
        .onDisappear { onScreen = false }
    }
}

extension View {
    func toast(_ message: Binding<String?>, leaving: Bool = false) -> some View {
        modifier(ToastModifier(message: message, leaving: leaving))
    }
}
