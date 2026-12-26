package com.retype.keyboard.ime

import android.media.MediaRecorder
import android.os.SystemClock
import java.io.File

/**
 * Records speech until told to stop; silence never ends it. If the keyboard closes or a call comes in,
 * the recording is paused and carries on in a new piece. The pieces are AAC-ADTS, which can simply be
 * joined end to end.
 */
class VoiceRecorder(private val folder: File) {
    private val pieces = ArrayList<File>()
    private var recorder: MediaRecorder? = null
    private var startedAt = 0L
    private var before = 0L

    /** Loudest moment so far, 0 to 1. Tells real speech from a covered or muted microphone. */
    var peak = 0f
        private set

    val isRecording get() = recorder != null
    val isEmpty get() = pieces.isEmpty()
    val millis get() = before + if (recorder != null) SystemClock.elapsedRealtime() - startedAt else 0

    /** Starts, or carries on after [pause]. Returns false if the microphone is not available. */
    fun start(): Boolean {
        if (recorder != null) return true
        folder.mkdirs()
        val file = File(folder, "piece${pieces.size}.aac")
        @Suppress("DEPRECATION")
        val r = MediaRecorder()
        return try {
            r.setAudioSource(MediaRecorder.AudioSource.VOICE_RECOGNITION)
            r.setOutputFormat(MediaRecorder.OutputFormat.AAC_ADTS)
            r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            r.setAudioChannels(1)
            r.setAudioSamplingRate(16_000)
            r.setAudioEncodingBitRate(32_000)
            r.setOutputFile(file.path)
            r.prepare()
            r.start()
            recorder = r
            pieces.add(file)
            startedAt = SystemClock.elapsedRealtime()
            true
        } catch (_: Exception) {
            r.release()
            file.delete()
            false
        }
    }

    /** How loud it is right now, 0 to 1. */
    fun level(): Float {
        val v = try { (recorder?.maxAmplitude ?: 0) / 32767f } catch (_: IllegalStateException) { 0f }
        if (v > peak) peak = v
        return v
    }

    fun pause() {
        val r = recorder ?: return
        level()
        before = millis
        recorder = null
        try {
            r.stop()
        } catch (_: RuntimeException) {
            pieces.removeAt(pieces.size - 1).delete() // Stopped before any sound was captured.
        }
        r.release()
    }

    /** Stops and returns everything recorded, or null if there is nothing. */
    fun finish(): ByteArray? {
        pause()
        val size = pieces.sumOf { it.length().toInt() }
        if (size == 0) return null
        val all = ByteArray(size)
        var at = 0
        for (p in pieces) {
            val b = p.readBytes()
            b.copyInto(all, at)
            at += b.size
        }
        return all
    }

    fun discard() {
        pause()
        pieces.clear()
        folder.deleteRecursively()
        before = 0
        peak = 0f
    }

    companion object {
        /** Keeps a recording comfortably inside Gemini's 20 MB request limit. */
        const val LIMIT_MILLIS = 30 * 60_000L

        /** Quieter than this for the whole recording means the microphone picked up nothing. */
        const val SILENT = 0.012f
    }
}
