import Foundation

/// How the keyboard and the app talk while a message is being spoken.
///
/// iOS never lets a keyboard use the microphone, so the app records, also while it is in the background,
/// and the keyboard shows the progress and says when to stop. Everything passes through small files in
/// the App Group: `state` is written by the app, `command` by the keyboard.
enum VoiceLink {
    enum Phase: String, Codable { case recording, paused, finished }
    enum Command: String { case finish, cancel }

    struct State: Codable {
        var phase: Phase
        var seconds: Double
        var level: Float
        var peak: Float
        /// When the app last wrote this. An old time means the app is no longer running.
        var updated: Date
        /// Set by the app from its rows of readings, so the keyboard can draw the same wave.
        var wave: [Float]
    }

    /// Keeps the request small enough for a keyboard's tight memory limit.
    static let limit: TimeInterval = 15 * 60
    /// Quieter than this for the whole recording means the microphone picked up nothing.
    static let silent: Float = 0.012
    static let url = URL(string: "retype://speak")!
    static let mimeType = "audio/m4a"

    private static let folder: URL? = {
        #if canImport(ObjectiveC)
        return FileManager.default.containerURL(forSecurityApplicationGroupIdentifier: Settings.group)
        #else
        return FileManager.default.temporaryDirectory
        #endif
    }()

    private static func file(_ name: String) -> URL? { folder?.appendingPathComponent(name) }
    static var audio: URL? { file("voice.m4a") }

    static func write(_ s: State) {
        guard let f = file("voice-state.json"), let d = try? JSONEncoder().encode(s) else { return }
        try? d.write(to: f, options: .atomic)
    }

    static func read() -> State? {
        guard let f = file("voice-state.json"), let d = try? Data(contentsOf: f) else { return nil }
        return try? JSONDecoder().decode(State.self, from: d)
    }

    /// The state, unless the app stopped updating it: a dead app must not look like a live recording.
    static func live() -> State? {
        guard let s = read() else { return nil }
        let age = Date().timeIntervalSince(s.updated)
        return age < (s.phase == .finished ? 30 * 60 : 4) ? s : nil
    }

    static func send(_ c: Command) {
        guard let f = file("voice-command") else { return }
        try? Data(c.rawValue.utf8).write(to: f, options: .atomic)
    }

    static func takeCommand() -> Command? {
        guard let f = file("voice-command"), let d = try? Data(contentsOf: f) else { return nil }
        try? FileManager.default.removeItem(at: f)
        return Command(rawValue: String(decoding: d, as: UTF8.self))
    }

    /// Removes the recording and everything about it.
    static func clear() {
        for name in ["voice-state.json", "voice-command", "voice.m4a"] {
            if let f = file(name) { try? FileManager.default.removeItem(at: f) }
        }
    }
}
