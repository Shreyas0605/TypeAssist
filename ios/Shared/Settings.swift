import Foundation
#if canImport(Security)
import Security
#endif

/// Settings shared by the app and the keyboard extension through an App Group.
/// The Gemini key is not kept here: it lives in the shared Keychain.
final class Settings {
    /// Set from APP_ID in Config.xcconfig, so the identifiers live in one place.
    /// AltStore renames the group when it re-signs an app and records the new name under ALTAppGroups.
    static let group: String = {
        let info = Bundle.main.infoDictionary ?? [:]
        return (info["ALTAppGroups"] as? [String])?.first ?? info["RetypeGroup"] as? String ?? "group.com.retype.app"
    }()
    static let shared = Settings()
    private let d: UserDefaults

    init(defaults: UserDefaults? = UserDefaults(suiteName: Settings.group)) { d = defaults ?? .standard }

    enum Flag: String, CaseIterable {
        case suggest, autocorrect, swipe, learn, autocap, doubleSpace, numbers, popup, vibrate, sound, english

        var isOnByDefault: Bool { self != .numbers && self != .english && self != .sound }

        var title: String {
            switch self {
            case .suggest: return "Word suggestions"
            case .autocorrect: return "Auto-correct"
            case .swipe: return "Swipe typing"
            case .learn: return "Learn my words"
            case .autocap: return "Auto-capitalise"
            case .doubleSpace: return "Double-space full stop"
            case .numbers: return "Number row"
            case .popup: return "Key preview"
            case .vibrate: return "Vibrate on key press"
            case .sound: return "Sound on key press"
            case .english: return "Always rewrite in English"
            }
        }
    }

    enum Look: Int, CaseIterable { case system, light, dark }

    subscript(_ f: Flag) -> Bool {
        get { d.object(forKey: f.rawValue) as? Bool ?? f.isOnByDefault }
        set { d.set(newValue, forKey: f.rawValue) }
    }

    var look: Look {
        get { Look(rawValue: d.integer(forKey: "look")) ?? .system }
        set { d.set(newValue.rawValue, forKey: "look") }
    }

    /// Models that passed the test, the chosen one first.
    var models: [ReadyModel] {
        get {
            (d.stringArray(forKey: "models") ?? []).compactMap { line in
                let f = line.split(separator: " ").map(String.init)
                guard f.count == 3, let style = ThinkingStyle(rawValue: f[1]), let ms = Int(f[2]) else { return nil }
                return ReadyModel(id: f[0], style: style, millis: ms)
            }
        }
        set { d.set(newValue.map { "\($0.id) \($0.style.rawValue) \($0.millis)" }, forKey: "models") }
    }

    var recentEmoji: [String] {
        get { d.stringArray(forKey: "emoji") ?? [] }
        set { d.set(Array(newValue.prefix(32)), forKey: "emoji") }
    }

    /// Bumped by the app when learned words are cleared; the keyboard then clears its own copy.
    var forgetRequests: Int {
        get { d.integer(forKey: "forget") }
        set { d.set(newValue, forKey: "forget") }
    }

    /// Set by the keyboard once it runs with Full Access, so the app can tick that step off.
    var hadFullAccess: Bool {
        get { d.bool(forKey: "fullAccess") }
        set { d.set(newValue, forKey: "fullAccess") }
    }

    #if canImport(Security)
    private var query: [String: Any] {
        [kSecClass as String: kSecClassGenericPassword, kSecAttrService as String: "retype", kSecAttrAccount as String: "gemini"]
    }

    /// Both targets list the same Keychain group first in their entitlements, so they share this item.
    var geminiKey: String {
        get {
            var q = query
            q[kSecReturnData as String] = true
            var item: CFTypeRef?
            guard SecItemCopyMatching(q as CFDictionary, &item) == errSecSuccess, let data = item as? Data else { return "" }
            return String(decoding: data, as: UTF8.self)
        }
        set {
            SecItemDelete(query as CFDictionary)
            if newValue.isEmpty { return }
            var q = query
            q[kSecValueData as String] = Data(newValue.utf8)
            q[kSecAttrAccessible as String] = kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
            SecItemAdd(q as CFDictionary, nil)
        }
    }
    #else
    var geminiKey = ""
    #endif
}
