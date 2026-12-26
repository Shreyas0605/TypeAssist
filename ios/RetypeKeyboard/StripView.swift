import UIKit

@MainActor
protocol StripViewDelegate: AnyObject {
    func openAi()
    func speak()
    func pick(_ word: String)
    func forget(_ word: String)
    func undoRewrite()
}

/// The row above the keys: the AI button, up to three words, then the microphone.
final class StripView: UIView {
    struct Slot {
        let text: String
        let word: String
        var strong = false
    }

    weak var delegate: StripViewDelegate?
    var theme = Theme.darkTheme { didSet { restyle() } }

    /// Left, centre, right. The centre is what the space bar would choose.
    var slots: [Slot?] = [] {
        didSet {
            forgetting = nil
            refresh()
        }
    }

    var undoVisible = false {
        didSet {
            undo.isHidden = !undoVisible
            setNeedsLayout()
        }
    }

    private let ai = UIButton(type: .system)
    private let mic = UIButton(type: .system)
    private let undo = UIButton(type: .system)
    private var words: [UIButton] = []
    private var lines: [UIView] = []
    private var forgetting: String?

    override init(frame: CGRect) {
        super.init(frame: frame)
        ai.setImage(UIImage(systemName: "sparkles"), for: .normal)
        ai.accessibilityLabel = "Rewrite with AI"
        ai.layer.cornerRadius = 16
        ai.addAction(UIAction { [weak self] _ in self?.delegate?.openAi() }, for: .touchUpInside)
        mic.setImage(UIImage(systemName: "mic"), for: .normal)
        mic.accessibilityLabel = "Speak a message"
        mic.addAction(UIAction { [weak self] _ in self?.delegate?.speak() }, for: .touchUpInside)
        undo.setTitle("Undo", for: .normal)
        undo.titleLabel?.font = .systemFont(ofSize: 15, weight: .medium)
        undo.layer.cornerRadius = 16
        undo.isHidden = true
        undo.addAction(UIAction { [weak self] _ in self?.delegate?.undoRewrite() }, for: .touchUpInside)
        addSubview(ai)
        addSubview(mic)
        addSubview(undo)
        for i in 0..<3 {
            let b = UIButton(type: .system)
            b.titleLabel?.adjustsFontSizeToFitWidth = true
            b.titleLabel?.minimumScaleFactor = 0.7
            b.titleLabel?.lineBreakMode = .byTruncatingTail
            b.addAction(UIAction { [weak self] _ in self?.tapped(i) }, for: .touchUpInside)
            b.menu = UIMenu(title: "", children: [
                UIAction(title: "Stop suggesting this word", image: UIImage(systemName: "trash"), attributes: .destructive) { [weak self] _ in
                    guard let self = self, i < self.slots.count, let s = self.slots[i] else { return }
                    self.delegate?.forget(s.word)
                }
            ])
            addSubview(b)
            words.append(b)
            if i > 0 {
                let line = UIView()
                addSubview(line)
                lines.append(line)
            }
        }
        restyle()
    }

    required init?(coder: NSCoder) { fatalError("Not used") }

    private func restyle() {
        ai.tintColor = theme.accent
        ai.backgroundColor = theme.accent.withAlphaComponent(0.18)
        mic.tintColor = theme.text
        undo.setTitleColor(theme.text, for: .normal)
        undo.backgroundColor = theme.key
        for l in lines { l.backgroundColor = theme.line }
        refresh()
    }

    private func refresh() {
        for (i, b) in words.enumerated() {
            let s = i < slots.count ? slots[i] : nil
            b.isHidden = s == nil
            b.setTitle(s?.text, for: .normal)
            b.setTitleColor(theme.text, for: .normal)
            b.titleLabel?.font = .systemFont(ofSize: 17, weight: s?.strong == true ? .semibold : .regular)
        }
        for l in lines { l.isHidden = slots.isEmpty }
    }

    private func tapped(_ i: Int) {
        if i < slots.count, let s = slots[i] { delegate?.pick(s.word) }
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        ai.frame = CGRect(x: 6, y: 6, width: 48, height: 32)
        mic.frame = CGRect(x: bounds.width - 46, y: 0, width: 44, height: 44)
        let right: CGFloat = undoVisible ? 116 : 44
        undo.frame = CGRect(x: bounds.width - 112, y: 6, width: 64, height: 32)
        let left: CGFloat = 60
        let w = (bounds.width - left - right - 4) / 3
        for (i, b) in words.enumerated() {
            b.frame = CGRect(x: left + CGFloat(i) * w + 3, y: 2, width: w - 6, height: 40)
            if i > 0 { lines[i - 1].frame = CGRect(x: left + CGFloat(i) * w, y: 12, width: 1, height: 20) }
        }
    }
}
