import UIKit

/// Shown when the keyboard's microphone button opens the app. Recording starts at once and carries on
/// after the person goes back to the app they were writing in.
final class SpeakController: UIViewController {
    private let time = UILabel()
    private let wave = WaveView()
    private let text = UILabel()
    private let done = UIButton(type: .system)
    private let cancel = UIButton(type: .system)
    private var recorder: VoiceRecorder { VoiceRecorder.shared }

    override func viewDidLoad() {
        super.viewDidLoad()
        view.backgroundColor = .systemBackground
        time.font = .monospacedDigitSystemFont(ofSize: 44, weight: .medium)
        time.textAlignment = .center
        text.font = .systemFont(ofSize: 17)
        text.textColor = .secondaryLabel
        text.numberOfLines = 0
        text.textAlignment = .center
        done.titleLabel?.font = .systemFont(ofSize: 17, weight: .semibold)
        done.backgroundColor = Theme.brand
        done.setTitleColor(.systemBackground, for: .normal)
        done.layer.cornerRadius = 25
        done.addAction(UIAction { [weak self] _ in self?.tapped() }, for: .touchUpInside)
        cancel.setTitle("Cancel", for: .normal)
        cancel.titleLabel?.font = .systemFont(ofSize: 17)
        cancel.addAction(UIAction { [weak self] _ in
            VoiceRecorder.shared.cancel()
            self?.dismiss(animated: true, completion: nil)
        }, for: .touchUpInside)
        let stack = UIStackView(arrangedSubviews: [time, wave, text, done, cancel])
        stack.axis = .vertical
        stack.spacing = 20
        stack.translatesAutoresizingMaskIntoConstraints = false
        view.addSubview(stack)
        NSLayoutConstraint.activate([
            wave.heightAnchor.constraint(equalToConstant: 90),
            done.heightAnchor.constraint(equalToConstant: 50),
            stack.leadingAnchor.constraint(equalTo: view.leadingAnchor, constant: 32),
            stack.trailingAnchor.constraint(equalTo: view.trailingAnchor, constant: -32),
            stack.centerYAnchor.constraint(equalTo: view.centerYAnchor, constant: 0)
        ])
        recorder.onChange = { [weak self] in self?.refresh() }
        refresh()
        recorder.start()
    }

    private func tapped() {
        if recorder.isActive { recorder.finish() } else if recorder.problem != nil { recorder.start() } else { dismiss(animated: true, completion: nil) }
    }

    private func refresh() {
        let s = recorder.state
        let seconds = Int(s?.seconds ?? 0)
        time.text = String(format: "%d:%02d", seconds / 60, seconds % 60)
        wave.levels = s?.wave ?? []
        if let p = recorder.problem {
            text.text = p
            done.setTitle("Try again", for: .normal)
        } else if s?.phase == .finished {
            text.text = "Got it. Go back to your app and open the Retype keyboard to see your message."
            done.setTitle("Close", for: .normal)
            cancel.isHidden = true
        } else {
            text.text = "Go back to your app and keep talking. Retype listens until you tap Done.\n\nAt the end, say the language to write in: Telugu, Kannada, Hindi or English."
            done.setTitle("Done", for: .normal)
            cancel.isHidden = false
        }
    }
}
