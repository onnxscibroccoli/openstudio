package dev.openstudio.shizuku

import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Process
import dev.openstudio.bridge.IAudioBridgeService
import java.util.concurrent.atomic.AtomicBoolean

/** Shizuku UserService: a Binder implementation, not an android.app.Service. */
class PrivilegedAudioService : IAudioBridgeService.Stub {
    constructor() : super()
    // Shizuku's context is not an Application context; do not use application APIs on it.
    constructor(context: Context) : super()

    private val running = AtomicBoolean(false)
    private var record: AudioRecord? = null
    private var reader: Thread? = null
    private val ring = ByteArray(64 * 1024)
    private var writePos = 0
    private var readPos = 0
    private var available = 0
    @Volatile private var error = ""

    override fun serviceUid(): Int = Process.myUid()

    @Synchronized
    override fun openStreams(sampleRate: Int, downlink: Boolean, uplink: Boolean): Int {
        closeStreams()
        error = ""
        // AudioTrack(USAGE_VOICE_COMMUNICATION) is playback, not modem uplink injection.
        if (uplink) return fail("Cellular uplink injection is not implemented by this transport.")
        if (!downlink || sampleRate !in setOf(8000, 16000, 48000)) return fail("Unsupported stream configuration.")
        try {
            val min = AudioRecord.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            if (min <= 0) return fail("Unsupported capture sample rate.")
            val rec = AudioRecord(MediaRecorder.AudioSource.VOICE_DOWNLINK, sampleRate,
                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, min * 2)
            record = rec
            if (rec.state != AudioRecord.STATE_INITIALIZED) {
                closeStreams()
                return fail("Cellular downlink capture is unavailable.")
            }
            rec.startRecording()
            if (rec.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                closeStreams()
                return fail("Cellular downlink capture did not start.")
            }
            running.set(true)
            reader = Thread({
                val buf = ByteArray(min)
                try {
                    while (running.get()) {
                        val n = rec.read(buf, 0, buf.size, AudioRecord.READ_NON_BLOCKING)
                        if (n < 0) {
                            error = "Downlink read failed: $n"
                            break
                        }
                        if (n > 0) writeRing(buf, n) else Thread.sleep(10)
                    }
                } catch (_: InterruptedException) {
                    // Normal shutdown.
                } catch (e: Exception) {
                    error = "Downlink read failed (${e.javaClass.simpleName})."
                } finally {
                    running.set(false)
                }
            }, "openstudio-downlink").also { it.start() }
            return 0
        } catch (e: Exception) {
            closeStreams()
            return fail("Downlink unavailable (${e.javaClass.simpleName}).")
        }
    }

    override fun readDownlink(maxBytes: Int): ByteArray = synchronized(ring) {
        val n = minOf(maxBytes.coerceIn(0, 8192), available)
        ByteArray(n).also { out ->
            for (i in out.indices) {
                out[i] = ring[readPos]
                readPos = (readPos + 1) % ring.size
            }
            available -= n
        }
    }

    override fun writeUplink(pcm: ByteArray): Int = fail("Cellular uplink injection is unavailable.")

    @Synchronized
    override fun closeStreams() {
        running.set(false)
        reader?.interrupt()
        // Non-blocking reads and a short sleep guarantee the worker can exit before release.
        try { reader?.join() } catch (_: InterruptedException) { Thread.currentThread().interrupt() }
        reader = null
        val rec = record
        record = null
        try { rec?.stop() } catch (_: Exception) { }
        finally { rec?.release() }
        synchronized(ring) { readPos = 0; writePos = 0; available = 0 }
    }

    override fun forceCommunicationRoute(forceUse: Int): Int =
        fail("Use documented AudioManager or InCallService routing APIs.")

    override fun allowCapture(packageName: String): Int =
        fail("CAPTURE_AUDIO_OUTPUT is a privileged permission; app-ops cannot grant it.")

    override fun lastError(): String = error

    override fun destroy() {
        closeStreams()
        kotlin.system.exitProcess(0)
    }

    private fun fail(message: String): Int { error = message; return -1 }

    private fun writeRing(buf: ByteArray, n: Int) = synchronized(ring) {
        for (i in 0 until n) {
            ring[writePos] = buf[i]
            writePos = (writePos + 1) % ring.size
            if (available < ring.size) available++ else readPos = (readPos + 1) % ring.size
        }
    }
}
