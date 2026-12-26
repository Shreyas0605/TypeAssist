import Foundation

/// What the suggestion bar should show, and what the space bar would do.
struct Suggestions {
    /// The word being typed, exactly as typed. Empty when predicting the next word.
    var typed = ""
    /// Best first. Never contains `typed`.
    var words: [String] = []
    /// Replacement that space or punctuation should apply, or nil to keep `typed`.
    var autocorrect: String?
    /// False when `typed` looks like a typo or a new word.
    var typedIsKnown = true
}

/// The word under the cursor and the words before it, read from the text field itself.
struct TypingContext {
    static let start = "<s>"
    static let number = "<num>"

    let current: String
    /// Up to three lower-cased previous words in this sentence, nearest first; "<s>" marks its start.
    let previous: [String]
    var prev1: String? { previous.first }
    var prev2: String? { previous.count > 1 ? previous[1] : nil }

    init(_ textBeforeCursor: String) {
        let t = Array(textBeforeCursor)
        var i = t.count
        while i > 0 && TypingContext.isWordCharacter(t[i - 1]) { i -= 1 }
        // A quote that opens a word is not part of it.
        while i < t.count && (t[i] == "'" || t[i] == "’") { i += 1 }
        current = String(t[i...]).replacingOccurrences(of: "’", with: "'")
        var out: [String] = []
        while out.count < 3 {
            while i > 0 && !TypingContext.isWordCharacter(t[i - 1]) && !TypingContext.endsSentence(t[i - 1]) { i -= 1 }
            if i == 0 || TypingContext.endsSentence(t[i - 1]) {
                out.append(TypingContext.start)
                break
            }
            let end = i
            while i > 0 && TypingContext.isWordCharacter(t[i - 1]) { i -= 1 }
            let w = String(t[i..<end]).replacingOccurrences(of: "’", with: "'")
                .trimmingCharacters(in: CharacterSet(charactersIn: "'")).lowercased()
            out.append(w.first?.isNumber == true ? TypingContext.number : w)
        }
        previous = out
    }

    static func isWordCharacter(_ c: Character) -> Bool { c.isLetter || c.isNumber || c == "'" || c == "’" }
    static func endsSentence(_ c: Character) -> Bool { c == "." || c == "!" || c == "?" || c == "\n" || c == "।" }
}

/// Mirrors the Android `Predictor`; keep the constants in step.
final class Predictor {
    private struct Candidate {
        let word: String
        let lower: String
        let score: Float
        let cost: Float
        let complete: Bool
    }

    private static let apostrophe: Float = 0.15
    private static let firstLetter: Float = 0.5
    private static let editWeight: Float = 2.3
    private static let completionPenalty: Float = 0.35
    private static let unknownWord: Float = -7.6
    private static let margin: Float = 0.4
    private static let apostropheMargin: Float = 1.0
    private static let rare: Float = -6.4
    private static let commonName: Float = -5.9
    private static let swipeWeight: Float = 0.55
    private static let quote = UInt8(ascii: "'")

    let history: UserHistory
    private let lm: LanguageModel

    init(_ lm: LanguageModel, _ history: UserHistory) {
        self.lm = lm
        self.history = history
    }

    private final class Scorer {
        private let c: TypingContext
        private let history: UserHistory
        private let lm: LanguageModel
        private let context: LanguageModel.Context
        private let lambda: Float

        init(_ c: TypingContext, _ lm: LanguageModel, _ history: UserHistory) {
            self.c = c
            self.lm = lm
            self.history = history
            let ids: [Int] = c.previous.map { w in
                if w == TypingContext.start { return LanguageModel.start }
                if w == TypingContext.number { return LanguageModel.number }
                let i = lm.id(of: w)
                return i < 0 ? LanguageModel.unknown : i
            }
            context = LanguageModel.Context(lm, ids.count > 2 ? ids[2] : -1, ids.count > 1 ? ids[1] : -1, ids.count > 0 ? ids[0] : -1)
            lambda = history.weight(c.prev2, c.prev1)
        }

        func blend(_ lower: String, _ base: Float) -> Float {
            let v = (1 - lambda) * powf(10, base) + lambda * history.probability(c.prev2, c.prev1, lower)
            return v > 0 ? log10f(v) : -10
        }

        func score(_ lower: String, _ id: Int) -> Float { blend(lower, id >= 0 ? context.score(id) : -10) }
        func score(_ lower: String) -> Float { score(lower, lm.id(of: lower)) }
        func top(_ n: Int, _ lo: Int, _ hi: Int) -> [LanguageModel.Scored] { context.top(n, lo, hi) }
    }

    func isKnown(_ lower: String) -> Bool { lm.id(of: lower) >= 0 || history.knows(lower) }

    private func display(_ lower: String, _ id: Int) -> String {
        if history.knows(lower), let d = history.display(lower), id < 0 || d == lm.word(id) { return d }
        return id >= 0 ? lm.word(id) : lower
    }

    /// Main entry point: takes the text before the cursor and returns what to offer.
    func suggest(_ before: String, capitalizeNext: Bool = false, limit: Int = 8) -> Suggestions {
        let c = TypingContext(before)
        return c.current.isEmpty ? nextWords(c, capitalizeNext, limit) : completeWord(c, limit)
    }

    private func nextWords(_ c: TypingContext, _ capitalize: Bool, _ limit: Int) -> Suggestions {
        let scorer = Scorer(c, lm, history)
        var seen = Set<String>()
        var out: [Candidate] = []
        func add(_ lower: String, _ id: Int, _ score: Float) {
            if seen.insert(lower).inserted && !history.isBlocked(lower) {
                out.append(Candidate(word: display(lower, id), lower: lower, score: score, cost: 0, complete: true))
            }
        }
        for s in scorer.top(limit + 8, LanguageModel.firstWord, lm.size) {
            let w = lm.word(s.id).lowercased()
            add(w, s.id, scorer.blend(w, s.score))
        }
        for w in history.candidates(c.prev2, c.prev1, "", 8) { add(w, lm.id(of: w), scorer.score(w)) }
        let words = Predictor.ranked(out).prefix(limit).map { capitalize ? Predictor.capitalized($0.word) : $0.word }
        return Suggestions(words: Array(words))
    }

    /// Stable sort, best score first.
    private static func ranked(_ c: [Candidate]) -> [Candidate] {
        c.enumerated().sorted { $0.element.score != $1.element.score ? $0.element.score > $1.element.score : $0.offset < $1.offset }.map { $0.element }
    }

    private func completeWord(_ c: TypingContext, _ limit: Int) -> Suggestions {
        let typed = c.current
        let lower = typed.lowercased()
        if typed.contains(where: { $0.isNumber }) { return Suggestions(typed: typed) }
        let bytes = Array(lower.utf8)
        let typedId = lm.id(of: bytes)
        let known = typedId >= 0 || history.knows(lower)
        let scorer = Scorer(c, lm, history)
        var pool: [String: Candidate] = [:]
        func offer(_ w: String, _ id: Int, _ lmScore: Float, _ cost: Float, _ complete: Bool) {
            if w == lower || history.isBlocked(w) { return }
            let s = lmScore - Predictor.editWeight * cost - (complete ? 0 : Predictor.completionPenalty)
            if let old = pool[w], old.score >= s { return }
            pool[w] = Candidate(word: display(w, id), lower: w, score: s, cost: cost, complete: complete)
        }

        // 1. Words that start with what was typed.
        let lo = lm.lowerBound(bytes)
        if lo < lm.size && startsWith(lo, bytes) {
            for s in scorer.top(limit + 6, lo, lm.endOfPrefix(lo, bytes.count)) {
                let w = lm.word(s.id).lowercased()
                offer(w, s.id, scorer.blend(w, s.score), 0, false)
            }
        }
        for w in history.candidates(c.prev2, c.prev1, lower, 6) { offer(w, lm.id(of: w), scorer.score(w), 0, false) }

        // 2. Words that are a likely typo away.
        if bytes.count >= 2 {
            spellingCandidates(bytes) { id, cost, complete in
                if complete || bytes.count >= 4 {
                    let w = lm.word(id).lowercased()
                    offer(w, id, scorer.score(w, id), cost, complete)
                }
            }
            for w in history.knownWords(length: lower.count) {
                let cost = distance(bytes, Array(w.utf8))
                if cost <= limitFor(bytes.count) { offer(w, lm.id(of: w), scorer.score(w), cost, true) }
            }
            if !known && bytes.count >= 4, let split = splitWords(bytes, scorer) { pool[split.lower] = split }
        }

        let ranked = pool.values.sorted { $0.score != $1.score ? $0.score > $1.score : $0.lower < $1.lower }
        let literal = known ? scorer.score(lower) : unknownScore(typed, c)
        var correct: String?
        if typed == "i" {
            correct = "I"
        } else if let fix = ranked.first(where: { $0.complete }), correctable(typed) {
            let gap = fix.score - literal
            if !known {
                if gap > Predictor.margin && (ranked[0].lower == fix.lower || ranked[0].score - fix.score < 1.2) { correct = fix.word }
            } else if !history.knows(lower) {
                // "ill be there" -> "I'll": a known word is only replaced by adding an apostrophe.
                if fix.cost <= Predictor.apostrophe + 0.01 && fix.lower.contains("'") && !lower.contains("'") && gap > Predictor.apostropheMargin {
                    correct = fix.word
                } else if typedId >= 0 && lm.unigram(typedId) < Predictor.rare && gap > 2.2 {
                    correct = fix.word
                }
            }
        }

        var words: [String] = []
        if let correct = correct { words.append(Predictor.matchCase(typed, correct)) }
        for r in ranked where words.count < limit {
            let w = Predictor.matchCase(typed, r.word)
            if w != typed && !words.contains(w) { words.append(w) }
        }
        var properNoun: String?
        if known && correct == nil {
            // Typing "india" should still offer "India".
            let name = display(lower, typedId)
            let d = Predictor.matchCase(typed, name)
            if d != typed {
                words.removeAll { $0 == d }
                words.insert(d, at: 0)
            }
            if typed == lower && name != lower && !history.knows(lower) && typedId >= 0 && lm.unigram(typedId) > Predictor.commonName {
                properNoun = name
            }
        }
        let fixed = correct.map { Predictor.matchCase(typed, $0) } ?? properNoun
        return Suggestions(typed: typed, words: Array(words.prefix(limit)), autocorrect: fixed == typed ? nil : fixed, typedIsKnown: known)
    }

    /// Ranks words from the swipe decoder by context.
    func rankSwipe(_ before: String, _ decoded: [SwipeDecoder.Match], capitalize: Bool) -> [String] {
        let scorer = Scorer(TypingContext(before), lm, history)
        let list = decoded.map { m -> Candidate in
            let w = m.word.lowercased()
            return Candidate(word: m.word, lower: w, score: Predictor.swipeWeight * scorer.score(w) - m.cost, cost: 0, complete: true)
        }
        var out: [String] = []
        for c in Predictor.ranked(list) {
            let w = capitalize ? Predictor.capitalized(c.word) : c.word
            if !out.contains(w) { out.append(w) }
        }
        return out
    }

    /// How plausible it is that an unknown word was typed on purpose.
    private func unknownScore(_ typed: String, _ c: TypingContext) -> Float {
        let longer = 0.45 * Float(max(0, typed.count - 5))
        // A capital in mid-sentence usually means a name.
        let name: Float = typed.first?.isUppercase == true && c.prev1 != TypingContext.start ? 1.8 : 0
        return Predictor.unknownWord - longer + name
    }

    private func startsWith(_ id: Int, _ prefix: [UInt8]) -> Bool {
        if lm.length(id) < prefix.count { return false }
        for i in prefix.indices where lm.char(id, i) != prefix[i] { return false }
        return true
    }

    private func correctable(_ typed: String) -> Bool {
        // Leave acronyms, usernames and camelCase alone.
        typed.count >= 2 && !typed.dropFirst().contains(where: { $0.isUppercase }) &&
            typed.utf8.allSatisfy { ($0 >= 97 && $0 <= 122) || ($0 >= 65 && $0 <= 90) || $0 == Predictor.quote }
    }

    private func splitWords(_ t: [UInt8], _ scorer: Scorer) -> Candidate? {
        var best: Candidate?
        let a1 = UInt8(ascii: "a"), i1 = UInt8(ascii: "i")
        for i in 1..<t.count {
            let left = Array(t[0..<i]), right = Array(t[i...])
            if i == 1 && t[0] != a1 && t[0] != i1 { continue }
            if right.count == 1 && t[i] != a1 && t[i] != i1 { continue }
            let a = lm.id(of: left), b = lm.id(of: right)
            if a < 0 || b < 0 || lm.unigram(a) < -4.6 || lm.unigram(b) < -4.6 { continue }
            let first = scorer.score(String(decoding: left, as: UTF8.self), a)
            let s = first + LanguageModel.Context(lm, -1, -1, a).score(b) - 2.2
            if best == nil || s > best!.score {
                let text = lm.word(a) + " " + lm.word(b)
                best = Candidate(word: text, lower: text.lowercased(), score: s, cost: 1, complete: true)
            }
        }
        return best
    }

    private func limitFor(_ n: Int) -> Float {
        if n <= 2 { return 1.06 }
        if n == 3 { return 1.3 }
        if n <= 5 { return 2.0 }
        return n <= 8 ? 2.6 : 3.4
    }

    // Reused between key presses; the predictor is only ever used from the main thread.
    private static let width = 27
    private var rows = [Float](repeating: 0, count: 27 * 27)
    private var prefixCost = [Float](repeating: 0, count: 27)
    private var path = [UInt8](repeating: 0, count: 27)

    private func missing(_ prev: UInt8, _ c: UInt8) -> Float {
        if c == Predictor.quote { return Predictor.apostrophe }
        if c == prev { return 0.6 }
        switch c {
        case 97, 101, 105, 111, 117: return 1.0 // a e i o u
        default: return 1.3
        }
    }

    private func extra(_ t: [UInt8], _ j: Int, _ near: UInt8) -> Float {
        if j > 0 && t[j] == t[j - 1] { return 0.6 }
        if t[j] == Predictor.quote { return 0.5 }
        if (j > 0 && KeyGeometry.adjacent(t[j], t[j - 1])) || KeyGeometry.adjacent(t[j], near) { return 0.95 }
        return 1.5
    }

    /// Fills edit-distance row `d` (1-based) for word character `c`; returns the smallest value in it.
    private func fillRow(_ t: [UInt8], _ d: Int, _ c: UInt8, _ prev: UInt8) -> Float {
        let w = Predictor.width
        let up = (d - 1) * w, row = d * w
        let start: Float = d == 1 ? Predictor.firstLetter : 0
        let gap = missing(prev, c)
        rows[row] = rows[up] + gap + start
        var least = rows[row]
        for j in 1...t.count {
            let tc = t[j - 1]
            let wrongStart: Float = d == 1 && j == 1 && tc != c ? Predictor.firstLetter : 0
            var v = rows[up + j - 1] + KeyGeometry.substitution(tc, c) + wrongStart
            v = min(v, rows[up + j] + gap)
            v = min(v, rows[row + j - 1] + extra(t, j - 1, c))
            if d > 1 && j > 1 && tc == prev && t[j - 2] == c { v = min(v, rows[(d - 2) * w + j - 2] + 0.8) }
            rows[row + j] = v
            if v < least { least = v }
        }
        return least
    }

    /// Walks the alphabetical word list as if it were a trie, reusing rows for shared prefixes and
    /// skipping whole subtrees once every alignment is too expensive.
    private func spellingCandidates(_ t: [UInt8], _ found: (Int, Float, Bool) -> Void) {
        let n = t.count
        if n > 24 { return }
        let w = Predictor.width
        let limit = limitFor(n)
        rows[0] = 0
        for j in 1...n { rows[j] = rows[j - 1] + extra(t, j - 1, t[min(j, n - 1)]) + (j == 1 ? Predictor.firstLetter : 0) }
        prefixCost[0] = .greatestFiniteMagnitude
        var valid = 0
        var id = LanguageModel.firstWord
        scan: while id < lm.size {
            let len = lm.length(id)
            var d = 0
            while d < valid && d < len && lm.char(id, d) == path[d] { d += 1 }
            while d < len {
                let c = lm.char(id, d)
                path[d] = c
                d += 1
                let least = fillRow(t, d, c, d > 1 ? path[d - 2] : 32)
                prefixCost[d] = min(prefixCost[d - 1], rows[d * w + n])
                if least > limit && prefixCost[d] > limit {
                    valid = d
                    id = lm.endOfPrefix(id, d)
                    continue scan
                }
            }
            valid = len
            let cost = rows[len * w + n]
            if !lm.isBlocked(id) {
                if cost <= limit {
                    found(id, cost, true)
                } else if len > n && prefixCost[len] >= 0.01 && prefixCost[len] <= limit * 0.7 {
                    found(id, prefixCost[len], false)
                }
            }
            id += 1
        }
    }

    private func distance(_ t: [UInt8], _ word: [UInt8]) -> Float {
        if word.isEmpty || word.count > 25 || t.count > 25 { return .greatestFiniteMagnitude }
        rows[0] = 0
        for j in 1...t.count { rows[j] = rows[j - 1] + 1.5 }
        for d in 1...word.count { _ = fillRow(t, d, word[d - 1], d > 1 ? word[d - 2] : 32) }
        return rows[word.count * Predictor.width + t.count]
    }

    static func capitalized(_ w: String) -> String { w.prefix(1).uppercased() + w.dropFirst() }

    /// Applies the capitalisation the person is using to a suggestion.
    static func matchCase(_ typed: String, _ word: String) -> String {
        if typed.count >= 2 && typed.allSatisfy({ !$0.isLetter || $0.isUppercase }) { return word.uppercased() }
        if typed.first?.isUppercase == true { return capitalized(word) }
        return word
    }
}
