import UIKit

final class AiController: FormController {
    private let field = UITextField()
    private var results: [ModelResult] = []
    private var testing = false
    private var status = ""

    override func viewDidLoad() {
        super.viewDidLoad()
        field.isSecureTextEntry = true
        field.autocorrectionType = .no
        field.autocapitalizationType = .none
        field.clearButtonMode = .whileEditing
        field.returnKeyType = .done
        field.accessibilityLabel = "Gemini key"
        field.addAction(UIAction { [weak self] _ in self?.saveAndTest() }, for: .editingDidEndOnExit)
    }

    override func build() -> [Section] {
        let s = Settings.shared
        let key = s.geminiKey
        field.placeholder = key.isEmpty ? "Paste your key" : "Saved, ending in " + key.suffix(4)
        let label = testing ? "Testing models" : key.isEmpty ? "Save and test" : "Test again"
        var first = [host(field, height: 36), button(label, enabled: !testing) { [weak self] in self?.saveAndTest() }]
        if key.isEmpty {
            first.append(button("Get a key from Google AI Studio") {
                if let url = URL(string: "https://aistudio.google.com/apikey") { UIApplication.shared.open(url, options: [:], completionHandler: nil) }
            })
        }
        var out = [Section(title: "Gemini key", footer: status.isEmpty ? nil : status, rows: first)]

        let chosen = s.models.first?.id
        var models: [Row] = []
        if results.isEmpty {
            models = s.models.map { m in modelRow(m.id, m.id, Self.seconds(m.millis), works: true, chosen: m.id == chosen) }
        } else {
            for r in results {
                let value: String
                switch r.state {
                case .waiting: value = "Waiting"
                case .testing: value = "Testing"
                case .working: value = Self.seconds(r.millis)
                case .failed: value = r.note
                }
                models.append(modelRow(r.model.id, r.model.label, value, works: r.state == .working, chosen: !testing && r.model.id == chosen))
            }
        }
        if !models.isEmpty {
            out.append(Section(title: "Model", footer: "Chosen for you by testing your key. Tap another working model to switch.", rows: models))
        }
        out.append(Section(title: "Rewriting", footer: "Your text goes to Google only when you tap the AI button, and your voice only when you tap Done after speaking. Both use your key.", rows: [
            toggle(.english, "Turns Kannada, Hindi or mixed text into English")
        ]))
        if !key.isEmpty {
            out.append(Section(title: nil, footer: nil, rows: [button("Remove key", destructive: true) { [weak self] in
                s.geminiKey = ""
                s.models = []
                self?.results = []
                self?.status = ""
                self?.rebuild()
            }]))
        }
        return out
    }

    private static func seconds(_ ms: Int) -> String { String(format: "%.1f s", Double(ms) / 1000) }

    private func modelRow(_ id: String, _ label: String, _ value: String, works: Bool, chosen: Bool) -> Row {
        var action: (() -> Void)?
        if works && !testing {
            action = { [weak self] in
                let all = Settings.shared.models
                Settings.shared.models = all.filter { $0.id == id } + all.filter { $0.id != id }
                self?.rebuild()
            }
        }
        return row(label, value: value, check: chosen, enabled: works, action: action)
    }

    private func saveAndTest() {
        let s = Settings.shared
        let typed = (field.text ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
        if !typed.isEmpty {
            s.geminiKey = typed
            s.models = []
            field.text = ""
        }
        field.resignFirstResponder()
        let key = s.geminiKey
        if key.isEmpty {
            status = "Paste a key first."
            rebuild()
            return
        }
        testing = true
        results = []
        status = "Asking Google which models your key can use."
        rebuild()
        Task { @MainActor [weak self] in
            var message = ""
            do {
                let final = try await Gemini(key: key).findModels { rows in
                    guard let self = self, self.testing else { return }
                    self.results = rows
                    self.status = "Sending each model a short test message."
                    self.rebuild()
                }
                self?.results = final
                if let best = Gemini.choose(final) {
                    Settings.shared.models = Gemini.ready(final, chosen: best.model.id)
                    message = "Ready. Using \(best.model.label)."
                } else {
                    Settings.shared.models = []
                    message = "The key is valid, but no model answered. The free quota may be used up. Try again later."
                }
            } catch {
                self?.results = []
                message = (error as? GeminiError)?.message ?? "The test could not finish. Try again."
            }
            self?.testing = false
            self?.status = message
            self?.rebuild()
        }
    }
}
