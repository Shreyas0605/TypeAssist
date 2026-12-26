import UIKit

@MainActor
protocol VoicePanelDelegate: AnyObject {
    func finishSpeaking()
    func cancelSpeaking()
}

/// Shown in place of the keys while the Retype app records.
final class VoicePanelView: UIView {
    weak var delegate: VoicePanelDelegate?
    var theme = Theme.darkTheme { didSet { restyle() } }
    private let time = UILabel()
    private let wave = WaveView()
    private let hint = UILabel()
    private let cancel = UIButton(type: .system)
    private let done = UIButton(type: .system)

    override init(frame: CGRect) {
        super.init(frame: frame)
        time.font = .monospacedDigitSystemFont(ofSize: 28, weight: .medium)
        time.textAlignment = .center
        hint.font = .systemFont(ofSize: 14)
        hint.numberOfLines = 0
        hint.textAlignment = .center
        cancel.setTitle("Cancel", for: .normal)
        done.setTitle("Done", for: .normal)
        for b in [cancel, done] {
            b.titleLabel?.font = .systemFont(ofSize: 16, weight: .semibold)
            b.layer.cornerRadius = 23
        }
        cancel.addAction(UIAction { [weak self] _ in self?.delegate?.cancelSpeaking() }, for: .touchUpInside)
        done.addAction(UIAction { [weak self] _ in self?.delegate?.finishSpeaking() }, for: .touchUpInside)
        for v in [time, wave, hint, cancel, done] as [UIView] { addSubview(v) }
        restyle()
    }

    required init?(coder: NSCoder) { fatalError("Not used") }

    private func restyle() {
        time.textColor = theme.text
        hint.textColor = theme.dim
        wave.color = theme.accent
        wave.rest = theme.line
        cancel.backgroundColor = theme.key
        cancel.setTitleColor(theme.text, for: .normal)
        done.backgroundColor = theme.accent
        done.setTitleColor(theme.onAccent, for: .normal)
    }

    /// `state` is nil until the app has started recording.
    func show(_ state: VoiceLink.State?, waited: TimeInterval) {
        let s = Int(state?.seconds ?? 0)
        time.text = String(format: "%d:%02d", s / 60, s % 60)
        wave.levels = state?.wave ?? []
        done.isHidden = state == nil
        if state == nil {
            hint.text = waited < 1.5 ? "Starting the microphone in the Retype app." : "Open the Retype app from your Home Screen to start the microphone, then come back here."
        } else if state?.phase == .paused {
            hint.text = "Paused by a call or another app. It carries on by itself, and everything you said is kept."
        } else {
            hint.text = "Take your time, pauses are fine. At the end, say the language to write in: Telugu, Kannada, Hindi or English."
        }
        setNeedsLayout()
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        let w = bounds.width, h = bounds.height
        time.frame = CGRect(x: 0, y: 12, width: w, height: 36)
        let y = h - 60
        if done.isHidden {
            cancel.frame = CGRect(x: 18, y: y, width: w - 36, height: 46)
        } else {
            cancel.frame = CGRect(x: 18, y: y, width: (w - 46) / 2, height: 46)
            done.frame = CGRect(x: w / 2 + 5, y: y, width: (w - 46) / 2, height: 46)
        }
        let z = hint.sizeThatFits(CGSize(width: w - 48, height: 80))
        hint.frame = CGRect(x: 24, y: y - z.height - 12, width: w - 48, height: z.height)
        wave.frame = CGRect(x: 20, y: 52, width: w - 40, height: max(10, hint.frame.minY - 60))
    }
}
