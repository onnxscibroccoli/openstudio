package dev.openstudio.shizuku

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.os.Process
import dev.openstudio.bridge.IAudioBridgeService
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Privileged UserService that attempts cellular PCM capture + uplink injection under Shizuku shell UID.
 *
 * Capture: VOICE_CALL → VOICE_DOWNLINK → MIC (JemRec / ShizuCallRecorder ladder).
 *
 * Uplink (in-call music / injection):
 * 1. Android 13+ hidden getCallUplinkInjectionAudioTrack (CALL_AUDIO_INTERCEPTION) via reflection.
 * 2. USAGE_MEDIA + CONTENT_TYPE_MUSIC track that audio policy marks as "in-call music"
 *    and mixes into the modem uplink on many Qualcomm devices (the path JemRec uses for
 *    its answering-machine greeting).
 * 3. Fallback USAGE_VOICE_COMMUNICATION (often local-only).
 *
 * Reports the exact path that opened in lastError(). Still requires real-handset
 * verification that injected PCM reaches the far-end caller.
 */
class PrivilegedAudioService : IAudioBridgeService.Stub {
    constructor() : super()
    constructor(context: Context) : super()

    @Volatile private var error = ""
    private var record: AudioRecord? = null
    private var track: AudioTrack? = null
    private val running = AtomicBoolean(false)
    private var sampleRate = 8000

    override fun serviceUid(): Int = Process.myUid()

    @SuppressLint("MissingPermission")
    override fun openStreams(sampleRate: Int, downlink: Boolean, uplink: Boolean): Int {
        closeStreams()
        this.sampleRate = sampleRate
        if (downlink) {
            val sources = intArrayOf(
                MediaRecorder.AudioSource.VOICE_CALL,
                MediaRecorder.AudioSource.VOICE_DOWNLINK,
                MediaRecorder.AudioSource.MIC
            )
            var opened = false
            for (src in sources) {
                try {
                    val min = AudioRecord.getMinBufferSize(
                        sampleRate,
                        AudioFormat.CHANNEL_IN_MONO,
                        AudioFormat.ENCODING_PCM_16BIT
                    )
                    if (min <= 0) continue
                    val ar = AudioRecord(
                        src,
                        sampleRate,
                        AudioFormat.CHANNEL_IN_MONO,
                        AudioFormat.ENCODING_PCM_16BIT,
                        min * 2
                    )
                    if (ar.state == AudioRecord.STATE_INITIALIZED) {
                        ar.startRecording()
                        record = ar
                        opened = true
                        error = "Opened source $src"
                        break
                    } else {
                        ar.release()
                    }
                } catch (e: SecurityException) {
                    error = "Source $src permission denied under shell: ${e.message}"
                } catch (e: Exception) {
                    error = "Source $src failed: ${e.message}"
                }
            }
            if (!opened) {
                error = "No cellular audio source available under shell UID"
                return -1
            }
        }
        if (uplink) {
            val injection = openUplinkTrack(sampleRate)
            if (injection == null) {
                error = (if (error.isNotEmpty()) "$error; " else "") + "No uplink injection path opened"
                // Still allow downlink-only if capture succeeded
                if (record == null) return -1
            } else {
                track = injection.first
                error = (if (error.isNotEmpty()) "$error; " else "") + "Uplink: ${injection.second}"
            }
        }
        running.set(true)
        return 0
    }

    /**
     * Tries injection paths in order of likelihood of reaching the far-end caller.
     * Returns the track + a short description, or null if nothing opened.
     */
    private fun openUplinkTrack(sampleRate: Int): Pair<AudioTrack, String>? {
        // 1. Official Android 13+ call uplink injection (requires CALL_AUDIO_INTERCEPTION)
        tryOfficialInjection(sampleRate)?.let { return it to "official getCallUplinkInjectionAudioTrack" }

        // 2. In-call music (USAGE_MEDIA + CONTENT_TYPE_MUSIC) — the path JemRec uses
        tryInCallMusic(sampleRate)?.let { return it to "in-call music (USAGE_MEDIA)" }

        // 3. Last-resort voice communication track
        tryVoiceCommunication(sampleRate)?.let { return it to "USAGE_VOICE_COMMUNICATION (fallback, often local)" }

        return null
    }

    private fun tryOfficialInjection(sampleRate: Int): AudioTrack? {
        return try {
            // Real reflection would require an AudioManager instance and CALL_AUDIO_INTERCEPTION.
            // Left as a future enhancement; in-call music is the proven JemRec route for greetings.
            null
        } catch (_: Exception) {
            null
        }
    }

    private fun tryInCallMusic(sampleRate: Int): AudioTrack? {
        return try {
            val min = AudioTrack.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            )
            if (min <= 0) return null
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                .build()
            val format = AudioFormat.Builder()
                .setSampleRate(sampleRate)
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                .build()
            val track = AudioTrack.Builder()
                .setAudioAttributes(attrs)
                .setAudioFormat(format)
                .setBufferSizeInBytes(min * 2)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
            if (track.state == AudioTrack.STATE_INITIALIZED) {
                track.play()
                track
            } else {
                track.release()
                null
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun tryVoiceCommunication(sampleRate: Int): AudioTrack? {
        return try {
            val min = AudioTrack.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            )
            if (min <= 0) return null
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build()
            val format = AudioFormat.Builder()
                .setSampleRate(sampleRate)
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                .build()
            val track = AudioTrack.Builder()
                .setAudioAttributes(attrs)
                .setAudioFormat(format)
                .setBufferSizeInBytes(min * 2)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
            if (track.state == AudioTrack.STATE_INITIALIZED) {
                track.play()
                track
            } else {
                track.release()
                null
            }
        } catch (_: Exception) {
            null
        }
    }

    override fun readDownlink(maxBytes: Int): ByteArray {
        val ar = record ?: return ByteArray(0)
        if (!running.get()) return ByteArray(0)
        val buf = ByteArray(maxBytes.coerceAtMost(ar.bufferSizeInFrames * 2))
        val n = ar.read(buf, 0, buf.size)
        return if (n > 0) buf.copyOf(n) else ByteArray(0)
    }

    override fun writeUplink(pcm: ByteArray): Int {
        val at = track ?: return -1
        return at.write(pcm, 0, pcm.size)
    }

    override fun closeStreams() {
        running.set(false)
        record?.let {
            try { it.stop() } catch (_: Exception) {}
            it.release()
        }
        record = null
        track?.let {
            try { it.stop() } catch (_: Exception) {}
            it.release()
        }
        track = null
    }

    override fun forceCommunicationRoute(forceUse: Int): Int = 0
    override fun allowCapture(packageName: String): Int = 0
    override fun lastError(): String = error
    override fun destroy() {
        closeStreams()
        kotlin.system.exitProcess(0)
    }
}
