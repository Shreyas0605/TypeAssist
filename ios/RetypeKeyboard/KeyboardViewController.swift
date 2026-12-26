import AudioToolbox
import UIKit

/// The keyboard. It keeps no copy of the text: before each decision it reads what is around the
/// cursor in the app being typed into, so moving the cursor or editing elsewhere can never confuse it.
final class KeyboardViewController: UIInputViewController {
    private let settings = Settings.shared
    private var predictor: Predictor?
    private var swipe: SwipeDecoder?

    private let strip = StripView()
    private let keys = KeysView()
    private let ai = AiPanelView()
    private let emoji = EmojiPanelView()
    private let voice = VoicePanelView()
    private let popup = PopupView()
    private let globe = UIButton(type: .system)
    private var height: NSLayoutConstraint?
    private let impact = UIImpactFeedbackGenerator(style: .light)

    // What the current text field allows.
    private var canSuggest = false
    private var canCorrect = false
    private var canLearn = false
    private var canRewrite = false

    private var suggestions = Suggestions()
    private var lexicon: [String: String] = [:]
    private var manualShift = false
    private var autoSpace = false
    private var lastSpaceAt = Date.distantPast
    private var swipeChoices: (word: String, others: [String])?
    private var forgotten = 0

    private struct Fix {
        let typed: String
        let corrected: String
        let after: String
    }
    private var lastFix: Fix?

    private static let endsWord = " .,!?;:)\n"
    private static let hugsWord = ".,!?;:)"
    private static let stripHeight: CGFloat = 44

    // MARK: Life cycle

    override func viewDidLoad() {
        super.viewDidLoad()
        if let path = Bundle.main.path(forResource: "en", ofType: "bin"), let lm = LanguageModel(path: path) {
            let folder = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask).first
            if let folder = folder { try? FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true) }
            predictor = Predictor(lm, UserHistory(file: folder?.appendingPathComponent("words.txt")))
            swipe = SwipeDecoder(lm)
        }
        forgotten = settings.forgetRequests
        strip.delegate = self
        keys.delegate = self
        keys.popup = popup
        ai.delegate = self
        emoji.delegate = self
        voice.delegate = self
        voice.isHidden = true
        ai.isHidden = true
        emoji.isHidden = true
        globe.setImage(UIImage(systemName: "globe"), for: .normal)
        globe.accessibilityLabel = "Next keyboard"
        #if canImport(ObjectiveC)
        globe.addTarget(self, action: #selector(handleInputModeList(from:with:)), for: .allTouchEvents)
        #endif
        for v in [strip, keys, globe, ai, emoji, voice, popup] as [UIView] { view.addSubview(v) }
        requestSupplementaryLexicon { [weak self] lexicon in
            var map: [String: String] = [:]
            for e in lexicon.entries { map[e.userInput.lowercased()] = e.documentText }
            DispatchQueue.main.async { self?.lexicon = map }
        }
    }

    override func viewWillAppear(_ animated: Bool) {
        super.viewWillAppear(animated)
        if height == nil {
            let h = view.heightAnchor.constraint(equalToConstant: 260)
            h.priority = UILayoutPriority(999)
            h.isActive = true
            height = h
        }
        if hasFullAccess && !settings.hadFullAccess { settings.hadFullAccess = true }
        startField()
        resumeSpeech()
    }

    override func viewDidAppear(_ animated: Bool) {
        super.viewDidAppear(animated)
        // iOS holds back touches near the screen edges, which makes Q, A and P feel slow.
        for g in view.window?.gestureRecognizers ?? [] { g.delaysTouchesBegan = false }
    }

    override func viewWillDisappear(_ animated: Bool) {
        super.viewWillDisappear(animated)
        keys.cancelTouches()
        speechTimer?.invalidate()
        closePanels()
        predictor?.history.save()
    }

    override func viewDidLayoutSubviews() {
        super.viewDidLayoutSubviews()
        let w = view.bounds.width, h = view.bounds.height
        let top = KeyboardViewController.stripHeight
        strip.frame = CGRect(x: 0, y: 0, width: w, height: top)
        keys.frame = CGRect(x: 0, y: top, width: w, height: max(0, h - top))
        for v in [ai, emoji, voice, popup] as [UIView] { v.frame = view.bounds }
        keys.layoutIfNeeded()
        if let f = keys.globeFrame { globe.frame = f.offsetBy(dx: 0, dy: top) }
        updateHeight()
    }

    private func updateHeight() {
        let landscape = UIScreen.main.bounds.width > UIScreen.main.bounds.height
        let pad = traitCollection.userInterfaceIdiom == .pad
        let row: CGFloat = pad ? 62 : landscape ? 39 : 54
        let h = KeyboardViewController.stripHeight + row * CGFloat(max(4, keys.rowCount)) + 3
        if height?.constant != h { height?.constant = h }
    }

    override func traitCollectionDidChange(_ previous: UITraitCollection?) {
        super.traitCollectionDidChange(previous)
        applyTheme()
    }

    private func applyTheme() {
        let dark: Bool
        switch settings.look {
        case .light: dark = false
        case .dark: dark = true
        case .system: dark = textDocumentProxy.keyboardAppearance == .dark || traitCollection.userInterfaceStyle == .dark
        }
        let t = dark ? Theme.darkTheme : Theme.lightTheme
        strip.theme = t
        keys.theme = t
        ai.theme = t
        emoji.theme = t
        voice.theme = t
        popup.theme = t
        globe.tintColor = t.text
    }

    // MARK: Text field

    private func startField() {
        if settings.forgetRequests != forgotten {
            forgotten = settings.forgetRequests
            predictor?.history.clear()
        }
        let p = textDocumentProxy
        let type = p.keyboardType ?? .default
        let numeric = [UIKeyboardType.numberPad, .decimalPad, .asciiCapableNumberPad].contains(type)
        let address = [UIKeyboardType.URL, .emailAddress].contains(type)
        canSuggest = settings[.suggest] && !numeric && p.autocorrectionType != .no
        canCorrect = canSuggest && !address && settings[.autocorrect]
        canLearn = settings[.learn] && !numeric && !address
        canRewrite = !numeric && !address
        applyTheme()
        keys.swipeEnabled = settings[.swipe] && canSuggest
        keys.previewEnabled = settings[.popup]
        let action = p.returnKeyType ?? .default
        keys.enterLabel = KeyboardViewController.label(action)
        keys.enterStands = action != .default
        manualShift = false
        autoSpace = false
        lastFix = nil
        keys.shift = .off
        show(numeric ? .numbers : .letters)
        refresh()
    }

    private static func label(_ t: UIReturnKeyType) -> String {
        switch t {
        case .go: return "go"
        case .next: return "next"
        case .search, .google, .yahoo: return "search"
        case .send: return "send"
        case .done: return "done"
        case .join: return "join"
        case .route: return "route"
        case .continue: return "continue"
        default: return "return"
        }
    }

    private func show(_ page: Page) {
        keys.show(page, numbers: settings[.numbers], globe: needsInputModeSwitchKey)
        globe.isHidden = !needsInputModeSwitchKey
        view.setNeedsLayout()
    }

    override func textDidChange(_ textInput: UITextInput?) {
        super.textDidChange(textInput)
        refresh()
    }

    override func selectionDidChange(_ textInput: UITextInput?) {
        super.selectionDidChange(textInput)
        refresh()
    }

    private var before: String { textDocumentProxy.documentContextBeforeInput ?? "" }
    private var after: String { textDocumentProxy.documentContextAfterInput ?? "" }
    private var recent: String { String(before.suffix(160)) }
    private var insideWord: Bool { after.first.map(TypingContext.isWordCharacter) ?? false }

    private func erase(_ count: Int) {
        for _ in 0..<count { textDocumentProxy.deleteBackward() }
    }

    // MARK: Suggestions

    private func refresh() {
        updateShift()
        updateSuggestions()
    }

    private func updateShift() {
        if keys.page != .letters || keys.shift == .locked || manualShift { return }
        var caps = false
        if settings[.autocap] {
            let t = before
            switch textDocumentProxy.autocapitalizationType ?? .sentences {
            case .none: caps = false
            case .allCharacters: caps = true
            case .words: caps = t.isEmpty || t.last!.isWhitespace
            default:
                let trimmed = t.trimmingCharacters(in: .whitespaces)
                caps = trimmed.isEmpty || trimmed.hasSuffix("\n") || (t.last?.isWhitespace == true && ".!?".contains(trimmed.last!))
            }
        }
        keys.shift = caps ? .on : .off
    }

    private func updateSuggestions() {
        guard canSuggest, let predictor = predictor else {
            suggestions = Suggestions()
            strip.slots = []
            return
        }
        let ahead = recent
        if let s = swipeChoices, !s.others.isEmpty, ahead.hasSuffix(s.word + " ") {
            strip.slots = arrange(s.others.first, s.others.dropFirst().first, s.others.dropFirst(2).first)
            return
        }
        var s = predictor.suggest(ahead, capitalizeNext: keys.shift != .off)
        if s.typed.isEmpty && keys.shift == .locked { s.words = s.words.map { $0.uppercased() } }
        if let shortcut = replacement(for: s.typed) { s.autocorrect = shortcut }
        suggestions = s
        let w = s.words
        if s.typed.isEmpty {
            strip.slots = arrange(w.first, w.dropFirst().first, w.dropFirst(2).first)
        } else if let fix = s.autocorrect, canCorrect, !insideWord {
            strip.slots = [quoted(s.typed), StripView.Slot(text: fix, word: fix, strong: true), slot(w.first { $0 != fix })]
        } else if s.typedIsKnown {
            strip.slots = arrange(s.typed, w.first, w.dropFirst().first, strong: true)
        } else {
            strip.slots = [quoted(s.typed), slot(w.first), slot(w.dropFirst().first)]
        }
    }

    private func slot(_ w: String?) -> StripView.Slot? { w.map { StripView.Slot(text: $0, word: $0) } }
    private func quoted(_ w: String) -> StripView.Slot { StripView.Slot(text: "“" + w + "”", word: w) }

    private func arrange(_ best: String?, _ second: String?, _ third: String?, strong: Bool = false) -> [StripView.Slot?] {
        [slot(second), best.map { StripView.Slot(text: $0, word: $0, strong: strong) }, slot(third)]
    }

    /// Text replacements the person set up in iOS Settings, e.g. "omw".
    private func replacement(for typed: String) -> String? {
        guard !typed.isEmpty, let r = lexicon[typed.lowercased()], r.lowercased() != typed.lowercased() else { return nil }
        return r
    }

    /// Remembers a finished word and the words before it.
    private func learn(_ contextBefore: String, _ word: String) {
        guard canLearn, let first = word.first, first.isLetter else { return }
        let c = TypingContext(contextBefore)
        // A capital that only marks the start of a sentence says nothing about the word.
        let rest = word.dropFirst()
        let plain = String(rest) == rest.lowercased() && c.prev1 == TypingContext.start
        predictor?.history.learn(c.prev2, c.prev1, plain ? word.lowercased() : word)
    }

    // MARK: AI

    private struct Undo {
        let original: String
        let inserted: String
        /// Spoken text was added at the cursor; other rewrites replaced what was there.
        var spoken = false
    }
    private struct LastRewrite {
        let source: String
        let options: [Tone: [String]]
    }
    private var undo: Undo?
    private var lastRewrite: LastRewrite?
    private var request = 0

    // Speaking. The recording itself lives in the App Group until the message has been written.
    private enum SpeechStage { case none, recording, writing, ready, failed }
    private struct Spoken {
        let heard: String
        let language: String
        let options: [Tone: [String]]
    }
    private var stage = SpeechStage.none
    private var lastSpoken: Spoken?
    private var speechRequest = 0
    private var speechTimer: Timer?
    private var speechAsked = Date()
    private var finishing = false

    private func dropUndo() {
        swipeChoices = nil
        if undo != nil {
            undo = nil
            strip.undoVisible = false
        }
    }

    private func closePanels() {
        request += 1
        ai.isHidden = true
        emoji.isHidden = true
        voice.isHidden = true
        strip.isHidden = false
        keys.isHidden = false
        globe.isHidden = !needsInputModeSwitchKey
    }

    private func openPanel(_ v: UIView) {
        for p in [ai, emoji, voice] as [UIView] { p.isHidden = p !== v }
        strip.isHidden = true
        keys.isHidden = true
        globe.isHidden = true
    }

    /// The selection if there is one, otherwise the text iOS exposes around the cursor.
    private var textToRewrite: String {
        if let s = textDocumentProxy.selectedText, !s.isEmpty { return s }
        return before + after
    }

    private func rewrite(_ text: String, again: Bool) {
        request += 1
        let mine = request
        if !hasFullAccess {
            ai.show(message: "The AI button needs the internet. In Settings, search for Retype, tap Keyboards, and turn on Allow Full Access.", button: nil)
            return
        }
        let key = settings.geminiKey
        if key.isEmpty {
            ai.show(message: "Open the Retype app and add your Gemini key. You only need to do this once.", button: .retry)
            return
        }
        if text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
            ai.show(message: "Type a message first, then tap the AI button to see it rewritten.", button: nil)
            return
        }
        ai.showLoading()
        let english = settings[.english]
        Task { @MainActor [weak self] in
            do {
                let gemini = Gemini(key: key)
                let models = try await KeyboardViewController.workingModels(gemini)
                let r = try await gemini.rewrite(text, models: models, language: english ? Language.english.rawValue : nil, again: again)
                if !r.gone.isEmpty { self?.settings.models = models.filter { !r.gone.contains($0.id) } }
                guard let self = self, self.request == mine else { return }
                self.lastRewrite = LastRewrite(source: text, options: r.options)
                self.ai.show(r.options)
            } catch {
                guard let self = self, self.request == mine else { return }
                self.showFailure(error)
            }
        }
    }

    /// The models that work with this key, finding them first if that has not been done.
    private static func workingModels(_ gemini: Gemini) async throws -> [ReadyModel] {
        let known = Settings.shared.models
        if !known.isEmpty { return known }
        let results = try await gemini.findModels()
        guard let best = Gemini.choose(results) else {
            throw GeminiError(kind: .noQuota, message: "None of the Gemini models work with this key right now.")
        }
        let models = Gemini.ready(results, chosen: best.model.id)
        Settings.shared.models = models
        return models
    }

    private func showFailure(_ error: Error, kept: Bool = false) {
        let e = error as? GeminiError
        let hint = e?.kind == .badKey || e?.kind == .noAccess ? " Check it in the Retype app." : kept ? " Your recording is kept." : ""
        ai.show(message: (e?.message ?? "Something went wrong.") + hint, button: e?.kind == .noSpeech ? .speak : .retry)
    }

    // MARK: Speaking

    /// Picks up where things were when the keyboard was last on screen, for example after the trip to
    /// the Retype app that starts the microphone.
    private func resumeSpeech() {
        if stage == .writing || stage == .ready || stage == .failed { return showSpeech() }
        guard hasFullAccess, let s = VoiceLink.live() else {
            stage = .none
            return
        }
        if s.phase == .finished { write(s) } else { followRecording() }
    }

    private func followRecording() {
        stage = .recording
        finishing = false
        showSpeech()
        speechTimer?.invalidate()
        speechTimer = Timer.scheduledTimer(withTimeInterval: 0.12, repeats: true) { [weak self] _ in
            DispatchQueue.main.async { self?.followStep() }
        }
    }

    private func followStep() {
        guard stage == .recording else { return }
        let s = VoiceLink.live()
        if let s = s, s.phase == .finished { return write(s) }
        voice.show(s, waited: Date().timeIntervalSince(speechAsked))
    }

    private func showSpeech() {
        switch stage {
        case .none: break
        case .recording:
            voice.show(VoiceLink.live(), waited: Date().timeIntervalSince(speechAsked))
            openPanel(voice)
        case .writing:
            ai.showLoading(spoken: true)
            openPanel(ai)
        case .ready:
            if let s = lastSpoken { ai.show(s.options, heard: s.heard, language: s.language) }
            openPanel(ai)
        case .failed:
            openPanel(ai)
        }
    }

    /// Sends the recording to Gemini. It is deleted only once that has worked.
    private func write(_ s: VoiceLink.State) {
        speechTimer?.invalidate()
        guard s.peak >= VoiceLink.silent, let file = VoiceLink.audio, let sound = try? Data(contentsOf: file) else {
            VoiceLink.clear()
            stage = .failed
            showSpeech()
            return ai.show(message: "The microphone did not pick anything up. Try again a little closer to the phone.", button: .speak)
        }
        lastSpoken = nil
        ask(kept: true) { gemini, models in
            let r = try await gemini.write(fromSpeech: sound, mimeType: VoiceLink.mimeType, seconds: Int(s.seconds), models: models)
            return (Spoken(heard: r.heard, language: r.language, options: r.options), r.gone)
        }
    }

    /// Says the same thing again: in another language, or with new wording in the same one.
    private func rephrase(_ language: String, again: Bool) {
        guard let said = lastSpoken else { return }
        ask(kept: false) { gemini, models in
            let r = try await gemini.rewrite(said.heard, models: models, language: language.isEmpty ? nil : language, again: again, spoken: true)
            return (Spoken(heard: said.heard, language: language, options: r.options), r.gone)
        }
    }

    private func ask(kept: Bool, _ call: @escaping (Gemini, [ReadyModel]) async throws -> (Spoken, [String])) {
        speechRequest += 1
        let mine = speechRequest
        stage = .writing
        showSpeech()
        let gemini = Gemini(key: settings.geminiKey)
        Task { @MainActor [weak self] in
            do {
                let models = try await KeyboardViewController.workingModels(gemini)
                let (spoken, gone) = try await call(gemini, models)
                if !gone.isEmpty { Settings.shared.models = models.filter { !gone.contains($0.id) } }
                guard let self = self, self.speechRequest == mine else { return }
                VoiceLink.clear()
                self.lastSpoken = spoken
                self.stage = .ready
                self.showSpeech()
            } catch {
                guard let self = self, self.speechRequest == mine else { return }
                if let s = self.lastSpoken, !kept {
                    // Only the change of language or wording failed: keep the versions there already are.
                    self.stage = .ready
                    self.ai.show(s.options, heard: s.heard, language: s.language, note: (error as? GeminiError)?.message ?? "Something went wrong.")
                    return
                }
                if (error as? GeminiError)?.kind == .noSpeech { VoiceLink.clear() }
                self.stage = .failed
                self.showFailure(error, kept: kept)
            }
        }
    }

    /// Throws away the recording and any answer still on its way.
    private func endSpeech() {
        speechRequest += 1
        speechTimer?.invalidate()
        if stage == .recording { VoiceLink.send(.cancel) } else { VoiceLink.clear() }
        stage = .none
    }

    /// Adds the message at the cursor, or over the selection. A second choice replaces the first.
    private func useSpoken(_ text: String) {
        if undo?.spoken == true { undoRewrite() }
        let selected = textDocumentProxy.selectedText ?? ""
        var gap = ""
        if let last = before.last, !last.isWhitespace, !"([{\"'".contains(last) { gap = " " }
        textDocumentProxy.insertText(gap + text)
        undo = Undo(original: selected, inserted: gap + text, spoken: true)
        strip.undoVisible = true
        lastFix = nil
        autoSpace = false
        stage = .none
        closePanels()
        refresh()
    }

    /// Opens the Retype app, which is the only one of the two that may use the microphone.
    private func openApp() {
        var responder: UIResponder? = self
        while let r = responder {
            if let app = r as? UIApplication {
                app.open(VoiceLink.url, options: [:], completionHandler: nil)
                return
            }
            responder = r.next
        }
    }

    // MARK: Typing

    /// Space or punctuation: fixes the word just typed if needed, then adds `sep`.
    private func separator(_ sep: String) {
        let ahead = recent
        if autoSpace && ahead.hasSuffix(" ") {
            if KeyboardViewController.hugsWord.contains(sep) {
                // "hello " then "." becomes "hello. "
                erase(1)
                textDocumentProxy.insertText(sep + " ")
                lastFix = nil
                return
            }
            // The space after a tapped word is already there; people still press space out of habit.
            if sep == " " {
                autoSpace = false
                return
            }
        }
        let fixed = finishWord(correct: true)
        textDocumentProxy.insertText(sep)
        lastFix = fixed.map { Fix(typed: $0.typed, corrected: $0.corrected, after: sep) }
        autoSpace = false
    }

    /// Applies autocorrect and learning to the word before the cursor.
    private func finishWord(correct: Bool) -> Fix? {
        guard canSuggest || canLearn, let predictor = predictor else { return nil }
        let ahead = recent
        let word = TypingContext(ahead).current
        if word.isEmpty || insideWord { return nil }
        var context = String(ahead.dropLast(word.count))
        guard correct && canCorrect, let better = replacement(for: word) ?? predictor.suggest(ahead).autocorrect else {
            learn(context, word)
            return nil
        }
        erase(word.count)
        textDocumentProxy.insertText(better)
        for w in better.split(separator: " ").map(String.init) {
            learn(context, w)
            context += w + " "
        }
        return Fix(typed: word, corrected: better, after: "")
    }

    private func afterTyping() {
        manualShift = false
        if keys.shift == .on { keys.shift = .off }
        refresh()
    }

    private func space() {
        dropUndo()
        let ahead = recent
        let quick = Date().timeIntervalSince(lastSpaceAt) < 0.9
        lastSpaceAt = Date()
        let previous = ahead.dropLast().last
        if quick && settings[.doubleSpace] && canSuggest && ahead.hasSuffix(" "), let c = previous, c.isLetter || c.isNumber || c == ")" {
            erase(1)
            textDocumentProxy.insertText(". ")
            lastSpaceAt = .distantPast
            lastFix = nil
        } else {
            separator(" ")
        }
        if keys.page != .letters && keys.page != .numbers { show(.letters) }
        afterTyping()
    }
}

// MARK: - Keys

extension KeyboardViewController: KeysViewDelegate {
    func keyDown(_ key: Key) {
        if settings[.vibrate] && hasFullAccess { impact.impactOccurred(intensity: 0.6) }
        if settings[.sound] {
            let id: SystemSoundID = key.kind == .text ? 1104 : key.kind == .delete ? 1155 : 1156
            AudioServicesPlaySystemSound(id)
        }
    }

    func typed(_ text: String) {
        dropUndo()
        let c = text.first ?? " "
        if TypingContext.isWordCharacter(c) {
            textDocumentProxy.insertText(text)
            lastFix = nil
            autoSpace = false
        } else if text.count == 1 && KeyboardViewController.endsWord.contains(c) {
            separator(text)
        } else {
            _ = finishWord(correct: false)
            textDocumentProxy.insertText(text)
            lastFix = nil
            autoSpace = false
        }
        afterTyping()
    }

    func pressed(_ key: Key) {
        switch key.kind {
        case .shift:
            manualShift = true
            updateSuggestions()
        case .space: space()
        case .enter:
            dropUndo()
            _ = finishWord(correct: true)
            textDocumentProxy.insertText("\n")
            lastFix = nil
            autoSpace = false
            afterTyping()
        case .symbols: show(.symbols)
        case .symbols2: show(.symbols2)
        case .letters:
            show(.letters)
            refresh()
        case .emoji:
            emoji.open()
            openPanel(emoji)
        case .delete, .globe, .text: break
        }
    }

    func deletePressed(_ count: Int) {
        dropUndo()
        let fix = lastFix
        lastFix = nil
        autoSpace = false
        manualShift = false
        let ahead = recent
        if let fix = fix, count == 0, ahead.hasSuffix(fix.corrected + fix.after) {
            // Backspace straight after a correction means "no, I meant what I typed".
            erase(fix.corrected.count + fix.after.count)
            textDocumentProxy.insertText(fix.typed + fix.after)
            if canLearn { predictor?.history.learn(nil, nil, fix.typed, weight: 2) }
        } else if count > 22 {
            let trimmed = ahead.reversed().drop { $0.isWhitespace }.drop { !$0.isWhitespace }
            erase(max(1, ahead.count - trimmed.count))
        } else {
            erase(1)
        }
        refresh()
    }

    func moveCursor(_ steps: Int) {
        textDocumentProxy.adjustTextPosition(byCharacterOffset: steps)
        lastFix = nil
        autoSpace = false
    }

    func swiped(_ path: [SwipeDecoder.Point]) {
        dropUndo()
        guard let predictor = predictor, let swipe = swipe else { return }
        let decoded = swipe.decode(path, extraWords: predictor.history.swipeWords())
        let words = predictor.rankSwipe(recent, decoded, capitalize: keys.shift != .off)
        guard let word = words.first else { return }
        if let last = recent.last, TypingContext.isWordCharacter(last) { _ = finishWord(correct: true) }
        var gap = ""
        if let last = recent.last, !last.isWhitespace, !"([{\"'#@/-".contains(last) { gap = " " }
        learn(recent + gap, word)
        textDocumentProxy.insertText(gap + word + " ")
        autoSpace = true
        lastFix = nil
        swipeChoices = (word, Array(words.dropFirst().prefix(3)))
        afterTyping()
    }
}

// MARK: - Suggestion bar

extension KeyboardViewController: StripViewDelegate {
    func pick(_ word: String) {
        let swiped = swipeChoices
        dropUndo()
        let ahead = recent
        if let s = swiped, s.others.contains(word), ahead.hasSuffix(s.word + " ") {
            erase(s.word.count + 1)
            textDocumentProxy.insertText(word + " ")
        } else {
            let typed = TypingContext(ahead).current
            learn(String(ahead.dropLast(typed.count)), word)
            // Tapping your own spelling teaches it at once.
            if typed == word && !suggestions.typedIsKnown && canLearn { predictor?.history.learn(nil, nil, word) }
            erase(typed.count)
            textDocumentProxy.insertText(after.first == " " ? word : word + " ")
        }
        autoSpace = true
        lastFix = nil
        afterTyping()
    }

    func forget(_ word: String) {
        predictor?.history.forget(word)
        updateSuggestions()
    }

    func openAi() {
        guard canRewrite else { return }
        openPanel(ai)
        if undo?.spoken == true, let s = lastSpoken { return ai.show(s.options, heard: s.heard, language: s.language) }
        let text = textToRewrite
        // Tapping AI again after using a version shows the same choices, without another request.
        if let last = lastRewrite, isSame(text, last) { ai.show(last.options) } else { rewrite(text, again: false) }
    }

    func speak() {
        dropUndo()
        if !hasFullAccess {
            openPanel(ai)
            return ai.show(message: "Speaking needs the internet. In Settings, search for Retype, tap Keyboards, and turn on Allow Full Access.", button: nil)
        }
        if settings.geminiKey.isEmpty {
            openPanel(ai)
            return ai.show(message: "Open the Retype app and add your Gemini key once. Then you can speak your messages.", button: nil)
        }
        _ = finishWord(correct: false)
        if let s = VoiceLink.live(), s.phase != .finished { return followRecording() }
        VoiceLink.clear()
        lastSpoken = nil
        speechAsked = Date()
        followRecording()
        openApp()
    }

    private func isSame(_ text: String, _ last: LastRewrite) -> Bool {
        text == last.source || last.options.values.contains { $0.contains(text) }
    }

    func undoRewrite() {
        guard let u = undo else { return }
        let ahead = before
        // iOS may show only the end of a long text, so accept a partial match.
        if !ahead.isEmpty && (ahead.hasSuffix(u.inserted) || u.inserted.hasSuffix(ahead)) {
            erase(u.inserted.count)
            textDocumentProxy.insertText(u.original)
        }
        dropUndo()
        refresh()
    }
}

// MARK: - Panels

extension KeyboardViewController: VoicePanelDelegate {
    func finishSpeaking() {
        if finishing { return }
        finishing = true
        VoiceLink.send(.finish)
    }

    func cancelSpeaking() {
        endSpeech()
        closePanels()
        refresh()
    }
}

extension KeyboardViewController: AiPanelDelegate, EmojiPanelDelegate {
    func closeAi() {
        if stage != .none { endSpeech() }
        closePanels()
        refresh()
    }

    func speakAgain() {
        endSpeech()
        closePanels()
        speak()
    }

    func write(in language: Language) { rephrase(language.rawValue, again: false) }

    func rewriteAgain() {
        if stage != .none || undo?.spoken == true {
            if let s = lastSpoken { return rephrase(s.language, again: true) }
            if let s = VoiceLink.live() { return write(s) }
        }
        let text = textToRewrite
        if let last = lastRewrite, isSame(text, last) { rewrite(last.source, again: true) } else { rewrite(text, again: false) }
    }

    func use(_ text: String) {
        if stage == .ready || undo?.spoken == true { return useSpoken(text) }
        let original = textToRewrite
        let selected = textDocumentProxy.selectedText ?? ""
        closePanels()
        if !selected.isEmpty {
            textDocumentProxy.insertText(text)
            finishUse(original, text)
            return
        }
        let tail = after
        let count = original.count
        if tail.isEmpty {
            replace(count, with: text, original)
        } else {
            // The cursor move reaches the app a moment later, so wait before deleting.
            textDocumentProxy.adjustTextPosition(byCharacterOffset: tail.utf16.count)
            DispatchQueue.main.asyncAfter(deadline: .now() + 0.12) { [weak self] in self?.replace(count, with: text, original) }
        }
    }

    private func replace(_ count: Int, with text: String, _ original: String) {
        erase(count)
        textDocumentProxy.insertText(text)
        finishUse(original, text)
    }

    private func finishUse(_ original: String, _ text: String) {
        undo = Undo(original: original, inserted: text)
        strip.undoVisible = true
        lastFix = nil
        autoSpace = false
        refresh()
    }

    func insertEmoji(_ e: String) {
        dropUndo()
        lastFix = nil
        autoSpace = false
        textDocumentProxy.insertText(e)
        if settings[.vibrate] && hasFullAccess { impact.impactOccurred(intensity: 0.6) }
    }

    func closeEmoji() {
        closePanels()
        refresh()
    }
}
