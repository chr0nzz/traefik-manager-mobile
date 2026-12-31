import SwiftUI

struct FormRefusal: ViewModifier {
    static let row = "form-refusal"

    let error: String?
    let refusals: Int

    func body(content: Content) -> some View {
        ScrollViewReader { proxy in
            content.onChange(of: refusals) {
                Task {
                    try? await Task.sleep(for: .milliseconds(100))
                    guard let error else { return }
                    withAnimation { proxy.scrollTo(Self.row, anchor: .top) }
                    var spoken = AttributedString(error)
                    spoken.accessibilitySpeechAnnouncementPriority = .high
                    AccessibilityNotification.Announcement(spoken).post()
                }
            }
        }
    }
}

extension View {
    func showsRefusal(_ error: String?, refusals: Int) -> some View {
        modifier(FormRefusal(error: error, refusals: refusals))
    }
}
