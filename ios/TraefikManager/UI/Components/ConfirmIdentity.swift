import SwiftUI

private struct ConfirmIdentityModifier: ViewModifier {
    @Binding var prompt: ConfirmPrompt?
    let onConfirm: (String, String) -> Void
    let onCancel: () -> Void

    @State private var password = ""
    @State private var code = ""

    func body(content: Content) -> some View {
        content.alert(
            String(localized: "Confirm it is you"),
            isPresented: Binding(get: { prompt != nil }, set: { if !$0 { prompt = nil } }),
            presenting: prompt
        ) { shown in
            SecureField(String(localized: "Password"), text: $password)
                .textContentType(.password)
            if shown.otp {
                TextField(String(localized: "Two-factor code"), text: $code)
                    .keyboardType(.numberPad)
                    .textContentType(.oneTimeCode)
            }
            Button(String(localized: "Confirm")) {
                let typed = (password, code)
                password = ""
                code = ""
                onConfirm(typed.0, typed.1)
            }
            .disabled(password.isEmpty || (shown.otp && code.isBlank))
            Button(String(localized: "Cancel"), role: .cancel) {
                password = ""
                code = ""
                onCancel()
            }
        } message: { shown in
            let ask = shown.otp
                ? String(localized: "Enter your password and two-factor code to confirm this action.")
                : String(localized: "Enter your password to confirm this action.")
            Text(shown.error.map { "\($0)\n\n\(ask)" } ?? ask)
        }
    }
}

extension View {
    func confirmIdentity(_ prompt: Binding<ConfirmPrompt?>, onConfirm: @escaping (String, String) -> Void, onCancel: @escaping () -> Void) -> some View {
        modifier(ConfirmIdentityModifier(prompt: prompt, onConfirm: onConfirm, onCancel: onCancel))
    }
}
