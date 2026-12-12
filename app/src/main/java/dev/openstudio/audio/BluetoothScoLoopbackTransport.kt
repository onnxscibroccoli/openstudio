package dev.openstudio.audio

import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import android.os.Build
import dev.openstudio.shizuku.ShizukuBridgeManager
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class BluetoothScoLoopbackTransport(
    context: Context,
    override val sampleRate: Int,
) : AudioTransport {
    override val id: String = "sco"
    private val app = context.applicationContext
    private val audioManager = app.getSystemService(AudioManager::class.java)
    private val scoState = AtomicInteger(AudioManager.SCO_AUDIO_STATE_DISCONNECTED)
    private var record: AudioRecord? = null
    private var track: AudioTrack? = null
    private var echo: AcousticEchoCanceler? = null
    private var noise: NoiseSuppressor? = null
    private var registered = false

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context, intent: Intent) {
            if (intent.action != AudioManager.ACTION_SCO_AUDIO_STATE_UPDATED) return
            scoState.set(intent.getIntExtra(AudioManager.EXTRA_SCO_AUDIO_STATE, AudioManager.SCO_AUDIO_STATE_ERROR))
        }
    }

    fun scoConnected(): Boolean = scoState.get() == AudioManager.SCO_AUDIO_STATE_CONNECTED

    override fun startBidirectionalStream(): Boolean {
        if (!registered) {
            val filter = IntentFilter(AudioManager.ACTION_SCO_AUDIO_STATE_UPDATED)
            if (Build.VERSION.SDK_INT >= 33) {
                app.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                app.registerReceiver(receiver, filter)
            }
            registered = true
        }
        val scoDevice = findScoDevice()
        if (scoDevice == null && !adapterHasBondedHeadset()) return false
        ShizukuBridgeManager.forceSco(true)
        audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && scoDevice != null) {
            audioManager.setCommunicationDevice(scoDevice)
        }
        val latch = CountDownLatch(1)
        val previous = scoState.get()
        audioManager.startBluetoothSco()
        audioManager.isBluetoothScoOn = true
        if (previous != AudioManager.SCO_AUDIO_STATE_CONNECTED) {
            Thread {
                val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(4)
                while (System.nanoTime() < deadline && scoState.get() != AudioManager.SCO_AUDIO_STATE_CONNECTED) {
                    Thread.sleep(40)
                }
                latch.countDown()
            }.start()
            latch.await(4, TimeUnit.SECONDS)
        }
        val device = findScoDevice() ?: return false
        val min = AudioRecord.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (min <= 0) return false
        val rec = AudioRecord.Builder()
            .setAudioSource(MediaRecorder.AudioSource.VOICE_COMMUNICATION)
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(sampleRate)
                    .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                    .build(),
            )
            .setBufferSizeInBytes(min * 2)
            .build()
        if (rec.state != AudioRecord.STATE_INITIALIZED) {
            rec.release()
            return false
        }
        rec.preferredDevice = device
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
        play.preferredDevice = device
        echo = AcousticEchoCanceler.create(rec.audioSessionId)?.also { it.enabled = true }
        noise = NoiseSuppressor.create(rec.audioSessionId)?.also { it.enabled = true }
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
        echo?.release()
        noise?.release()
        echo = null
        noise = null
        record?.runCatching { stop(); release() }
        track?.runCatching { stop(); release() }
        record = null
        track = null
        audioManager.stopBluetoothSco()
        audioManager.isBluetoothScoOn = false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) audioManager.clearCommunicationDevice()
        ShizukuBridgeManager.forceSco(false)
        if (registered) {
            runCatching { app.unregisterReceiver(receiver) }
            registered = false
        }
    }

    private fun findScoDevice(): AudioDeviceInfo? {
        val inputs = audioManager.getDevices(AudioManager.GET_DEVICES_INPUTS)
        return inputs.firstOrNull { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO }
    }

    private fun adapterHasBondedHeadset(): Boolean {
        val manager = app.getSystemService(BluetoothManager::class.java) ?: return false
        val adapter = manager.adapter ?: return false
        return try {
            adapter.bondedDevices?.isNotEmpty() == true
        } catch (_: SecurityException) {
            false
        }
    }
}
