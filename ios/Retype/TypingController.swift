import UIKit

final class TypingController: FormController {
    override func build() -> [Section] {
        let s = Settings.shared
        let look = UISegmentedControl(items: ["System", "Light", "Dark"])
        look.selectedSegmentIndex = s.look.rawValue
        look.addAction(UIAction { [weak self, weak look] _ in
            guard let look = look else { return }
            s.look = Settings.Look(rawValue: look.selectedSegmentIndex) ?? .system
            RootController.applyLook(to: self?.view.window)
        }, for: .valueChanged)
        return [
            Section(title: "Look", footer: nil, rows: [host(look, height: 34)]),
            Section(title: "Typing", footer: nil, rows: [
                toggle(.suggest, "Next words and completions above the keys"),
                toggle(.autocorrect, "Fix typos when you press space. Delete undoes it"),
                toggle(.swipe, "Slide through the letters of a word"),
                toggle(.learn, "Kept on this phone only"),
                toggle(.autocap, "Start sentences with a capital"),
                toggle(.doubleSpace, "Two spaces type a full stop")
            ]),
            Section(title: "Keys", footer: "Vibration needs Full Access.", rows: [
                toggle(.numbers, "Always show 1 to 0 above the letters"),
                toggle(.popup, "Show the letter above your finger"),
                toggle(.vibrate),
                toggle(.sound)
            ]),
            Section(title: nil, footer: nil, rows: [button("Forget learned words", destructive: true) { [weak self] in
                s.forgetRequests += 1
                let a = UIAlertController(title: "Learned words cleared", message: nil, preferredStyle: .alert)
                a.addAction(UIAlertAction(title: "OK", style: .default, handler: nil))
                self?.present(a, animated: true, completion: nil)
            }])
        ]
    }
}
