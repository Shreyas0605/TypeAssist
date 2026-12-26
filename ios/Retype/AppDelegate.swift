import UIKit

@main
final class AppDelegate: UIResponder, UIApplicationDelegate {
    func application(_ application: UIApplication, configurationForConnecting session: UISceneSession, options: UIScene.ConnectionOptions) -> UISceneConfiguration {
        UISceneConfiguration(name: "Default", sessionRole: session.role)
    }
}

final class SceneDelegate: UIResponder, UIWindowSceneDelegate {
    var window: UIWindow?

    func scene(_ scene: UIScene, willConnectTo session: UISceneSession, options connectionOptions: UIScene.ConnectionOptions) {
        guard let scene = scene as? UIWindowScene else { return }
        let w = UIWindow(windowScene: scene)
        w.tintColor = Theme.brand
        w.rootViewController = RootController()
        window = w
        RootController.applyLook(to: w)
        w.makeKeyAndVisible()
        if connectionOptions.urlContexts.contains(where: { $0.url.host == "speak" }) { DispatchQueue.main.async { self.speak() } }
    }

    func scene(_ scene: UIScene, openURLContexts contexts: Set<UIOpenURLContext>) {
        if contexts.contains(where: { $0.url.host == "speak" }) { speak() }
    }

    private func speak() {
        guard let root = window?.rootViewController else { return }
        // A recording that is still running is simply shown again.
        if root.presentedViewController is SpeakController && VoiceRecorder.shared.isActive { return }
        let open = { root.present(SpeakController(), animated: false, completion: nil) }
        if root.presentedViewController == nil { open() } else { root.dismiss(animated: false, completion: open) }
    }
}

final class RootController: UITabBarController {
    override func viewDidLoad() {
        super.viewDidLoad()
        func tab(_ c: UIViewController, _ title: String, _ icon: String) -> UIViewController {
            c.title = title
            let n = UINavigationController(rootViewController: c)
            n.navigationBar.prefersLargeTitles = true
            n.tabBarItem = UITabBarItem(title: title, image: UIImage(systemName: icon), selectedImage: nil)
            return n
        }
        viewControllers = [
            tab(SetupController(), "Set up", "checkmark.circle"),
            tab(AiController(), "AI", "sparkles"),
            tab(TypingController(), "Typing", "keyboard")
        ]
    }

    static func applyLook(to window: UIWindow?) {
        switch Settings.shared.look {
        case .system: window?.overrideUserInterfaceStyle = .unspecified
        case .light: window?.overrideUserInterfaceStyle = .light
        case .dark: window?.overrideUserInterfaceStyle = .dark
        }
    }
}
