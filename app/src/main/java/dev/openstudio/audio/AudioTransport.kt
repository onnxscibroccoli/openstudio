package dev.openstudio.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import dev.openstudio.shizuku.ShizukuBridgeManager

enum class TransportMode { AUTO, SHIZUKU, SCO }

interface AudioTransport {
    val id: String
    val sampleRate: Int
    fun startBidirectionalStream(): Boolean
    fun readDownlinkPcm(dst: ByteArray): Int
    fun writeUplinkPcm(src: ByteArray): Int
    fun stopStream()
}

object AudioTransportFactory {
    fun open(context: Context, mode: TransportMode, sampleRate: Int = 8000): AudioTransport {
        val candidates = when (mode) {
            TransportMode.SHIZUKU -> listOf(ShizukuHalTransport(sampleRate), AcousticLoopbackTransport(sampleRate))
            TransportMode.SCO -> listOf(BluetoothScoLoopbackTransport(context, sampleRate), AcousticLoopbackTransport(sampleRate))
            TransportMode.AUTO -> listOf(
                ShizukuHalTransport(sampleRate),
                BluetoothScoLoopbackTransport(context, sampleRate),
                AcousticLoopbackTransport(sampleRate),
            )
        }
        for (transport in candidates) {
            if (transport.startBidirectionalStream()) return transport
            transport.stopStream()
        }
        val fallback = AcousticLoopbackTransport(sampleRate)
        fallback.startBidirectionalStream()
        return fallback
    }
}

class ShizukuHalTransport(override val sampleRate: Int) : AudioTransport {
    override val id: String = "shizuku"
    private val bridge get() = ShizukuBridgeManager.service()

    override fun startBidirectionalStream(): Boolean {
        val remote = bridge ?: return false
        ShizukuBridgeManager.allowCapture()
        return try {
            remote.openStreams(sampleRate, true, true) == 0
        } catch (_: Throwable) {
            false
        }
    }

    override fun readDownlinkPcm(dst: ByteArray): Int {
        val remote = bridge ?: return 0
        val chunk = try {
            remote.readDownlink(dst.size) ?: return 0
        } catch (_: Throwable) {
            return 0
        }
        val n = minOf(dst.size, chunk.size)
        if (n > 0) System.arraycopy(chunk, 0, dst, 0, n)
        return n
    }

    override fun writeUplinkPcm(src: ByteArray): Int {
        val remote = bridge ?: return 0
        return try {
            remote.writeUplink(src)
        } catch (_: Throwable) {
            0
        }
    }

    override fun stopStream() {
        try {
            bridge?.closeStreams()
        } catch (_: Throwable) {
        }
    }
}

class AcousticLoopbackTransport(override val sampleRate: Int) : AudioTransport {
    override val id: String = "acoustic"
    private var record: AudioRecord? = null
    private var track: AudioTrack? = null

    override fun startBidirectionalStream(): Boolean {
        val min = AudioRecord.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (min <= 0) return false
        val rec = AudioRecord(
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            min * 2,
        )
        if (rec.state != AudioRecord.STATE_INITIALIZED) {
            rec.release()
            return false
        }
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
            rec.release()
            play.release()
            return false
        }
        rec.startRecording()
        play.play()
        record = rec
        track = play
        return true
    }

    override fun readDownlinkPcm(dst: ByteArray): Int {
        val rec = record ?: return 0
        return rec.read(dst, 0, dst.size).coerceAtLeast(0)
    }

    override fun writeUplinkPcm(src: ByteArray): Int {
        val play = track ?: return 0
        return play.write(src, 0, src.size).coerceAtLeast(0)
    }

    override fun stopStream() {
        record?.runCatching {
            stop()
            release()
        }
        track?.runCatching {
            stop()
            release()
        }
        record = null
        track = null
    }
}

fun ByteArray.toShorts(length: Int = size): ShortArray {
    val n = length / 2
    val out = ShortArray(n)
    for (i in 0 until n) {
        val lo = this[i * 2].toInt() and 0xff
        val hi = this[i * 2 + 1].toInt()
        out[i] = ((hi shl 8) or lo).toShort()
    }
    return out
}

fun ShortArray.toPcmBytes(): ByteArray {
    val out = ByteArray(size * 2)
    for (i in indices) {
        out[i * 2] = (this[i].toInt() and 0xff).toByte()
        out[i * 2 + 1] = ((this[i].toInt() shr 8) and 0xff).toByte()
    }
    return out
}

fun ShortArray.toRate(fromRate: Int, toRate: Int): ShortArray {
    if (fromRate == toRate || isEmpty()) return this
    if (fromRate == 16000 && toRate == 8000) {
        val out = ShortArray(size / 2)
        var i = 0
        while (i < out.size) {
            out[i] = this[i * 2]
            i += 1
        }
        return out
    }
    if (fromRate == 8000 && toRate == 16000) {
        val out = ShortArray(size * 2)
        for (i in indices) {
            out[i * 2] = this[i]
            out[i * 2 + 1] = this[i]
        }
        return out
    }
    return this
}
