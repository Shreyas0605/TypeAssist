import UIKit

@MainActor
protocol KeysViewDelegate: AnyObject {
    func keyDown(_ key: Key)
    func typed(_ text: String)
    func pressed(_ key: Key)
    /// `count` rises while delete is held, so the receiver can speed up.
    func deletePressed(_ count: Int)
    func moveCursor(_ steps: Int)
    func swiped(_ path: [SwipeDecoder.Point])
}

/// Draws the keys and turns touches into key presses, long presses, repeats and swipes.
final class KeysView: UIView {
    enum Shift { case off, on, locked }

    weak var delegate: KeysViewDelegate?
    weak var popup: PopupView?
    var theme = Theme.darkTheme { didSet { setNeedsDisplay() } }
    var shift = Shift.off { didSet { if shift != oldValue { setNeedsDisplay() } } }
    var enterLabel = "return" { didSet { setNeedsDisplay() } }
    var enterStands = false { didSet { setNeedsDisplay() } }
    var swipeEnabled = true
    var previewEnabled = true
    private(set) var page = Page.letters
    private var rows: [[Key]] = []
    private var touches: [Finger] = []
    private var lastShiftTap: TimeInterval = 0

    override init(frame: CGRect) {
        super.init(frame: frame)
        backgroundColor = .clear
        isMultipleTouchEnabled = true
        contentMode = .redraw
    }

    required init?(coder: NSCoder) { fatalError("Not used") }

    func show(_ page: Page, numbers: Bool, globe: Bool) {
        cancelTouches()
        self.page = page
        rows = KeyLayouts.rows(page, numbers: numbers, globe: globe)
        setNeedsLayout()
        setNeedsDisplay()
    }

    var rowCount: Int { rows.count }
    var globeFrame: CGRect? { rows.joined().first { $0.kind == .globe }?.frame }

    override func layoutSubviews() {
        super.layoutSubviews()
        place()
    }

    private func place() {
        guard !rows.isEmpty, bounds.width > 0 else { return }
        let side: CGFloat = 3
        let unit = (bounds.width - 2 * side) / (page == .numbers ? 3 : 10)
        let h = bounds.height / CGFloat(rows.count)
        for (r, row) in rows.enumerated() {
            let total = row.reduce(CGFloat(0)) { $0 + $1.weight }
            var x = side + (bounds.width - 2 * side - total * unit) / 2
            for k in row {
                k.frame = CGRect(x: x, y: CGFloat(r) * h, width: k.weight * unit, height: h)
                x += k.weight * unit
            }
        }
    }

    // MARK: Drawing

    override func draw(_ rect: CGRect) {
        for row in rows { for k in row { draw(k) } }
        if let t = touches.first(where: { $0.swiping }), t.points.count > 1 {
            let path = UIBezierPath()
            let tail = t.points.suffix(40)
            path.move(to: tail.first!)
            for p in tail.dropFirst() { path.addLine(to: p) }
            path.lineWidth = 6
            path.lineCapStyle = .round
            path.lineJoinStyle = .round
            theme.accent.withAlphaComponent(0.7).setStroke()
            path.stroke()
        }
    }

    private func draw(_ k: Key) {
        if k.kind == .globe { return } // A real button sits here, because iOS needs its touch events.
        let r = k.frame.insetBy(dx: 3, dy: 5)
        let held = touches.contains { $0.key === k && !$0.swiping }
        let accent = k.kind == .enter && enterStands
        let fill: UIColor
        switch k.kind {
        case .text, .space: fill = held ? theme.keyPressed : theme.key
        case .shift: fill = shift == .off ? theme.special : theme.key
        case .emoji: fill = .clear
        default: fill = accent ? theme.accent : held ? theme.keyPressed : theme.special
        }
        if !theme.dark && k.kind != .emoji {
            UIColor(white: 0, alpha: 0.25).setFill()
            UIBezierPath(roundedRect: r.offsetBy(dx: 0, dy: 1), cornerRadius: 7).fill()
        }
        fill.setFill()
        UIBezierPath(roundedRect: r, cornerRadius: 7).fill()

        let color = accent ? theme.onAccent : theme.text
        switch k.kind {
        case .shift: symbol(shift == .off ? "shift" : shift == .on ? "shift.fill" : "capslock.fill", in: r, color)
        case .delete: symbol("delete.left", in: r, color)
        case .emoji: symbol("face.smiling", in: r, color)
        case .enter: text(enterLabel, in: r, 16, color)
        case .space: text("space", in: r, 16, color)
        case .text: text(shown(k), in: r, k.isLetter ? 23 : 21, color)
        default: text(k.label, in: r, 16, color)
        }
        if !k.hint.isEmpty {
            text(k.hint, in: CGRect(x: r.maxX - 13, y: r.minY + 1, width: 12, height: 13), 10, theme.dim)
        }
    }

    private func text(_ s: String, in r: CGRect, _ size: CGFloat, _ color: UIColor) {
        let attributes: [NSAttributedString.Key: Any] = [.font: UIFont.systemFont(ofSize: size), .foregroundColor: color]
        let a = NSAttributedString(string: s, attributes: attributes)
        let z = a.size()
        a.draw(at: CGPoint(x: r.midX - z.width / 2, y: r.midY - z.height / 2))
    }

    private func symbol(_ name: String, in r: CGRect, _ color: UIColor) {
        let config = UIImage.SymbolConfiguration(pointSize: 18, weight: .regular)
        guard let i = UIImage(systemName: name, withConfiguration: config)?.withTintColor(color, renderingMode: .alwaysOriginal) else { return }
        i.draw(at: CGPoint(x: r.midX - i.size.width / 2, y: r.midY - i.size.height / 2))
    }

    private func shown(_ k: Key) -> String { k.isLetter && shift != .off ? k.label.uppercased() : k.label }

    // MARK: Touch

    private final class Finger {
        let touch: UITouch
        var key: Key
        let start: CGPoint
        var points: [CGPoint] = []
        var swiping = false
        var consumed = false
        var movingCursor = false
        var anchor: CGFloat
        var popup = false
        var timer: Timer?
        var repeats = 0

        init(_ touch: UITouch, _ key: Key, _ start: CGPoint) {
            self.touch = touch
            self.key = key
            self.start = start
            anchor = start.x
        }
    }

    /// Every point belongs to some key: gaps go to the nearest one.
    private func key(at p: CGPoint) -> Key? {
        guard !rows.isEmpty, bounds.height > 0 else { return nil }
        let r = min(max(Int(p.y / (bounds.height / CGFloat(rows.count))), 0), rows.count - 1)
        func gap(_ k: Key) -> CGFloat { max(k.frame.minX - p.x, p.x - k.frame.maxX, 0) }
        return rows[r].min { gap($0) < gap($1) }
    }

    override func touchesBegan(_ new: Set<UITouch>, with event: UIEvent?) {
        for touch in new {
            let p = touch.location(in: self)
            guard let k = key(at: p) else { continue }
            // Fast typists press the next key before lifting the last: finish the earlier one first.
            for f in touches where f.key.kind != .shift { finish(f) }
            let f = Finger(touch, k, p)
            touches.append(f)
            delegate?.keyDown(k)
            switch k.kind {
            case .shift:
                let double = touch.timestamp - lastShiftTap < 0.32
                lastShiftTap = double ? 0 : touch.timestamp
                shift = double ? .locked : shift == .off ? .on : .off
                f.consumed = true
                delegate?.pressed(k)
            case .delete:
                f.consumed = true
                delegate?.deletePressed(0)
                f.timer = Timer.scheduledTimer(withTimeInterval: 0.38, repeats: false) { [weak self, weak f] _ in
                    if let f = f { self?.repeatDelete(f) }
                }
            case .text:
                if !k.more.isEmpty {
                    f.timer = Timer.scheduledTimer(withTimeInterval: 0.33, repeats: false) { [weak self, weak f] _ in
                        if let f = f { self?.longPress(f) }
                    }
                }
                if k.isLetter && swipeEnabled && touches.count == 1 { f.points = [p] }
                if previewEnabled { popup?.preview(k, shown(k), from: self) }
            default: break
            }
        }
        setNeedsDisplay()
    }

    private func repeatDelete(_ f: Finger) {
        f.repeats += 1
        delegate?.deletePressed(f.repeats)
        f.timer = Timer.scheduledTimer(withTimeInterval: f.repeats > 22 ? 0.13 : 0.06, repeats: false) { [weak self, weak f] _ in
            if let f = f { self?.repeatDelete(f) }
        }
    }

    private func longPress(_ f: Finger) {
        f.popup = true
        f.points = []
        let options = f.key.more.map { shift != .off && $0 != "ß" ? $0.uppercased() : $0 }
        popup?.options(f.key, options, from: self, finger: f.start.x)
        setNeedsDisplay()
    }

    override func touchesMoved(_ moved: Set<UITouch>, with event: UIEvent?) {
        for touch in moved {
            guard let f = touches.first(where: { $0.touch === touch }) else { continue }
            for t in event?.coalescedTouches(for: touch) ?? [touch] { move(f, t.location(in: self)) }
        }
    }

    private func move(_ f: Finger, _ p: CGPoint) {
        if f.popup {
            popup?.slide(p.x)
            return
        }
        if f.consumed { return }
        if f.key.kind == .space {
            if !f.movingCursor && abs(p.x - f.start.x) > 18 {
                f.movingCursor = true
                f.anchor = p.x
            }
            if f.movingCursor {
                let steps = Int((p.x - f.anchor) / 9)
                if steps != 0 {
                    delegate?.moveCursor(steps)
                    f.anchor += CGFloat(steps) * 9
                }
            }
            return
        }
        if let last = f.points.last {
            if hypot(p.x - last.x, p.y - last.y) < 2 { return }
            f.points.append(p)
            if !f.swiping && hypot(p.x - f.start.x, p.y - f.start.y) > f.key.frame.width * 0.95 && key(at: p) !== f.key {
                f.swiping = true
                f.timer?.invalidate()
                popup?.hide()
            }
            if f.swiping { setNeedsDisplay() }
            return
        }
        if !f.key.frame.insetBy(dx: -12, dy: -12).contains(p), let k = key(at: p), k !== f.key, k.kind == .text, f.key.kind == .text {
            f.timer?.invalidate()
            f.key = k
            if previewEnabled { popup?.preview(k, shown(k), from: self) }
            setNeedsDisplay()
        }
    }

    override func touchesEnded(_ ended: Set<UITouch>, with event: UIEvent?) {
        for touch in ended { if let f = touches.first(where: { $0.touch === touch }) { finish(f) } }
    }

    override func touchesCancelled(_ cancelled: Set<UITouch>, with event: UIEvent?) { cancelTouches() }

    private func finish(_ f: Finger) {
        f.timer?.invalidate()
        touches.removeAll { $0 === f }
        if f.popup {
            if let choice = popup?.choice { delegate?.typed(choice) }
        } else if f.swiping {
            delegate?.swiped(normalised(f.points))
        } else if !f.consumed && !f.movingCursor {
            if f.key.kind == .text { delegate?.typed(shown(f.key)) } else { delegate?.pressed(f.key) }
        }
        popup?.hide()
        setNeedsDisplay()
    }

    /// Points to key-widths, with (0,0) at the top left of the Q key.
    private func normalised(_ p: [CGPoint]) -> [SwipeDecoder.Point] {
        guard let q = rows.joined().first(where: { $0.label == "q" })?.frame else { return [] }
        return p.map { (Float(($0.x - q.minX) / q.width), Float(($0.y - q.minY) / q.height) * KeyGeometry.rowHeight) }
    }

    func cancelTouches() {
        for f in touches { f.timer?.invalidate() }
        touches = []
        popup?.hide()
        setNeedsDisplay()
    }

    // MARK: VoiceOver

    override var isAccessibilityElement: Bool {
        get { false }
        set {}
    }

    override var accessibilityElements: [Any]? {
        get {
            rows.joined().filter { $0.kind != .globe }.map { k -> Any in
                let e = KeyElement(accessibilityContainer: self)
                e.accessibilityLabel = k.kind == .text ? shown(k) : k.kind == .enter ? enterLabel : k.label
                e.accessibilityFrameInContainerSpace = k.frame
                e.accessibilityTraits = .keyboardKey
                e.press = { [weak self] in
                    guard let self = self else { return }
                    switch k.kind {
                    case .text: self.delegate?.typed(self.shown(k))
                    case .delete: self.delegate?.deletePressed(0)
                    case .shift:
                        self.shift = self.shift == .off ? .on : .off
                        self.delegate?.pressed(k)
                    default: self.delegate?.pressed(k)
                    }
                }
                return e
            }
        }
        set {}
    }
}

private final class KeyElement: UIAccessibilityElement {
    var press: () -> Void = {}
    override func accessibilityActivate() -> Bool {
        press()
        return true
    }
}

/// Transparent layer above the keyboard that shows the pressed letter and long-press choices.
final class PopupView: UIView {
    var theme = Theme.darkTheme
    private var labels: [String] = []
    private var selected = -1
    private var cell: CGFloat = 0
    private var box = CGRect.zero
    private var showing = false
    private var originX: CGFloat = 0

    override init(frame: CGRect) {
        super.init(frame: frame)
        backgroundColor = .clear
        isUserInteractionEnabled = false
        contentMode = .redraw
    }

    required init?(coder: NSCoder) { fatalError("Not used") }

    var choice: String? { labels.indices.contains(selected) ? labels[selected] : nil }

    func preview(_ key: Key, _ label: String, from source: UIView) {
        let f = source.convert(key.frame, to: self)
        labels = [label]
        selected = -1
        cell = max(f.width, 34) + 8
        place(CGRect(x: f.midX - cell / 2, y: f.minY - 47, width: cell, height: 48))
    }

    func options(_ key: Key, _ items: [String], from source: UIView, finger: CGFloat) {
        let f = source.convert(key.frame, to: self)
        labels = items
        selected = -1
        cell = min(40, (bounds.width - 12) / CGFloat(max(1, items.count)))
        place(CGRect(x: f.midX - cell / 2, y: f.minY - 47, width: cell * CGFloat(items.count), height: 48))
        originX = source.convert(CGPoint.zero, to: self).x
        slide(finger)
    }

    private func place(_ r: CGRect) {
        let x = min(max(r.minX, 4), max(4, bounds.width - r.width - 4))
        box = CGRect(x: x, y: max(1, r.minY), width: r.width, height: r.height)
        showing = true
        setNeedsDisplay()
    }

    func slide(_ x: CGFloat) {
        let i = min(max(Int((x + originX - box.minX) / cell), 0), labels.count - 1)
        if i != selected {
            selected = i
            setNeedsDisplay()
        }
    }

    func hide() {
        if showing {
            showing = false
            setNeedsDisplay()
        }
    }

    override func draw(_ rect: CGRect) {
        guard showing else { return }
        UIColor(white: 0, alpha: 0.25).setFill()
        UIBezierPath(roundedRect: box.offsetBy(dx: 0, dy: 1.5), cornerRadius: 9).fill()
        theme.popup.setFill()
        UIBezierPath(roundedRect: box, cornerRadius: 9).fill()
        for (i, label) in labels.enumerated() {
            let r = CGRect(x: box.minX + CGFloat(i) * cell, y: box.minY, width: cell, height: box.height)
            let on = i == selected
            if on {
                theme.accent.setFill()
                UIBezierPath(roundedRect: r.insetBy(dx: 3, dy: 3), cornerRadius: 7).fill()
            }
            let a = NSAttributedString(string: label, attributes: [
                .font: UIFont.systemFont(ofSize: selected < 0 ? 28 : 21), .foregroundColor: on ? theme.onAccent : theme.text
            ])
            let z = a.size()
            a.draw(at: CGPoint(x: r.midX - z.width / 2, y: r.midY - z.height / 2))
        }
    }
}
