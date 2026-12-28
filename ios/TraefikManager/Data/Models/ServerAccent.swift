import Foundation

struct ServerAccent: Codable, Hashable, Sendable {
    var dark: String
    var light: String

    init?(dark: String, light: String) {
        guard Self.isHex(dark), Self.isHex(light) else { return nil }
        self.dark = dark
        self.light = light
    }

    init?(_ value: JSONValue?) {
        guard case let .object(fields)? = value,
              case let .string(dark)? = fields["dark"], case let .string(light)? = fields["light"] else { return nil }
        self.init(dark: dark, light: light)
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        guard let valid = ServerAccent(dark: try c.decode(String.self, forKey: .dark), light: try c.decode(String.self, forKey: .light)) else {
            throw DecodingError.dataCorrupted(.init(codingPath: decoder.codingPath, debugDescription: "not a colour"))
        }
        self = valid
    }

    private static func isHex(_ text: String) -> Bool {
        let bytes = Array(text.utf8)
        guard bytes.count == 7, bytes[0] == UInt8(ascii: "#") else { return false }
        return bytes.dropFirst().allSatisfy { byte in
            (48...57).contains(byte) || (65...70).contains(byte) || (97...102).contains(byte)
        }
    }
}

enum AccentShade {
    private static let readable = 4.5
    private static let steps = 50
    private static let tint = 0.14

    static func parse(_ hex: String) -> UInt32 { UInt32(hex.dropFirst(), radix: 16) ?? 0 }

    static func readable(_ accent: UInt32, bg: UInt32, card: UInt32, dark: Bool) -> UInt32 {
        let towards: UInt32 = dark ? 0xFFFFFF : 0x000000
        for step in 0...steps {
            let shade = mix(accent, towards, Double(step) / Double(steps))
            if worst(shade, bg: bg, card: card) >= readable { return shade }
        }
        return towards
    }

    static func worst(_ color: UInt32, bg: UInt32, card: UInt32) -> Double {
        min(ratio(color, bg), ratio(color, card), ratio(color, mix(card, color, tint)))
    }

    static func mix(_ from: UInt32, _ to: UInt32, _ part: Double) -> UInt32 {
        zip(channels(from), channels(to)).reduce(0) { sum, pair in
            let (a, b) = (Double(pair.0), Double(pair.1))
            return sum << 8 | UInt32((a + (b - a) * part + 0.5).rounded(.down))
        }
    }

    static func ratio(_ a: UInt32, _ b: UInt32) -> Double {
        let (x, y) = (light(a), light(b))
        return (max(x, y) + 0.05) / (min(x, y) + 0.05)
    }

    private static func channels(_ color: UInt32) -> [UInt32] { [16, 8, 0].map { color >> $0 & 0xFF } }

    private static func light(_ color: UInt32) -> Double {
        let parts = channels(color).map { channel -> Double in
            let v = Double(channel) / 255
            return v <= 0.04045 ? v / 12.92 : pow((v + 0.055) / 1.055, 2.4)
        }
        return parts[0] * 0.2126 + parts[1] * 0.7152 + parts[2] * 0.0722
    }
}
