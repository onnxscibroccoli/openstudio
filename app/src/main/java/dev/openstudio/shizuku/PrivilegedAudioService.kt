package dev.openstudio.shizuku

import android.content.Context
import android.os.Process
import dev.openstudio.bridge.IAudioBridgeService

/** Handshake-only UserService. A connected Binder is not a cellular media capability. */
class PrivilegedAudioService : IAudioBridgeService.Stub {
    constructor() : super()
    constructor(context: Context) : super()

    @Volatile private var error = ""
    override fun serviceUid(): Int = Process.myUid()
    override fun openStreams(sampleRate: Int, downlink: Boolean, uplink: Boolean): Int =
        fail("No supported cellular audio transport is available.")
    override fun readDownlink(maxBytes: Int): ByteArray = ByteArray(0)
    override fun writeUplink(pcm: ByteArray): Int = fail("Cellular uplink unavailable.")
    override fun closeStreams() = Unit
    override fun forceCommunicationRoute(forceUse: Int): Int =
        fail("Use documented Android communication routing APIs.")
    override fun allowCapture(packageName: String): Int =
        fail("Signature capture permission is not available to this app.")
    override fun lastError(): String = error
    override fun destroy() { kotlin.system.exitProcess(0) }
    private fun fail(message: String): Int { error = message; return -1 }
}
