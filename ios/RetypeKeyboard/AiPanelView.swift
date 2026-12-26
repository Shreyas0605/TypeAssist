import UIKit

@MainActor
protocol AiPanelDelegate: AnyObject {
    func closeAi()
    func rewriteAgain()
    func use(_ text: String)
    func speakAgain()
    func write(in language: Language)
}

/// Takes the place of the keys while the person picks a rewrite: one tab per tone, tap a card to use it.
final class AiPanelView: UIView {
    weak var delegate: AiPanelDelegate?
    var theme = Theme.darkTheme { didSet { restyle() } }

    private let close = UIButton(type: .system)
    private let again = UIButton(type: .system)
    private let tabScroll = UIScrollView()
    private let tabs = UIStackView()
    private let scroll = UIScrollView()
    private let cards = UIStackView()
    private let message = UILabel()
    private let retry = UIButton(type: .system)
    private var skeletons: [UIView] = []
    private var options: [Tone: [String]] = [:]
    private let languages = UIStackView()
    private let heardLabel = UILabel()
    private var typedTone = Tone.official
    private var spokenTone = Tone.corrected
    private var heard: String?
    private var language = ""
    private var note = ""
    private var button: Button?

    private var tone: Tone {
        get { heard != nil ? spokenTone : typedTone }
        set { if heard != nil { spokenTone = newValue } else { typedTone = newValue } }
    }

    /// What the button under a message does.
    enum Button { case retry, speak }

    override init(frame: CGRect) {
        super.init(frame: frame)
        close.setImage(UIImage(systemName: "keyboard"), for: .normal)
        close.accessibilityLabel = "Back to keyboard"
        close.addAction(UIAction { [weak self] _ in self?.delegate?.closeAi() }, for: .touchUpInside)
        again.setImage(UIImage(systemName: "arrow.clockwise"), for: .normal)
        again.accessibilityLabel = "New versions"
        again.addAction(UIAction { [weak self] _ in self?.delegate?.rewriteAgain() }, for: .touchUpInside)
        tabScroll.showsHorizontalScrollIndicator = false
        tabs.axis = .horizontal
        tabs.spacing = 2
        tabScroll.addSubview(tabs)
        scroll.showsVerticalScrollIndicator = false
        scroll.alwaysBounceVertical = true
        cards.axis = .vertical
        cards.spacing = 8
        scroll.addSubview(cards)
        languages.axis = .horizontal
        languages.spacing = 6
        languages.distribution = .fillEqually
        heardLabel.font = .systemFont(ofSize: 13)
        heardLabel.numberOfLines = 0
        message.numberOfLines = 0
        message.textAlignment = .center
        message.font = .systemFont(ofSize: 15)
        retry.titleLabel?.font = .systemFont(ofSize: 15, weight: .semibold)
        retry.layer.cornerRadius = 20
        retry.addAction(UIAction { [weak self] _ in
            if self?.button == .speak { self?.delegate?.speakAgain() } else { self?.delegate?.rewriteAgain() }
        }, for: .touchUpInside)
        for _ in 0..<3 {
            let v = UIView()
            v.layer.cornerRadius = 12
            skeletons.append(v)
            addSubview(v)
        }
        for v in [close, again, tabScroll, languages, scroll, message, retry] as [UIView] { addSubview(v) }
        restyle()
        showOnly(scroll)
    }

    required init?(coder: NSCoder) { fatalError("Not used") }

    private func restyle() {
        close.tintColor = theme.text
        again.tintColor = theme.text
        message.textColor = theme.text
        retry.backgroundColor = theme.accent
        retry.setTitleColor(theme.onAccent, for: .normal)
        for v in skeletons { v.backgroundColor = theme.key }
        buildTabs()
        buildLanguages()
        buildCards()
    }

    private func buildTabs() {
        for v in tabs.arrangedSubviews { v.removeFromSuperview() }
        for t in Tone.allCases {
            let on = t == tone
            let b = UIButton(type: .system)
            b.setTitle(t == .corrected && heard != nil ? "As spoken" : t.label, for: .normal)
            b.setTitleColor(on ? theme.accent : theme.dim, for: .normal)
            b.titleLabel?.font = .systemFont(ofSize: 14, weight: on ? .semibold : .regular)
            b.widthAnchor.constraint(equalToConstant: b.intrinsicContentSize.width + 16).isActive = true
            b.backgroundColor = on ? theme.accent.withAlphaComponent(0.16) : .clear
            b.layer.cornerRadius = 15
            b.accessibilityTraits = on ? [.button, .selected] : .button
            b.addAction(UIAction { [weak self] _ in
                self?.tone = t
                self?.buildTabs()
                self?.buildCards()
            }, for: .touchUpInside)
            tabs.addArrangedSubview(b)
        }
        setNeedsLayout()
    }

    /// After speaking, the same message can be had in any of the four languages with one tap.
    private func buildLanguages() {
        for v in languages.arrangedSubviews { v.removeFromSuperview() }
        languages.isHidden = (heard ?? "").isEmpty
        for l in Language.allCases {
            let on = l.rawValue.lowercased() == language.lowercased()
            let b = UIButton(type: .system)
            b.setTitle(l.native, for: .normal)
            b.setTitleColor(on ? theme.onAccent : theme.text, for: .normal)
            b.titleLabel?.font = .systemFont(ofSize: 14)
            b.backgroundColor = on ? theme.accent : theme.special
            b.layer.cornerRadius = 10
            b.accessibilityLabel = l.rawValue
            b.accessibilityTraits = on ? [.button, .selected] : .button
            b.addAction(UIAction { [weak self] _ in if !on { self?.delegate?.write(in: l) } }, for: .touchUpInside)
            languages.addArrangedSubview(b)
        }
    }

    private func buildCards() {
        for v in cards.arrangedSubviews { v.removeFromSuperview() }
        for text in options[tone] ?? [] {
            let card = CardButton(text, theme)
            card.addAction(UIAction { [weak self] _ in self?.delegate?.use(text) }, for: .touchUpInside)
            cards.addArrangedSubview(card)
        }
        let said = heard ?? ""
        if !said.isEmpty || !note.isEmpty {
            heardLabel.text = note.isEmpty ? "Heard: " + said : note
            heardLabel.textColor = note.isEmpty ? theme.dim : .systemRed
            cards.addArrangedSubview(heardLabel)
        }
        scroll.setContentOffset(.zero, animated: false)
        setNeedsLayout()
    }

    private func showOnly(_ v: UIView?) {
        scroll.isHidden = v !== scroll
        message.isHidden = v !== message
        retry.isHidden = v !== message || button == nil
        for s in skeletons {
            s.isHidden = v != nil
            s.layer.removeAllAnimations()
            s.alpha = 1
        }
    }

    /// Switches between the typed and the spoken layout; nil means typed.
    private func setHeard(_ text: String?) {
        heard = text
        buildTabs()
        buildLanguages()
    }

    func showLoading(spoken: Bool = false) {
        if !spoken {
            setHeard(nil)
        } else if heard == nil {
            language = ""
            setHeard("")
        }
        again.isEnabled = false
        showOnly(nil)
        for (i, s) in skeletons.enumerated() {
            UIView.animate(withDuration: 0.7, delay: Double(i) * 0.12, options: [.repeat, .autoreverse, .allowUserInteraction], animations: { s.alpha = 0.4 }, completion: nil)
        }
    }

    /// `heard` and `language` are given when the message was spoken. `note` reports a problem under the cards.
    func show(_ o: [Tone: [String]], heard: String? = nil, language: String = "", note: String = "") {
        options = o
        self.language = language
        self.note = note
        again.isEnabled = true
        setHeard(heard)
        buildCards()
        showOnly(scroll)
    }

    func show(message text: String, button: Button?) {
        message.text = text
        self.button = button
        retry.setTitle(button == .speak ? "Speak again" : "Try again", for: .normal)
        again.isEnabled = button == .retry
        languages.isHidden = true
        showOnly(message)
        setNeedsLayout()
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        let w = bounds.width
        close.frame = CGRect(x: 2, y: 0, width: 44, height: 44)
        again.frame = CGRect(x: w - 46, y: 0, width: 44, height: 44)
        tabScroll.frame = CGRect(x: 46, y: 0, width: w - 92, height: 44)
        let size = tabs.systemLayoutSizeFitting(UIView.layoutFittingCompressedSize)
        tabs.frame = CGRect(x: 0, y: 7, width: size.width, height: 30)
        tabScroll.contentSize = CGSize(width: size.width, height: 44)
        languages.frame = CGRect(x: 8, y: 46, width: w - 16, height: 36)
        let top: CGFloat = languages.isHidden ? 46 : 88
        let body = CGRect(x: 0, y: top, width: w, height: bounds.height - top)
        scroll.frame = body
        let fit = CGSize(width: w - 16, height: UIView.layoutFittingCompressedSize.height)
        let h = cards.systemLayoutSizeFitting(fit, withHorizontalFittingPriority: .required, verticalFittingPriority: .fittingSizeLevel).height
        cards.frame = CGRect(x: 8, y: 2, width: w - 16, height: h)
        scroll.contentSize = CGSize(width: w, height: h + 10)
        for (i, s) in skeletons.enumerated() { s.frame = CGRect(x: 8, y: top + 2 + CGFloat(i) * 64, width: w - 16, height: 56) }
        let m = message.sizeThatFits(CGSize(width: w - 56, height: 200))
        let total = m.height + (button != nil ? 56 : 0)
        message.frame = CGRect(x: 28, y: body.midY - total / 2, width: w - 56, height: m.height)
        retry.frame = CGRect(x: w / 2 - 60, y: message.frame.maxY + 16, width: 120, height: 40)
    }
}

private final class CardButton: UIControl {
    private let normal: UIColor
    private let pressed: UIColor

    init(_ text: String, _ theme: Theme) {
        normal = theme.key
        pressed = theme.keyPressed
        super.init(frame: .zero)
        let label = UILabel()
        label.text = text
        label.numberOfLines = 0
        label.font = .systemFont(ofSize: 16)
        label.textColor = theme.text
        label.translatesAutoresizingMaskIntoConstraints = false
        addSubview(label)
        backgroundColor = normal
        layer.cornerRadius = 12
        isAccessibilityElement = true
        accessibilityLabel = text
        accessibilityTraits = .button
        NSLayoutConstraint.activate([
            label.topAnchor.constraint(equalTo: topAnchor, constant: 12),
            label.bottomAnchor.constraint(equalTo: bottomAnchor, constant: -12),
            label.leadingAnchor.constraint(equalTo: leadingAnchor, constant: 14),
            label.trailingAnchor.constraint(equalTo: trailingAnchor, constant: -14)
        ])
    }

    required init?(coder: NSCoder) { fatalError("Not used") }

    override var isHighlighted: Bool { didSet { backgroundColor = isHighlighted ? pressed : normal } }
}
