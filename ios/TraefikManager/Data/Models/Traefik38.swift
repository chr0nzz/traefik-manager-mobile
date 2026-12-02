import Foundation

/// Which servers take the Traefik 3.8 options. Port of `Traefik38`.
enum Traefik38 {
    static func traefik(_ version: String?) -> Bool { atLeast(version, 3, 8) }

    static func supported(traefik version: String?, manager: String?) -> Bool {
        traefik(version) && atLeast(manager, 1, 16)
    }

    private static func atLeast(_ version: String?, _ major: Int, _ minor: Int) -> Bool {
        guard let match = (version ?? "").firstMatch(of: /(\d+)\.(\d+)\.(\d+)/),
              let foundMajor = Int(match.1), let foundMinor = Int(match.2) else { return false }
        return foundMajor > major || (foundMajor == major && foundMinor >= minor)
    }
}

extension TMService {
    func traefik38() async -> Bool {
        Traefik38.traefik(try? await traefikVersion().version)
    }

    func supports38() async -> Bool {
        let host = scoped(to: nil)
        async let running = try? traefikVersion().version
        async let manager = try? host.managerVersion().version
        return Traefik38.supported(traefik: await running, manager: await manager)
    }
}

/// The Traefik 3.8 part of the route form. Port of `Route38Form`.
struct Route38Form: Hashable {
    var routerRead = ""
    var routerWrite = ""
    var backendRead = ""
    var backendWrite = ""
    var certNames = ""
    var routerShown = false
    var backendShown = false

    static func from(_ route: Route?, supported: Bool) -> Route38Form {
        var form = Route38Form()
        form.routerRead = route?.routerReadTimeout ?? ""
        form.routerWrite = route?.routerWriteTimeout ?? ""
        form.backendRead = route?.backendReadTimeout ?? ""
        form.backendWrite = route?.backendWriteTimeout ?? ""
        form.certNames = (route?.peerCertSans ?? []).joined(separator: "\n")
        form.routerShown = supported || !form.routerRead.isEmpty || !form.routerWrite.isEmpty
        form.backendShown = supported || !form.backendRead.isEmpty || !form.backendWrite.isEmpty || !form.certNames.isEmpty
        return form
    }
}
