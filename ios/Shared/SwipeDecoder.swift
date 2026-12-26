import Foundation

/// Turns a finger path into words by comparing it with the ideal path through each word's letters.
/// Coordinates are in key-widths, matching `KeyGeometry`.
final class SwipeDecoder {
    struct Match {
        let word: String
        let cost: Float
    }

    typealias Point = (x: Float, y: Float)
    private static let count = 40
    private static let maxCost: Float = 8
    private let lm: LanguageModel
    private var drawn = [Point](repeating: (0, 0), count: 40)
    private var ideal = [Point](repeating: (0, 0), count: 40)

    init(_ lm: LanguageModel) { self.lm = lm }

    func decode(_ path: [Point], extraWords: [String] = []) -> [Match] {
        guard path.count >= 2 else { return [] }
        let length = SwipeDecoder.resample(path, &drawn)
        let starts = near(path[0]), ends = near(path[path.count - 1])
        var best = LanguageModel.TopN(24)
        for s in starts {
            var id = lm.lowerBound([s])
            let end = s == 122 ? lm.size : lm.lowerBound([s + 1])
            while id < end {
                let len = lm.length(id)
                if len > 1 && ends.contains(lm.char(id, len - 1)) && !lm.isBlocked(id) {
                    let c = cost(len, length) { lm.char(id, $0) }
                    // A light prior keeps rare words from crowding out the shortlist.
                    let score = -c + 0.45 * lm.unigram(id)
                    if c < SwipeDecoder.maxCost && best.accepts(score) { best.add(id, score) }
                }
                id += 1
            }
        }
        var out = best.items.map { Match(word: lm.word($0.id), cost: -($0.score - 0.45 * lm.unigram($0.id))) }
        for w in extraWords {
            let l = Array(w.lowercased().utf8)
            guard l.count > 1, l.count < 25, starts.contains(l[0]), ends.contains(l[l.count - 1]),
                  l.allSatisfy({ ($0 >= 97 && $0 <= 122) || $0 == 39 }) else { continue }
            let c = cost(l.count, length) { l[$0] }
            if c < SwipeDecoder.maxCost { out.append(Match(word: w, cost: c)) }
        }
        return out
    }

    private var corners: [Point] = []

    private func cost(_ len: Int, _ length: Float, _ char: (Int) -> UInt8) -> Float {
        corners.removeAll(keepingCapacity: true)
        var prev: UInt8 = 0
        for i in 0..<min(len, 30) {
            let c = char(i)
            if c == 39 || c == prev { continue }
            if c < 97 || c > 122 { return .greatestFiniteMagnitude }
            corners.append(KeyGeometry.points[Int(c) - 97])
            prev = c
        }
        if corners.count < 2 { return .greatestFiniteMagnitude }
        var total: Float = 0
        for i in 1..<corners.count { total += hypotf(corners[i].x - corners[i - 1].x, corners[i].y - corners[i - 1].y) }
        if abs(total - length) > 1.2 + 0.45 * max(total, length) { return .greatestFiniteMagnitude }
        _ = SwipeDecoder.resample(corners, &ideal)
        var sum: Float = 0
        let n = SwipeDecoder.count
        for i in 0..<n {
            let dx = drawn[i].x - ideal[i].x, dy = drawn[i].y - ideal[i].y
            sum += (i == 0 || i == n - 1 ? 2 : 1) * (dx * dx + dy * dy)
        }
        return sum / Float(n + 2) * 5 + 0.12 * abs(total - length)
    }

    private func near(_ p: Point) -> [UInt8] {
        let d = KeyGeometry.points.map { hypotf($0.x - p.x, $0.y - p.y) }
        let reach = max(1.05, (d.min() ?? 0) + 0.1)
        return (0..<26).filter { d[$0] < reach }.map { UInt8($0 + 97) }
    }

    /// Evenly spaces points along the path; returns the path length.
    private static func resample(_ p: [Point], _ out: inout [Point]) -> Float {
        var total: Float = 0
        for i in 1..<p.count { total += hypotf(p[i].x - p[i - 1].x, p[i].y - p[i - 1].y) }
        let step = total / Float(count - 1)
        out[0] = p[0]
        var k = 1
        var walked: Float = 0
        for i in 1..<p.count {
            let a = p[i - 1], b = p[i]
            let seg = hypotf(b.x - a.x, b.y - a.y)
            while k < count - 1 && seg > 0 && walked + seg >= Float(k) * step {
                let f = (Float(k) * step - walked) / seg
                out[k] = (a.x + f * (b.x - a.x), a.y + f * (b.y - a.y))
                k += 1
            }
            walked += seg
        }
        while k < count {
            out[k] = p[p.count - 1]
            k += 1
        }
        return total
    }
}
