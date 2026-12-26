import UIKit

/// One key and where it is drawn.
final class Key {
    enum Kind { case text, shift, delete, enter, space, symbols, symbols2, letters, emoji, globe }
    let kind: Kind
    let label: String
    let weight: CGFloat
    let hint: String
    /// Long-press alternatives; the first is the default choice.
    let more: [String]
    var frame = CGRect.zero

    init(_ kind: Kind, _ label: String, _ weight: CGFloat = 1, hint: String = "", more: [String] = []) {
        self.kind = kind
        self.label = label
        self.weight = weight
        self.hint = hint
        self.more = more
    }

    var isLetter: Bool { kind == .text && label.count == 1 && label.first!.isASCII && label.first!.isLetter }
}

enum Page { case letters, symbols, symbols2, numbers }

enum KeyLayouts {
    private static let accents: [Character: String] = [
        "a": "àáâäãåāæ", "c": "ç", "e": "èéêëē", "i": "ìíîïī", "l": "ł", "n": "ñń", "o": "òóôöõōøœ", "s": "ßśš", "u": "ùúûüū", "y": "ÿ", "z": "žź"
    ]
    private static let symbolMore: [Character: String] = [
        "₹": "$€£¥¢", "-": "–—•", "/": "\\", "\"": "“”„«»", "'": "‘’`", "!": "¡", "?": "¿", "&": "§", ".": "…", "0": "°", "%": "‰", "=": "≠≈"
    ]

    private static func letters(_ s: String, hints: String = "") -> [Key] {
        let hints = Array(hints)
        return s.enumerated().map { i, c in
            let hint = i < hints.count ? String(hints[i]) : ""
            return Key(.text, String(c), hint: hint, more: (hint.isEmpty ? [] : [hint]) + (accents[c] ?? "").map(String.init))
        }
    }

    private static func symbols(_ s: String, _ weight: CGFloat = 1) -> [Key] {
        s.map { Key(.text, String($0), weight, more: (symbolMore[$0] ?? "").map(String.init)) }
    }

    private static func bottom(_ first: Key, globe: Bool) -> [Key] {
        var row = [first]
        if globe { row.append(Key(.globe, "Next keyboard", 1.1)) }
        row.append(Key(.emoji, "Emoji", 1.1))
        row.append(Key(.space, "space", globe ? 4 : 5.1))
        row.append(Key(.enter, "return", 2.3))
        return row
    }

    static func rows(_ page: Page, numbers: Bool, globe: Bool) -> [[Key]] {
        let delete = Key(.delete, "Delete", 1.5)
        switch page {
        case .letters:
            var rows: [[Key]] = numbers ? [symbols("1234567890")] : []
            rows.append(letters("qwertyuiop", hints: numbers ? "" : "1234567890"))
            rows.append(letters("asdfghjkl"))
            rows.append([Key(.shift, "Shift", 1.5)] + letters("zxcvbnm") + [delete])
            rows.append(bottom(Key(.symbols, "123", 1.5), globe: globe))
            return rows
        case .symbols:
            return [
                symbols("1234567890"), symbols("-/:;()₹&@\""),
                [Key(.symbols2, "#+=", 1.5)] + symbols(".,?!'", 1.4) + [delete],
                bottom(Key(.letters, "ABC", 1.5), globe: globe)
            ]
        case .symbols2:
            return [
                symbols("[]{}#%^*+="), symbols("_\\|~<>€£$•"),
                [Key(.symbols, "123", 1.5)] + symbols(".,?!'", 1.4) + [delete],
                bottom(Key(.letters, "ABC", 1.5), globe: globe)
            ]
        case .numbers:
            let last = globe ? Key(.globe, "Next keyboard") : Key(.text, ".")
            return [symbols("123"), symbols("456"), symbols("789"), [last, Key(.text, "0"), Key(.delete, "Delete")]]
        }
    }
}
