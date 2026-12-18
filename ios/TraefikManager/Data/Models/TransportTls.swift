import Foundation

struct TransportTlsGate: Hashable, Sendable {
    var versions = false
    var curves = false
    var sans = false
    var tcp = false
}

enum PqClass: Sendable { case `default`, classic, preferred, strict }

struct PqCardCache: Codable, Sendable {
    var tls = 0
    var pq = 0
    var lines = 0
    var steps: [Int] = []
    var picked = 0
}

struct PqShare: Equatable, Sendable {
    var tls = 0
    var pq = 0
    var classic: Int { tls - pq }
    var percent: Int? { tls > 0 ? Int((Double(pq) * 100 / Double(tls)).rounded()) : nil }
}

struct TransportTlsForm: Hashable, Sendable {
    var minVersion = ""
    var maxVersion = ""
    var cipherSuites = ""
    var curves = ""

    var pqClass: PqClass { TransportTls.pqClass(curves) }

    func pqCompatible() -> TransportTlsForm {
        var out = self
        out.curves = ""
        return out
    }

    func pqStrict() -> TransportTlsForm {
        var out = self
        out.minVersion = "VersionTLS13"
        if !maxVersion.isEmpty && maxVersion != "VersionTLS13" { out.maxVersion = "" }
        out.curves = TransportTls.pqHybrids.joined(separator: "\n")
        return out
    }

    func strict(withCurves: Bool) -> Bool {
        if minVersion == "VersionTLS13" { return true }
        if !withCurves { return false }
        let list = TransportTls.lines(curves)
        return !list.isEmpty && list.allSatisfy { TransportTls.postQuantumCurves.contains($0) }
    }

    func problem(withCurves: Bool, needsMax: Bool) -> String? {
        let min = minVersion.trimmed
        let max = maxVersion.trimmed
        if !min.isEmpty && !TransportTls.versions.contains(min) {
            return TransportTls.unknown("minVersion", min)
        }
        if !max.isEmpty && !TransportTls.versions.contains(max) {
            return TransportTls.unknown("maxVersion", max)
        }
        if let bad = TransportTls.lines(cipherSuites).first(where: { !TransportTls.cipherSuites.contains($0) }) {
            return TransportTls.unknown("cipherSuites", bad)
        }
        if withCurves, let bad = TransportTls.lines(curves).first(where: { !TransportTls.curves.contains($0) }) {
            return TransportTls.unknown("curvePreferences", bad)
        }
        if let low = TransportTls.versions.firstIndex(of: min), let high = TransportTls.versions.firstIndex(of: max), low > high {
            return String(localized: "The minimum TLS version must not be above the maximum TLS version")
        }
        if needsMax && !min.isEmpty && max.isEmpty {
            return String(localized: "On this Traefik version, set a maximum TLS version too")
        }
        return nil
    }

    func fields(prefix: String, withCurves: Bool) -> [(String, String)] {
        var out: [(String, String)] = [
            ("\(prefix)MinVersion", minVersion.trimmed),
            ("\(prefix)MaxVersion", maxVersion.trimmed),
            ("\(prefix)CipherSuites", TransportTls.lines(cipherSuites).joined(separator: "\n")),
        ]
        if withCurves {
            out.append(("\(prefix)CurvePreferences", TransportTls.lines(curves).joined(separator: "\n")))
        }
        return out
    }

    func json(prefix: String) -> JSONObject {
        [
            "\(prefix)_min_version": .string(minVersion.trimmed),
            "\(prefix)_max_version": .string(maxVersion.trimmed),
            "\(prefix)_cipher_suites": .array(TransportTls.lines(cipherSuites).map { JSONValue.string($0) }),
            "\(prefix)_curve_preferences": .array(TransportTls.lines(curves).map { JSONValue.string($0) }),
        ]
    }

    static func from(min: String?, max: String?, ciphers: [String], curves: [String]) -> TransportTlsForm {
        TransportTlsForm(
            minVersion: min ?? "",
            maxVersion: max ?? "",
            cipherSuites: ciphers.joined(separator: "\n"),
            curves: curves.joined(separator: "\n")
        )
    }

    static func read(_ block: JSONObject?) -> TransportTlsForm {
        var form = TransportTlsForm()
        if case let .string(value)? = block?["minVersion"] { form.minVersion = value }
        if case let .string(value)? = block?["maxVersion"] { form.maxVersion = value }
        if case let .array(items)? = block?["cipherSuites"] {
            form.cipherSuites = items.compactMap { item -> String? in
                if case let .string(value) = item { return value }
                return nil
            }.joined(separator: "\n")
        }
        if case let .array(items)? = block?["curvePreferences"] {
            form.curves = items.compactMap { item -> String? in
                if case let .string(value) = item { return value }
                return nil
            }.joined(separator: "\n")
        }
        return form
    }
}

enum TransportTls {
    static let versions = ["VersionTLS10", "VersionTLS11", "VersionTLS12", "VersionTLS13"]

    static let cipherSuites = [
        "TLS_RSA_WITH_RC4_128_SHA",
        "TLS_RSA_WITH_3DES_EDE_CBC_SHA",
        "TLS_RSA_WITH_AES_128_CBC_SHA",
        "TLS_RSA_WITH_AES_256_CBC_SHA",
        "TLS_RSA_WITH_AES_128_CBC_SHA256",
        "TLS_RSA_WITH_AES_128_GCM_SHA256",
        "TLS_RSA_WITH_AES_256_GCM_SHA384",
        "TLS_ECDHE_ECDSA_WITH_RC4_128_SHA",
        "TLS_ECDHE_ECDSA_WITH_AES_128_CBC_SHA",
        "TLS_ECDHE_ECDSA_WITH_AES_256_CBC_SHA",
        "TLS_ECDHE_RSA_WITH_RC4_128_SHA",
        "TLS_ECDHE_RSA_WITH_3DES_EDE_CBC_SHA",
        "TLS_ECDHE_RSA_WITH_AES_128_CBC_SHA",
        "TLS_ECDHE_RSA_WITH_AES_256_CBC_SHA",
        "TLS_ECDHE_ECDSA_WITH_AES_128_CBC_SHA256",
        "TLS_ECDHE_RSA_WITH_AES_128_CBC_SHA256",
        "TLS_ECDHE_RSA_WITH_AES_128_GCM_SHA256",
        "TLS_ECDHE_ECDSA_WITH_AES_128_GCM_SHA256",
        "TLS_ECDHE_RSA_WITH_AES_256_GCM_SHA384",
        "TLS_ECDHE_ECDSA_WITH_AES_256_GCM_SHA384",
        "TLS_ECDHE_RSA_WITH_CHACHA20_POLY1305",
        "TLS_ECDHE_RSA_WITH_CHACHA20_POLY1305_SHA256",
        "TLS_ECDHE_ECDSA_WITH_CHACHA20_POLY1305",
        "TLS_ECDHE_ECDSA_WITH_CHACHA20_POLY1305_SHA256",
        "TLS_AES_128_GCM_SHA256",
        "TLS_AES_256_GCM_SHA384",
        "TLS_CHACHA20_POLY1305_SHA256",
        "TLS_FALLBACK_SCSV",
    ]

    static let pqHybrids = ["X25519MLKEM768", "SecP256r1MLKEM768", "SecP384r1MLKEM1024"]

    static func isPqCurve(_ curve: String) -> Bool { curve.localizedCaseInsensitiveContains("mlkem") }

    static func pqClass(_ curves: String) -> PqClass {
        let list = lines(curves)
        if list.isEmpty { return .default }
        let pq = list.filter { postQuantumCurves.contains($0) }.count
        if pq == list.count { return .strict }
        return pq > 0 ? .preferred : .classic
    }

    static func pqShare(_ curves: [String]) -> PqShare {
        let tls = curves.filter { !$0.isEmpty }
        return PqShare(tls: tls.count, pq: tls.filter(isPqCurve).count)
    }

    static let postQuantumCurves = [
        "X25519MLKEM768", "x25519mlkem768",
        "SecP256r1MLKEM768", "secp256r1mlkem768",
        "SecP384r1MLKEM1024", "secp384r1mlkem1024",
        "MLKEM1024", "mlkem1024",
    ]

    static let curves = [
        "X25519", "x25519",
        "CurveP256", "secp256r1",
        "CurveP384", "secp384r1",
        "CurveP521", "secp521r1",
    ] + postQuantumCurves

    static let curveChoices = [
        "X25519MLKEM768", "SecP256r1MLKEM768", "SecP384r1MLKEM1024", "MLKEM1024",
        "X25519", "CurveP256", "CurveP384", "CurveP521",
    ]

    static func gate(traefik: String?, manager: String?) -> TransportTlsGate {
        let managed = atLeast(manager, 1, 16, 3)
        let backport = atLeast(traefik, 3, 7, 22) && !atLeast(traefik, 3, 8, 0)
        return TransportTlsGate(
            versions: managed && atLeast(traefik, 3, 7, 0),
            curves: managed && (atLeast(traefik, 3, 8, 2) || backport),
            sans: atLeast(traefik, 3, 8, 0),
            tcp: TcpTransport.supported(manager)
        )
    }

    static func lines(_ text: String) -> [String] {
        var out: [String] = []
        for item in text.split(whereSeparator: { $0.isWhitespace || $0 == "," }) {
            let value = String(item)
            if !value.isEmpty && !out.contains(value) { out.append(value) }
        }
        return out
    }

    static func label(_ version: String) -> String {
        switch version {
        case "VersionTLS10": "TLS 1.0"
        case "VersionTLS11": "TLS 1.1"
        case "VersionTLS12": "TLS 1.2"
        case "VersionTLS13": "TLS 1.3"
        default: version
        }
    }

    static func unknown(_ field: String, _ value: String) -> String {
        let shown = String(value.prefix(80))
        return String(localized: "Unknown value for \(field): \(shown)")
    }

    private static func atLeast(_ version: String?, _ major: Int, _ minor: Int, _ patch: Int) -> Bool {
        guard let match = (version ?? "").firstMatch(of: /(\d+)\.(\d+)\.(\d+)/),
              let foundMajor = Int(match.1), let foundMinor = Int(match.2), let foundPatch = Int(match.3) else { return false }
        if foundMajor != major { return foundMajor > major }
        if foundMinor != minor { return foundMinor > minor }
        return foundPatch >= patch
    }
}

extension TMService {
    func transportTlsGate() async -> TransportTlsGate {
        let host = scoped(to: nil)
        async let running = try? traefikVersion().version
        async let manager = try? host.managerVersion().version
        return TransportTls.gate(traefik: await running, manager: await manager)
    }
}
