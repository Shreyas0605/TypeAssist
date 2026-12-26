import Foundation

/// Read-only 4-gram language model, memory-mapped from en.bin (the same data as en.lm in the Android app; Xcode would compile a .lm file as Lex).
///
/// Nothing here is a hand-written prediction: every probability was estimated from real text, see
/// model/README.md. Word ids are alphabetical, so words that share a prefix form one id range.
final class LanguageModel {
    static let start = 0
    static let number = 1
    static let unknown = 2
    static let firstWord = 3

    let size: Int
    private let data: NSData
    private let p: UnsafeRawPointer
    private let triCount: Int
    private let quadCount: Int
    private let s: [Int]

    private enum Section {
        static let strOff = 0, str = 1, flags = 2, uni = 3, uniBo = 4, biIdx = 5, biId = 6, biP = 7
        static let triKey = 8, triBo = 9, triIdx = 10, triId = 11, triP = 12
        static let quadKey = 13, quadKey2 = 14, quadBo = 15, quadIdx = 16, quadId = 17, quadP = 18
    }

    init?(path: String) {
        guard let d = try? NSData(contentsOfFile: path, options: .mappedIfSafe), d.length > 128 else { return nil }
        data = d
        p = d.bytes
        func word(_ i: Int) -> Int { Int(d.bytes.loadUnaligned(fromByteOffset: 4 * i, as: UInt32.self)) }
        guard word(0) == 0x4D4C5452, word(1) == 1 else { return nil }
        size = word(2)
        triCount = word(3)
        quadCount = word(4)
        s = (0..<19).map { word(5 + $0) }
    }

    @inline(__always) private func u8(_ section: Int, _ i: Int) -> Int { Int(p.load(fromByteOffset: s[section] + i, as: UInt8.self)) }
    @inline(__always) private func u16(_ section: Int, _ i: Int) -> Int { Int(p.loadUnaligned(fromByteOffset: s[section] + 2 * i, as: UInt16.self)) }
    @inline(__always) private func u32(_ section: Int, _ i: Int) -> Int { Int(p.loadUnaligned(fromByteOffset: s[section] + 4 * i, as: UInt32.self)) }
    @inline(__always) private func prob(_ section: Int, _ i: Int) -> Float { -Float(u8(section, i)) / 28 }
    @inline(__always) private func backoff(_ section: Int, _ i: Int) -> Float { Float(u8(section, i)) / 64 - 3.2 }

    func length(_ id: Int) -> Int { u32(Section.strOff, id + 1) - u32(Section.strOff, id) }

    /// Lower-cased byte `i` of word `id`.
    @inline(__always) func char(_ id: Int, _ i: Int) -> UInt8 {
        let c = p.load(fromByteOffset: s[Section.str] + u32(Section.strOff, id) + i, as: UInt8.self)
        return c >= 65 && c <= 90 ? c + 32 : c
    }

    /// The word as it should be displayed, e.g. "India", "I'm", "hello".
    func word(_ id: Int) -> String {
        let o = s[Section.str] + u32(Section.strOff, id)
        return String(decoding: UnsafeRawBufferPointer(start: p + o, count: length(id)), as: UTF8.self)
    }

    func isBlocked(_ id: Int) -> Bool { u8(Section.flags, id) & 2 != 0 }
    func unigram(_ id: Int) -> Float { prob(Section.uni, id) }

    private func compare(_ id: Int, _ key: [UInt8]) -> Int {
        let n = length(id)
        for i in 0..<min(n, key.count) {
            let d = Int(char(id, i)) - Int(key[i])
            if d != 0 { return d }
        }
        return n - key.count
    }

    func id(of lower: String) -> Int { id(of: Array(lower.utf8)) }

    func id(of key: [UInt8]) -> Int {
        let i = lowerBound(key)
        return i < size && compare(i, key) == 0 ? i : -1
    }

    /// First id whose word is >= `key`.
    func lowerBound(_ key: [UInt8]) -> Int {
        var lo = LanguageModel.firstWord
        var hi = size
        while lo < hi {
            let mid = (lo + hi) / 2
            if compare(mid, key) < 0 { lo = mid + 1 } else { hi = mid }
        }
        return lo
    }

    /// First id after every word starting with the first `n` characters of word `id`.
    func endOfPrefix(_ id: Int, _ n: Int) -> Int {
        var step = 1
        var lo = id
        while lo + step < size && sharesPrefix(id, lo + step, n) {
            lo += step
            step *= 2
        }
        var hi = min(size, lo + step)
        lo += 1
        while lo < hi {
            let mid = (lo + hi) / 2
            if sharesPrefix(id, mid, n) { lo = mid + 1 } else { hi = mid }
        }
        return lo
    }

    private func sharesPrefix(_ a: Int, _ c: Int, _ n: Int) -> Bool {
        if length(c) < n { return false }
        for i in 0..<n where char(a, i) != char(c, i) { return false }
        return true
    }

    private func search(_ count: Int, _ key: Int, _ at: (Int) -> Int) -> Int {
        var lo = 0
        var hi = count - 1
        while lo <= hi {
            let mid = (lo + hi) / 2
            let k = at(mid)
            if k == key { return mid }
            if k < key { lo = mid + 1 } else { hi = mid - 1 }
        }
        return -1
    }

    /// One n-gram order's followers for a fixed context.
    private struct Followers {
        let ids: Int
        let probs: Int
        let from: Int
        let to: Int
    }

    private func lower(_ f: Followers, _ id: Int) -> Int {
        var lo = f.from
        var hi = f.to
        while lo < hi {
            let mid = (lo + hi) / 2
            if u16(f.ids, mid) < id { lo = mid + 1 } else { hi = mid }
        }
        return lo
    }

    private func find(_ f: Followers, _ id: Int) -> Int {
        let i = lower(f, id)
        return i < f.to && u16(f.ids, i) == id ? i : -1
    }

    /// The model conditioned on up to three previous words (`w3 w2 w1 _`). Pass -1 for missing words.
    final class Context {
        private let lm: LanguageModel
        private var orders: [Followers] = []
        private var penalties: [Float] = []

        init(_ lm: LanguageModel, _ w3: Int, _ w2: Int, _ w1: Int) {
            self.lm = lm
            var penalty: Float = 0
            if w1 >= 0 && w2 >= 0 && w3 >= 0 {
                let q = lm.search(lm.quadCount, w3 << 32 | w2 << 16 | w1) {
                    lm.u32(Section.quadKey, $0) << 16 | lm.u16(Section.quadKey2, $0)
                }
                if q >= 0 {
                    penalties.append(penalty)
                    orders.append(Followers(ids: Section.quadId, probs: Section.quadP, from: lm.u32(Section.quadIdx, q), to: lm.u32(Section.quadIdx, q + 1)))
                    penalty += lm.backoff(Section.quadBo, q)
                }
            }
            if w1 >= 0 && w2 >= 0 {
                let t = lm.search(lm.triCount, w2 << 16 | w1) { lm.u32(Section.triKey, $0) }
                if t >= 0 {
                    penalties.append(penalty)
                    orders.append(Followers(ids: Section.triId, probs: Section.triP, from: lm.u32(Section.triIdx, t), to: lm.u32(Section.triIdx, t + 1)))
                    penalty += lm.backoff(Section.triBo, t)
                }
            }
            if w1 >= 0 {
                penalties.append(penalty)
                orders.append(Followers(ids: Section.biId, probs: Section.biP, from: lm.u32(Section.biIdx, w1), to: lm.u32(Section.biIdx, w1 + 1)))
                penalty += lm.backoff(Section.uniBo, w1)
            }
            penalties.append(penalty)
        }

        /// log10 P(id | context)
        func score(_ id: Int) -> Float {
            for k in orders.indices {
                let i = lm.find(orders[k], id)
                if i >= 0 { return penalties[k] + lm.prob(orders[k].probs, i) }
            }
            return penalties[orders.count] + lm.unigram(id)
        }

        /// Best `n` words with ids in `lo..<hi`: words sharing a prefix, or any word at all.
        func top(_ n: Int, _ lo: Int, _ hi: Int) -> [Scored] {
            var best = TopN(n)
            for k in orders.indices {
                let f = orders[k]
                var i = lm.lower(f, lo)
                while i < f.to {
                    let id = lm.u16(f.ids, i)
                    if id >= hi { break }
                    let v = penalties[k] + lm.prob(f.probs, i)
                    if best.accepts(v) && !lm.isBlocked(id) && !seenAbove(id, k) { best.add(id, v) }
                    i += 1
                }
            }
            let pen = penalties[orders.count]
            var id = lo
            while id < hi {
                let v = pen + lm.unigram(id)
                if best.accepts(v) && !lm.isBlocked(id) && !seenAbove(id, orders.count) { best.add(id, v) }
                id += 1
            }
            return best.items
        }

        private func seenAbove(_ id: Int, _ order: Int) -> Bool {
            for k in 0..<order where lm.find(orders[k], id) >= 0 { return true }
            return false
        }
    }

    struct Scored {
        let id: Int
        let score: Float
    }

    /// Keeps the best `n` entries, best first.
    struct TopN {
        private let n: Int
        private(set) var items: [Scored] = []

        init(_ n: Int) {
            self.n = n
            items.reserveCapacity(n + 1)
        }

        func accepts(_ v: Float) -> Bool { items.count < n || v > items[items.count - 1].score }

        mutating func add(_ id: Int, _ v: Float) {
            if items.count == n { items.removeLast() }
            var i = items.count
            while i > 0 && items[i - 1].score < v { i -= 1 }
            items.insert(Scored(id: id, score: v), at: i)
        }
    }
}
