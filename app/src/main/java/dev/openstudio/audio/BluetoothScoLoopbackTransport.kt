package dev.openstudio.audio

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.os.Build
import android.os.SystemClock
import android.telecom.TelecomManager

/**
 * Explicit foreground test of app-owned PCM over a real Bluetooth communication endpoint.
 * This does not capture a modem call or imply that AudioTrack is a cellular uplink.
 */
object BluetoothScoLoopbackTransport {
    fun probe(context: Context): String {
        if (Build.VERSION.SDK_INT < 31) return "Bluetooth PCM test requires Android 12 or newer."
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED ||
            context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED ||
            context.checkSelfPermission(Manifest.permission.READ_PHONE_STATE) != PackageManager.PERMISSION_GRANTED)
            return "Allow microphone, phone and Bluetooth permissions first."
        val manager = context.getSystemService(AudioManager::class.java) ?: return "Audio service unavailable."
        val telecom = context.getSystemService(TelecomManager::class.java) ?: return "Telecom service unavailable."
        if (manager.mode != AudioManager.MODE_NORMAL || telecom.isInCall) return "Finish active calls before running the local test."
        val device = manager.availableCommunicationDevices.firstOrNull {
            it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO || it.type == AudioDeviceInfo.TYPE_BLE_HEADSET
        } ?: return "No Bluetooth headset or gateway communication endpoint."
        var record: AudioRecord? = null
        var track: AudioTrack? = null
        var selected = false
        try {
            manager.mode = AudioManager.MODE_IN_COMMUNICATION
            selected = manager.setCommunicationDevice(device)
            if (!selected) return "Bluetooth route request rejected."
            val deadline = SystemClock.elapsedRealtime() + 3000
            while (manager.communicationDevice?.id != device.id && SystemClock.elapsedRealtime() < deadline) {
                Thread.sleep(50)
            }
            if (manager.communicationDevice?.id != device.id) return "Bluetooth route connection timed out."
            if (telecom.isInCall) return "Call started; local test aborted."
            val rate = 16000
            val recBuffer = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            val playBuffer = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
            if (recBuffer <= 0 || playBuffer <= 0) return "PCM configuration unsupported."
            val rec = AudioRecord.Builder().setAudioSource(MediaRecorder.AudioSource.VOICE_COMMUNICATION)
                .setAudioFormat(AudioFormat.Builder().setSampleRate(rate).setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(AudioFormat.CHANNEL_IN_MONO).build())
                .setBufferSizeInBytes(recBuffer * 2).build().also { record = it }
            val play = AudioTrack.Builder().setAudioAttributes(AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                .setAudioFormat(AudioFormat.Builder().setSampleRate(rate).setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setBufferSizeInBytes(playBuffer * 2).setTransferMode(AudioTrack.MODE_STREAM).build().also { track = it }
            if (rec.state != AudioRecord.STATE_INITIALIZED || play.state != AudioTrack.STATE_INITIALIZED) return "PCM initialization failed."
            rec.startRecording()
            play.play()
            val pcm = ShortArray(320) { i -> (kotlin.math.sin(2.0 * kotlin.math.PI * 440.0 * i / rate) * 1200).toInt().toShort() }
            val input = ShortArray(320)
            var written = 0
            var read = 0
            var peak = 0
            val until = SystemClock.elapsedRealtime() + 1200
            while (SystemClock.elapsedRealtime() < until && !telecom.isInCall) {
                val n = play.write(pcm, 0, pcm.size, AudioTrack.WRITE_NON_BLOCKING)
                val m = rec.read(input, 0, input.size, AudioRecord.READ_NON_BLOCKING)
                if (n < 0 || m < 0) return "PCM I/O failed (write=$n, read=$m)."
                written += n
                read += m
                for (i in 0 until m) peak = maxOf(peak, kotlin.math.abs(input[i].toInt()))
                Thread.sleep(20)
            }
            if (telecom.isInCall) return "Call started; local test aborted."
            fun isBluetooth(d: AudioDeviceInfo?) = d?.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO || d?.type == AudioDeviceInfo.TYPE_BLE_HEADSET
            val routed = isBluetooth(rec.routedDevice) && isBluetooth(play.routedDevice)
            return if (routed && written > 0 && read > 0)
                "Local Bluetooth PCM passed: $written samples sent, $read received, peak $peak. Cellular duplex remains unverified."
            else "Local PCM route not verified: Bluetooth=$routed, sent=$written, received=$read."
        } catch (e: SecurityException) {
            return "Audio permission denied."
        } catch (e: Exception) {
            return "Bluetooth test failed: ${e.javaClass.simpleName}."
        } finally {
            runCatching { record?.stop() }
            runCatching { record?.release() }
            runCatching { track?.stop() }
            runCatching { track?.release() }
            if (selected) runCatching { manager.clearCommunicationDevice() }
            runCatching { if (manager.mode == AudioManager.MODE_IN_COMMUNICATION) manager.mode = AudioManager.MODE_NORMAL }
        }
    }
}
