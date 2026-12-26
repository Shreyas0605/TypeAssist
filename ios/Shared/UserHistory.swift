import Foundation

/// What this person actually types: words, and which words follow which. It lives only on the phone,
/// and lets predictions adapt to names, slang and mixed-language words the base model never saw.
final class UserHistory {
    private struct Entry {
        var display: String
        var count: Float
    }

    private static let known: Float = 2
    private var words: [String: Entry] = [:]
    private var followers: [String: [String: Float]] = [:]
    private var blocked: Set<String> = []
    private var total: Float = 0
    private var pairs = 0
    private let file: URL?
    private var dirty = false

    init(file: URL?) {
        self.file = file
        load()
    }

    /// A word counts as "known" once it has been typed twice, so one-off typos are not learned.
    func knows(_ lower: String) -> Bool { (words[lower]?.count ?? 0) >= UserHistory.known }
    func isBlocked(_ lower: String) -> Bool { blocked.contains(lower) }
    func display(_ lower: String) -> String? { words[lower]?.display }

    func learn(_ prev2: String?, _ prev1: String?, _ word: String, weight: Float = 1) {
        let key = word.lowercased()
        if key.isEmpty || key.count > 32 { return }
        blocked.remove(key)
        if var e = words[key] {
            e.count += weight
            // Sentence capitals must not turn "hello" into "Hello" for ever.
            if word == key || e.display != key { e.display = word }
            words[key] = e
        } else {
            words[key] = Entry(display: word, count: weight)
        }
        total += weight
        if let prev1 = prev1 {
            follow(prev1, key, weight)
            if let prev2 = prev2 { follow(prev2 + " " + prev1, key, weight) }
        }
        dirty = true
        if words.count > 8000 || pairs > 40000 { prune() }
    }

    private func follow(_ context: String, _ word: String, _ weight: Float) {
        if followers[context]?[word] == nil { pairs += 1 }
        followers[context, default: [:]][word, default: 0] += weight
    }

    /// Removes a word completely and stops suggesting it.
    func forget(_ word: String) {
        let key = word.lowercased()
        if let e = words.removeValue(forKey: key) { total -= e.count }
        for c in Array(followers.keys) where followers[c]?.removeValue(forKey: key) != nil { pairs -= 1 }
        blocked.insert(key)
        dirty = true
    }

    func clear() {
        words = [:]
        followers = [:]
        blocked = []
        total = 0
        pairs = 0
        dirty = false
        if let file = file { try? FileManager.default.removeItem(at: file) }
    }

    private func sum(_ context: String) -> Float { followers[context]?.values.reduce(0, +) ?? 0 }

    /// Confidence in the personal model for this context, 0...0.65.
    func weight(_ prev2: String?, _ prev1: String?) -> Float {
        var n: Float = 0
        if let prev1 = prev1 {
            n += sum(prev1)
            if let prev2 = prev2 { n += 2 * sum(prev2 + " " + prev1) }
        }
        return max(0.65 * n / (n + 5), 0.12 * min(1, total / 400))
    }

    /// P(word | context) under the personal model.
    func probability(_ prev2: String?, _ prev1: String?, _ lower: String) -> Float {
        let uni = (words[lower]?.count ?? 0) / (total + 50)
        guard let prev1 = prev1 else { return uni }
        let bi = share(prev1, lower)
        let tri = prev2.map { share($0 + " " + prev1, lower) } ?? -1
        if tri >= 0 { return 0.6 * tri + 0.3 * max(bi, 0) + 0.1 * uni }
        if bi >= 0 { return 0.75 * bi + 0.25 * uni }
        return uni
    }

    private func share(_ context: String, _ lower: String) -> Float {
        guard let m = followers[context] else { return -1 }
        return (m[lower] ?? 0) / m.values.reduce(0, +)
    }

    /// Words the personal model can offer here, optionally limited to a prefix.
    func candidates(_ prev2: String?, _ prev1: String?, _ prefix: String, _ limit: Int) -> [String] {
        var out: [String] = []
        func take(_ m: [String: Float]?) {
            guard let m = m else { return }
            let hits = m.filter { $0.key.hasPrefix(prefix) && $0.key != prefix }.sorted { $0.value > $1.value }
            for h in hits.prefix(limit) where !out.contains(h.key) { out.append(h.key) }
        }
        if let prev1 = prev1 {
            if let prev2 = prev2 { take(followers[prev2 + " " + prev1]) }
            take(followers[prev1])
        }
        if !prefix.isEmpty {
            let hits = words.filter { $0.value.count >= UserHistory.known && $0.key.hasPrefix(prefix) && $0.key != prefix }
                .sorted { $0.value.count > $1.value.count }
            for h in hits.prefix(limit) where !out.contains(h.key) { out.append(h.key) }
        }
        return out.filter { !blocked.contains($0) && knows($0) }
    }

    /// Known personal words within one letter of `length`; used as correction targets.
    func knownWords(length: Int) -> [String] {
        words.filter { $0.value.count >= UserHistory.known && abs($0.key.count - length) <= 1 }.map { $0.key }
    }

    func swipeWords() -> [String] { words.values.filter { $0.count >= UserHistory.known }.map { $0.display } }

    private func prune() {
        for (k, e) in words {
            let c = e.count * 0.6
            words[k] = c < 0.9 ? nil : Entry(display: e.display, count: c)
        }
        total = words.values.reduce(0) { $0 + $1.count }
        pairs = 0
        for (c, m) in followers {
            var kept: [String: Float] = [:]
            for (w, v) in m where v * 0.6 >= 0.9 && words[w] != nil { kept[w] = v * 0.6 }
            followers[c] = kept.isEmpty ? nil : kept
            pairs += kept.count
        }
    }

    private func load() {
        guard let file = file, let text = try? String(contentsOf: file, encoding: .utf8) else { return }
        for line in text.split(separator: "\n") {
            let f = line.split(separator: "\t", omittingEmptySubsequences: false).map(String.init)
            if f[0] == "w", f.count == 3, let c = Float(f[2]) {
                words[f[1].lowercased()] = Entry(display: f[1], count: c)
                total += c
            } else if f[0] == "f", f.count == 4, let c = Float(f[3]) {
                follow(f[1], f[2], c)
            } else if f[0] == "x", f.count == 2 {
                blocked.insert(f[1])
            }
        }
    }

    func save() {
        guard dirty, let file = file else { return }
        dirty = false
        var out = ""
        for e in words.values { out += "w\t\(e.display)\t\(e.count)\n" }
        for (c, m) in followers { for (w, n) in m { out += "f\t\(c)\t\(w)\t\(n)\n" } }
        for w in blocked { out += "x\t\(w)\n" }
        try? out.write(to: file, atomically: true, encoding: .utf8)
    }
}
