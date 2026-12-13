package dev.openstudio.audio

import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.io.File
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.*

class PromptPlayer(private val context: Context, private val transport: AudioTransport) {
    suspend fun speak(text: String) {
        val pcm = synthesize(text).resample(transport.sampleRate).toPcmBytes()
        var offset = 0
        val deadline = SystemClock.elapsedRealtime() + pcm.size * 500L / transport.sampleRate + 10000
        while (offset < pcm.size) {
            currentCoroutineContext().ensureActive()
            check(SystemClock.elapsedRealtime() < deadline) { "Uplink stalled" }
            val end = minOf(offset + 640, pcm.size)
            val written = transport.writeUplinkPcm(pcm.copyOfRange(offset, end))
            check(written in 0..(end - offset) && written % 2 == 0) { "Uplink write failed: $written" }
            offset += written
            if (written == 0) delay(10)
        }
        // AudioTrack is nonblocking; allow its small output buffer to drain before timeout starts.
        delay(300)
    }

    private suspend fun synthesize(text: String): PcmWave {
        val file = withContext(Dispatchers.IO) { File.createTempFile("desk-", ".wav", context.cacheDir) }
        try {
            withTimeout(20000) {
                withContext(Dispatchers.Main) {
                    suspendCancellableCoroutine<Unit> { cont ->
                        val done = AtomicBoolean(false)
                        var engine: TextToSpeech? = null
                        fun finish(error: String? = null) {
                            if (!done.compareAndSet(false, true)) return
                            engine?.shutdown()
                            if (cont.isActive) {
                                if (error == null) cont.resume(Unit)
                                else cont.resumeWithException(IllegalStateException(error))
                            }
                        }
                        engine = TextToSpeech(context.applicationContext) { status ->
                            Handler(Looper.getMainLooper()).post {
                                if (done.get()) return@post
                                val tts = engine
                                if (status != TextToSpeech.SUCCESS || tts == null) finish("TTS initialization failed")
                                else {
                                    val voice = tts.voices.orEmpty().filter { !it.isNetworkConnectionRequired && it.locale.language == Locale.US.language }.maxByOrNull { it.quality }
                                    if (voice == null || tts.setVoice(voice) != TextToSpeech.SUCCESS) finish("Install an offline English TTS voice")
                                    else {
                                        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                                            override fun onStart(id: String?) = Unit
                                            override fun onDone(id: String?) { finish() }
                                            override fun onError(id: String?) { finish("TTS synthesis failed") }
                                        })
                                        if (tts.synthesizeToFile(text, Bundle(), file, "receptionist") == TextToSpeech.ERROR) finish("TTS rejected prompt")
                                    }
                                }
                            }
                        }
                        cont.invokeOnCancellation { done.set(true); engine?.shutdown() }
                    }
                }
            }
            return withContext(Dispatchers.IO) { PcmWave.decode(file.readBytes()) }
        } finally { file.delete() }
    }
}
