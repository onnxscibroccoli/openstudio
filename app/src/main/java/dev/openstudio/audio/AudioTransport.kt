package dev.openstudio.audio

import android.content.Context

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
    const val cellularSupported = false
    const val cellularUnavailableReason = "Cellular audio bridge unavailable: no verified modem uplink transport. Calls stay with the phone app."

    fun open(context: Context, mode: TransportMode, sampleRate: Int = 8000): AudioTransport {
        // Neither a headset microphone nor AudioTrack proves cellular duplex capability.
        // Add a verified transport before allowing the screening engine to answer calls.
        throw IllegalStateException(cellularUnavailableReason)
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
