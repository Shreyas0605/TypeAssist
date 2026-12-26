import UIKit

final class SetupController: FormController {
    private let box = UITextView()
    private var observer: NSObjectProtocol?

    override func viewDidLoad() {
        super.viewDidLoad()
        box.font = .systemFont(ofSize: 17)
        box.backgroundColor = .clear
        box.accessibilityLabel = "Try typing here"
        // The person comes back from the Settings app, so look again at what they switched on.
        observer = NotificationCenter.default.addObserver(forName: UIApplication.didBecomeActiveNotification, object: nil, queue: .main) { [weak self] _ in
            DispatchQueue.main.async { self?.rebuild() }
        }
    }

    deinit {
        if let observer = observer { NotificationCenter.default.removeObserver(observer) }
    }

    private var isOn: Bool {
        (UserDefaults.standard.object(forKey: "AppleKeyboards") as? [String] ?? []).contains((Bundle.main.bundleIdentifier ?? "") + ".keyboard")
    }

    private func openSettings() {
        if let url = URL(string: UIApplication.openSettingsURLString) { UIApplication.shared.open(url, options: [:], completionHandler: nil) }
    }

    private func step(_ title: String, _ detail: String, _ done: Bool, _ action: @escaping () -> Void) -> Row {
        row(title, detail, image: done ? "checkmark.circle.fill" : "circle", tint: done ? Theme.brand : .tertiaryLabel, action: action)
    }

    override func build() -> [Section] {
        let s = Settings.shared
        return [
            Section(title: nil, footer: "Then tap and hold the globe key on any keyboard and choose Retype.", rows: [
                step("Turn on Retype", "Open Settings, tap Keyboards, and switch on Retype.", isOn) { [weak self] in self?.openSettings() },
                step("Allow Full Access", "On the same screen. iOS requires it before a keyboard can use the internet, which the AI button needs.", s.hadFullAccess) { [weak self] in
                    self?.openSettings()
                },
                step("Add your Gemini key", "Needed for the AI and microphone buttons. Everything else works without it.", !s.geminiKey.isEmpty) { [weak self] in
                    self?.tabBarController?.selectedIndex = 1
                },
                step("Allow the microphone", "Needed only to speak messages. iPhone keyboards cannot listen, so this app does it when you tap the microphone.", VoiceRecorder.isAllowed) { [weak self] in
                    VoiceRecorder.askPermission { ok in
                        if ok { self?.rebuild() } else { self?.openSettings() }
                    }
                }
            ]),
            Section(title: "Try it", footer: nil, rows: [host(box, height: 110)])
        ]
    }
}
