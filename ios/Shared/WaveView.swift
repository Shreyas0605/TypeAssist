import UIKit

/// A row of bars, one per reading of the microphone.
final class WaveView: UIView {
    var levels: [Float] = [] { didSet { setNeedsDisplay() } }
    var color = Theme.brand
    var rest = UIColor.tertiaryLabel
    private let count = 48

    override init(frame: CGRect) {
        super.init(frame: frame)
        backgroundColor = .clear
        contentMode = .redraw
    }

    required init?(coder: NSCoder) { fatalError("Not used") }

    override func draw(_ rect: CGRect) {
        let step = bounds.width / CGFloat(count)
        let bar = step * 0.5
        let missing = count - levels.count
        for i in 0..<count {
            // Speech is mostly quiet in absolute terms; the root makes normal talking clearly visible.
            let v = i >= missing ? CGFloat(levels[i - missing]).squareRoot() : 0
            let h = max(bar / 2, v * (bounds.height / 2 - 4))
            (v > 0.06 ? color : rest).setFill()
            let r = CGRect(x: CGFloat(i) * step + (step - bar) / 2, y: bounds.midY - h, width: bar, height: 2 * h)
            UIBezierPath(roundedRect: r, cornerRadius: bar / 2).fill()
        }
    }
}
