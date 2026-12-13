package dev.openstudio.audio

import android.content.Context
import android.util.Log
import dev.openstudio.bridge.IAudioBridgeService
import dev.openstudio.shizuku.ShizukuBridgeManager

/**
 * Bidirectional cellular PCM transport backed by the Shizuku privileged service.
 *
 * Capture uses the VOICE_CALL ladder; uplink uses the in-call music / injection
 * path implemented in PrivilegedAudioService. Fails closed if the bridge is not
 * ready or the privileged service reports no usable streams.
 */
class ShizukuAudioTransport(
    override val sampleRate: Int,
    private val service: IAudioBridgeService,
) : AudioTransport {
    override val id: String = "shizuku"

    private var open = false

    override fun startBidirectionalStream(): Boolean {
        stopStream()
        return try {
            val rc = service.openStreams(sampleRate, true, true)
            open = rc == 0
            if (!open) {
                Log.w(TAG, "openStreams failed: ${service.lastError()}")
            } else {
                Log.i(TAG, "streams open: ${service.lastError()}")
            }
            open
        } catch (e: Exception) {
            Log.e(TAG, "openStreams exception", e)
            false
        }
    }

    override fun readDownlinkPcm(dst: ByteArray): Int {
        if (!open) return 0
        return try {
            val data = service.readDownlink(dst.size)
            if (data.isEmpty()) return 0
            val n = minOf(data.size, dst.size)
            System.arraycopy(data, 0, dst, 0, n)
            n
        } catch (e: Exception) {
            throw IllegalStateException("Downlink bridge failed", e)
        }
    }

    override fun writeUplinkPcm(src: ByteArray): Int {
        if (!open || src.isEmpty()) return 0
        return try {
            service.writeUplink(src)
        } catch (_: Exception) {
            -1
        }
    }

    override fun stopStream() {
        if (!open) return
        try {
            service.closeStreams()
        } catch (_: Exception) {}
        open = false
    }

    companion object {
        private const val TAG = "ShizukuAudio"
    }
}
