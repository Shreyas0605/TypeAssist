import Foundation

/// Where each letter sits, in key-widths. Used to judge which typos are likely and to read swipes.
enum KeyGeometry {
    static let rowHeight: Float = 1.35
    private static let rows = ["qwertyuiop", "asdfghjkl", "zxcvbnm"]
    private static let indent: [Float] = [0, 0.5, 1.5]

    static let points: [(x: Float, y: Float)] = {
        var out = [(x: Float, y: Float)](repeating: (0, 0), count: 26)
        for (r, row) in rows.enumerated() {
            for (c, ch) in row.utf8.enumerated() {
                out[Int(ch) - 97] = (Float(c) + indent[r] + 0.5, (Float(r) + 0.5) * rowHeight)
            }
        }
        return out
    }()

    private static let cost: [Float] = {
        let vowels = Set("aeiouy".utf8.map { Int($0) - 97 })
        var out = [Float](repeating: 0, count: 26 * 26)
        for a in 0..<26 {
            for b in 0..<26 where a != b {
                let d = hypotf(points[a].x - points[b].x, points[a].y - points[b].y)
                let v: Float
                if d <= 1.1 { v = 0.85 } else if d <= 1.7 { v = 1.05 } else if vowels.contains(a) && vowels.contains(b) { v = 0.9 } else { v = 2 }
                out[a * 26 + b] = v
            }
        }
        return out
    }()

    static func substitution(_ a: UInt8, _ b: UInt8) -> Float {
        if a == b { return 0 }
        let i = Int(a) - 97
        let j = Int(b) - 97
        return i >= 0 && i < 26 && j >= 0 && j < 26 ? cost[i * 26 + j] : 2
    }

    static func adjacent(_ a: UInt8, _ b: UInt8) -> Bool {
        let c = substitution(a, b)
        return c >= 0.01 && c <= 1.06
    }
}
