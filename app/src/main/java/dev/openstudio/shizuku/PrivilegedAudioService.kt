package dev.openstudio.shizuku

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.os.Process
import dev.openstudio.bridge.IAudioBridgeService
import java.util.concurrent.atomic.AtomicBoolean

/** Privileged UserService that attempts cellular PCM capture under Shizuku shell UID.
 *  Prioritizes VOICE_CALL (both sides) matching JemRec / ShizuCallRecorder patterns. */
class PrivilegedAudioService : IAudioBridgeService.Stub {
    constructor() : super()
    constructor(context: Context) : super()

    @Volatile private var error = ""
    private var record: AudioRecord? = null
    private var track: AudioTrack? = null
    private val running = AtomicBoolean(false)
    private var sampleRate = 8000

    override fun serviceUid(): Int = Process.myUid()

    @SuppressLint("MissingPermission") // Runs under Shizuku shell UID which already holds the audio permissions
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
                    val min = AudioRecord.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
                    if (min <= 0) continue
                    val ar = AudioRecord(src, sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, min * 2)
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
            try {
                val min = AudioTrack.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
                val at = AudioTrack.Builder()
                    .setAudioAttributes(android.media.AudioAttributes.Builder()
                        .setUsage(android.media.AudioAttributes.USAGE_VOICE_COMMUNICATION)
                        .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build())
                    .setAudioFormat(android.media.AudioFormat.Builder()
                        .setSampleRate(sampleRate)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build())
                    .setBufferSizeInBytes(min * 2)
                    .build()
                at.play()
                track = at
            } catch (e: Exception) {
                error = "Uplink AudioTrack failed: ${e.message}"
            }
        }
        running.set(true)
        return 0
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

    override fun forceCommunicationRoute(forceUse: Int): Int = 0 // Documented routing preferred; no-op here
    override fun allowCapture(packageName: String): Int = 0
    override fun lastError(): String = error
    override fun destroy() { closeStreams(); kotlin.system.exitProcess(0) }
}
