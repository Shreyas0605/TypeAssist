import AVFoundation
import UIKit

/// Records speech until told to stop; silence never ends it. Keeps going in the background while the
/// person is back in the app they are writing in, and picks up again by itself after a phone call.
@MainActor
final class VoiceRecorder {
    static let shared = VoiceRecorder()

    var onChange: () -> Void = {}
    private(set) var state: VoiceLink.State?
    private(set) var problem: String?
    private var recorder: AVAudioRecorder?
    private var timer: Timer?
    private var observer: NSObjectProtocol?

    var isActive: Bool { recorder != nil }

    static func askPermission(_ done: @escaping @MainActor (Bool) -> Void) {
        AVAudioSession.sharedInstance().requestRecordPermission { ok in DispatchQueue.main.async { done(ok) } }
    }

    static var isAllowed: Bool { AVAudioSession.sharedInstance().recordPermission == .granted }

    func start() {
        if isActive { return }
        problem = nil
        state = nil
        VoiceLink.clear()
        VoiceRecorder.askPermission { ok in
            if ok { self.begin() } else { self.fail("Retype needs the microphone. Turn it on in Settings under Retype.") }
        }
    }

    private func begin() {
        guard !isActive else { return }
        guard let file = VoiceLink.audio else { return fail("The app and the keyboard cannot share files. Check the App Group in Xcode.") }
        do {
            let session = AVAudioSession.sharedInstance()
            try session.setCategory(.record, mode: .default, options: [])
            try session.setActive(true, options: [])
            let r = try AVAudioRecorder(url: file, settings: [
                AVFormatIDKey: Int(kAudioFormatMPEG4AAC), AVSampleRateKey: 16_000, AVNumberOfChannelsKey: 1, AVEncoderBitRateKey: 32_000
            ])
            r.isMeteringEnabled = true
            guard r.record() else { return fail("The microphone is busy. End any call or other recording and try again.") }
            recorder = r
        } catch {
            return fail("The microphone is busy. End any call or other recording and try again.")
        }
        state = VoiceLink.State(phase: .recording, seconds: 0, level: 0, peak: 0, updated: Date(), wave: [])
        observer = NotificationCenter.default.addObserver(forName: AVAudioSession.interruptionNotification, object: nil, queue: .main) { [weak self] n in
            let ended = (n.userInfo?[AVAudioSessionInterruptionTypeKey] as? UInt) == AVAudioSession.InterruptionType.ended.rawValue
            DispatchQueue.main.async { if ended { self?.resume() } }
        }
        timer = Timer.scheduledTimer(withTimeInterval: 0.1, repeats: true) { [weak self] _ in
            DispatchQueue.main.async { self?.tick() }
        }
        tick()
    }

    private func fail(_ message: String) {
        problem = message
        onChange()
    }

    private func resume() {
        try? AVAudioSession.sharedInstance().setActive(true, options: [])
        recorder?.record()
    }

    private func tick() {
        guard let r = recorder, var s = state else { return }
        switch VoiceLink.takeCommand() {
        case .finish: return finish()
        case .cancel: return cancel()
        case nil: break
        }
        r.updateMeters()
        s.level = r.isRecording ? powf(10, r.averagePower(forChannel: 0) / 20) : 0
        s.peak = max(s.peak, r.isRecording ? powf(10, r.peakPower(forChannel: 0) / 20) : 0)
        s.phase = r.isRecording ? .recording : .paused
        s.seconds = r.currentTime > 0 ? r.currentTime : s.seconds
        s.wave = Array((s.wave + [s.level]).suffix(48))
        s.updated = Date()
        state = s
        VoiceLink.write(s)
        onChange()
        if s.seconds >= VoiceLink.limit { finish() }
    }

    /// Stops and leaves the recording for the keyboard to pick up.
    func finish() {
        guard var s = state, recorder != nil else { return }
        stop()
        s.phase = .finished
        s.updated = Date()
        state = s
        VoiceLink.write(s)
        onChange()
    }

    func cancel() {
        stop()
        state = nil
        VoiceLink.clear()
        onChange()
    }

    private func stop() {
        timer?.invalidate()
        timer = nil
        recorder?.stop()
        recorder = nil
        if let o = observer { NotificationCenter.default.removeObserver(o) }
        observer = nil
        try? AVAudioSession.sharedInstance().setActive(false, options: .notifyOthersOnDeactivation)
    }
}
