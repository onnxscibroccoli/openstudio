package dev.openstudio.shizuku

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import dev.openstudio.bridge.IAudioBridgeService
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Shizuku UserService running as shell (uid 2000).
 *
 * Privileged cellular audio is obtained the same way JemRec's shell daemon and
 * ShizuCallRecorder do: open AudioRecord with AudioSource.VOICE_CALL (or
 * VOICE_DOWNLINK). The shell package holds CAPTURE_AUDIO_OUTPUT and related
 * permissions that ordinary apps do not. Shizuku is the existing bootstrap;
 * no separate ADB self-pairing is required.
 *
 * Uplink injection uses AudioTrack with USAGE_VOICE_COMMUNICATION so greetings
 * and PBX media can be played into the call path (answering-machine style).
 */
class PrivilegedAudioService : IAudioBridgeService.Stub {
    private var appContext: Context? = null

    constructor() : super()
    constructor(context: Context) : super() {
        appContext = context.applicationContext
    }

    private val running = AtomicBoolean(false)
    private var record: AudioRecord? = null
    private var track: AudioTrack? = null
    private var reader: Thread? = null
    private val ring = ByteArray(64 * 1024)
    private var writePos = 0
    private var readPos = 0
    private var available = 0
    private var error: String = ""

    override fun openStreams(sampleRate: Int, downlink: Boolean, uplink: Boolean): Int {
        closeStreams()
        val min = AudioRecord.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (min <= 0) {
            error = "No buffer size for $sampleRate"
            return -1
        }
        if (downlink) {
            val rec = openRecord(sampleRate, min)
            if (rec == null) return -1
            record = rec
            running.set(true)
            reader = Thread {
                val buf = ByteArray(min)
                while (running.get()) {
                    val n = rec.read(buf, 0, buf.size)
                    if (n > 0) writeRing(buf, n)
                }
            }.also { it.name = "openstudio-downlink"; it.start() }
        }
        if (uplink) {
            val play = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build(),
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(sampleRate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build(),
                )
                .setBufferSizeInBytes(min * 2)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
            if (play.state != AudioTrack.STATE_INITIALIZED) {
                error = "Uplink track failed"
                closeStreams()
                return -1
            }
            play.play()
            track = play
        }
        return 0
    }

    override fun readDownlink(maxBytes: Int): ByteArray {
        if (maxBytes <= 0) return ByteArray(0)
        synchronized(ring) {
            val n = minOf(maxBytes, available)
            if (n <= 0) return ByteArray(0)
            val out = ByteArray(n)
            for (i in 0 until n) {
                out[i] = ring[readPos]
                readPos = (readPos + 1) % ring.size
            }
            available -= n
            return out
        }
    }

    override fun writeUplink(pcm: ByteArray): Int {
        val play = track ?: return 0
        return play.write(pcm, 0, pcm.size).coerceAtLeast(0)
    }

    override fun closeStreams() {
        running.set(false)
        reader?.join(300)
        reader = null
        record?.runCatching { stop(); release() }
        track?.runCatching { stop(); release() }
        record = null
        track = null
        synchronized(ring) {
            readPos = 0
            writePos = 0
            available = 0
        }
    }

    override fun forceCommunicationRoute(forceUse: Int): Int {
        return try {
            val cls = Class.forName("android.media.AudioSystem")
            val method = cls.getDeclaredMethod("setForceUse", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType)
            method.invoke(null, FOR_COMMUNICATION, forceUse)
            0
        } catch (t: Throwable) {
            error = t.message ?: "setForceUse failed"
            -1
        }
    }

    override fun allowCapture(packageName: String): Int {
        if (!packageName.matches(Regex("[A-Za-z0-9_.]+"))) {
            error = "Rejected package name"
            return -1
        }
        return try {
            val ops = listOf("CAPTURE_AUDIO_OUTPUT", "RECORD_AUDIO")
            var code = 0
            for (op in ops) {
                val proc = ProcessBuilder("appops", "set", packageName, op, "allow")
                    .redirectErrorStream(true)
                    .start()
                val exited = proc.waitFor()
                if (exited != 0) {
                    code = exited
                    error = proc.inputStream.bufferedReader().readText().ifBlank { "appops $op exit $exited" }
                }
            }
            code
        } catch (t: Throwable) {
            error = t.message ?: "appops failed"
            -1
        }
    }

    override fun lastError(): String = error

    /**
     * Prefer VOICE_CALL (both sides, JemRec / ShizuCallRecorder pattern).
     * Fall back to VOICE_DOWNLINK then MIC. All attempted under shell privileges.
     */
    private fun openRecord(sampleRate: Int, min: Int): AudioRecord? {
        val sources = intArrayOf(
            MediaRecorder.AudioSource.VOICE_CALL,      // both sides; primary (JemRec)
            MediaRecorder.AudioSource.VOICE_DOWNLINK,  // far-end only
            MediaRecorder.AudioSource.MIC,
        )
        for (source in sources) {
            val rec = try {
                AudioRecord(source, sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, min * 2)
            } catch (_: Throwable) {
                null
            } ?: continue
            if (rec.state != AudioRecord.STATE_INITIALIZED) {
                rec.release()
                continue
            }
            try {
                rec.startRecording()
            } catch (t: Throwable) {
                error = t.message ?: "record start failed"
                rec.release()
                continue
            }
            if (rec.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                rec.release()
                continue
            }
            return rec
        }
        error = "Downlink capture was denied (VOICE_CALL / VOICE_DOWNLINK unavailable under shell)"
        return null
    }

    private fun writeRing(buf: ByteArray, n: Int) {
        synchronized(ring) {
            for (i in 0 until n) {
                ring[writePos] = buf[i]
                writePos = (writePos + 1) % ring.size
                if (available < ring.size) available += 1 else readPos = (readPos + 1) % ring.size
            }
        }
    }

    companion object {
        const val FOR_COMMUNICATION = 0
        const val FORCE_NONE = 0
        const val FORCE_SPEAKER = 1
        const val FORCE_BT_SCO = 3
    }
}
