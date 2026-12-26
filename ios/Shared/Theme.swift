import UIKit

struct Theme {
    let dark: Bool
    let key: UIColor
    let keyPressed: UIColor
    let special: UIColor
    let text: UIColor
    let dim: UIColor
    let popup: UIColor
    let accent: UIColor
    let onAccent: UIColor
    let line: UIColor

    private static func hex(_ v: Int, _ alpha: CGFloat = 1) -> UIColor {
        UIColor(red: CGFloat(v >> 16 & 255) / 255, green: CGFloat(v >> 8 & 255) / 255, blue: CGFloat(v & 255) / 255, alpha: alpha)
    }

    // The background stays clear so the keyboard sits on the system's own keyboard material.
    static let darkTheme = Theme(
        dark: true, key: hex(0xFFFFFF, 0.2), keyPressed: hex(0xFFFFFF, 0.36), special: hex(0xFFFFFF, 0.1), text: hex(0xFFFFFF),
        dim: hex(0xFFFFFF, 0.55), popup: hex(0x55585E), accent: hex(0x6FD3B5), onAccent: hex(0x06281F), line: hex(0xFFFFFF, 0.16)
    )
    static let lightTheme = Theme(
        dark: false, key: hex(0xFFFFFF), keyPressed: hex(0xC4CAD1), special: hex(0xA9B0BA, 0.75), text: hex(0x111315),
        dim: hex(0x3C434B, 0.7), popup: hex(0xFFFFFF), accent: hex(0x0B7A5E), onAccent: hex(0xFFFFFF), line: hex(0x000000, 0.14)
    )
    static let brand = UIColor { $0.userInterfaceStyle == .dark ? hex(0x6FD3B5) : hex(0x0B7A5E) }
}
