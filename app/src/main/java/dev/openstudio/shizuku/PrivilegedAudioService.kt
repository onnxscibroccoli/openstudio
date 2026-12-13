package dev.openstudio.shizuku

import android.annotation.SuppressLint
import android.content.Context
import android.media.*
import android.os.Process
import dev.openstudio.bridge.IAudioBridgeService

/** Uses permission-checked public audio APIs. A successful open is NOT far-end verification. */
class PrivilegedAudioService : IAudioBridgeService.Stub {
    private var context: Context? = null
    constructor() : super()
    constructor(context: Context) : super() { this.context = context }
    @Volatile private var error = "Streams closed"
    private var record: AudioRecord? = null
    private var track: AudioTrack? = null
    override fun serviceUid() = Process.myUid()

    @Synchronized
    @SuppressLint("MissingPermission")
    override fun openStreams(sampleRate: Int, downlink: Boolean, uplink: Boolean): Int {
        closeStreams()
        if (sampleRate !in listOf(8000, 16000, 48000) || (!downlink && !uplink)) {
            error = "Invalid stream request"; return -1
        }
        val diagnostics = mutableListOf<String>()
        if (downlink) {
            // MIC must not masquerade as far-end audio / DTMF.
            for (source in listOf(MediaRecorder.AudioSource.VOICE_DOWNLINK, MediaRecorder.AudioSource.VOICE_CALL)) {
                var candidate: AudioRecord? = null
                try {
                    val min = AudioRecord.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
                    check(min > 0) { "Unsupported capture format" }
                    candidate = AudioRecord(source, sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, min * 2)
                    check(candidate.state == AudioRecord.STATE_INITIALIZED)
                    candidate.startRecording()
                    check(candidate.recordingState == AudioRecord.RECORDSTATE_RECORDING)
                    record = candidate
                    diagnostics += "capture_source=$source"
                    break
                } catch (e: Exception) {
                    candidate?.release()
                    diagnostics += "source=$source:${e.javaClass.simpleName}"
                }
            }
            if (record == null) { error = diagnostics.joinToString("; "); return -1 }
        }
        if (uplink) {
            var candidate: AudioTrack? = null
            try {
                val manager = context?.getSystemService(AudioManager::class.java)
                    ?: error("Shizuku UserService context unavailable; reconnect with Shizuku 13+")
                val device = manager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
                    .firstOrNull { it.type == AudioDeviceInfo.TYPE_TELEPHONY }
                    ?: error("No telephony uplink output exposed by this firmware")
                val min = AudioTrack.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
                check(min > 0)
                candidate = AudioTrack.Builder()
                    .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                    .setAudioFormat(AudioFormat.Builder().setSampleRate(sampleRate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
                    .setBufferSizeInBytes(min * 2).setTransferMode(AudioTrack.MODE_STREAM).build()
                check(candidate.state == AudioTrack.STATE_INITIALIZED)
                check(candidate.setPreferredDevice(device)) { "Telephony uplink device selection rejected" }
                candidate.play()
                track = candidate
                diagnostics += "uplink=USAGE_MEDIA;preferred_device=${device.id};far_end=unverified"
            } catch (e: Exception) {
                candidate?.release()
                closeStreams()
                error = (diagnostics + "uplink_failed:${e.message}").joinToString("; ")
                return -1 // Requested duplex means BOTH directions, never downlink-only success.
            }
        }
        error = diagnostics.joinToString("; ")
        return 0
    }

    @Synchronized
    override fun readDownlink(maxBytes: Int): ByteArray {
        val input = record ?: return ByteArray(0)
        require(maxBytes in 2..16384 && maxBytes % 2 == 0)
        val buffer = ByteArray(maxBytes)
        val n = input.read(buffer, 0, buffer.size, AudioRecord.READ_NON_BLOCKING)
        check(n >= 0) { "Downlink read failed: $n" }
        return buffer.copyOf(n)
    }

    @Synchronized
    override fun writeUplink(pcm: ByteArray): Int {
        val output = track ?: return -1
        require(pcm.size <= 16384 && pcm.size % 2 == 0)
        val routed = output.routedDevice
        if (routed != null && routed.type != AudioDeviceInfo.TYPE_TELEPHONY) {
            error = "Uplink routed to non-telephony device: ${routed.type}"
            return -1
        }
        return output.write(pcm, 0, pcm.size, AudioTrack.WRITE_NON_BLOCKING)
    }

    @Synchronized
    override fun closeStreams() {
        record?.let { runCatching { it.stop() }; it.release() }; record = null
        track?.let { runCatching { it.stop() }; it.release() }; track = null
    }
    override fun forceCommunicationRoute(forceUse: Int): Int = -1
    override fun allowCapture(packageName: String): Int = -1
    override fun lastError(): String = error
    override fun destroy() { closeStreams(); kotlin.system.exitProcess(0) }
}
