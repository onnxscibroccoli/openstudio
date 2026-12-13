package dev.openstudio.frontdesk

import android.content.Context
import android.os.SystemClock
import dev.openstudio.audio.*
import dev.openstudio.flow.StudioRepository
import dev.openstudio.flow.mode
import dev.openstudio.ledger.*
import dev.openstudio.telecom.LiveCall
import java.io.File
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.BufferOverflow

/** One media reader, bounded queues, nonblocking Binder I/O, and a ledger even on failure. */
object LiveReceptionist {
    suspend fun run(context: Context, live: LiveCall, screen: Boolean, report: (String) -> Unit): Boolean {
        val id = UUID.randomUUID().toString()
        val started = System.currentTimeMillis()
        val monotonicStart = SystemClock.elapsedRealtime()
        val events = mutableListOf<String>()
        var disposition = "interrupted"
        var transport: AudioTransport? = null
        var writer: WavWriter? = null
        var file: File? = null
        var complete = false
        val receivedSamples = java.util.concurrent.atomic.AtomicLong(0)
        val peak = java.util.concurrent.atomic.AtomicInteger(0)
        try {
            val stream = AudioTransportFactory.open(context, StudioRepository.rules().mode(), 8000)
            transport = stream
            events += "audio:${dev.openstudio.shizuku.ShizukuBridgeManager.service()?.lastError()}"
            val player = PromptPlayer(context, stream)
            withTimeout(240000) {
                coroutineScope {
                    val digits = Channel<Char>(16, BufferOverflow.DROP_OLDEST)
                    val frames = Channel<ShortArray>(100, BufferOverflow.DROP_OLDEST)
                    val detector = GoertzelDtmfDetector(stream.sampleRate)
                    val reader = launch(Dispatchers.IO) {
                        try {
                            val buffer = ByteArray(640)
                            var lastRead = SystemClock.elapsedRealtime()
                            while (isActive) {
                                val n = stream.readDownlinkPcm(buffer)
                                if (n > 1) {
                                    lastRead = SystemClock.elapsedRealtime()
                                    val pcm = buffer.toShorts(n - n % 2)
                                    receivedSamples.addAndGet(pcm.size.toLong())
                                    peak.accumulateAndGet(pcm.maxOf { kotlin.math.abs(it.toInt()) }) { a, b -> maxOf(a, b) }
                                    detector.push(pcm)?.let { digits.trySend(it) }
                                    frames.trySend(pcm)
                                } else {
                                    check(SystemClock.elapsedRealtime() - lastRead < 5000) { "No downlink PCM for five seconds" }
                                    delay(10)
                                }
                            }
                        } finally { detector.close() }
                    }
                    try {
                        disposition = ReceptionistSession(DeskSettings.config(), object : ReceptionistSession.Port {
                            override suspend fun speak(text: String) {
                                while (digits.tryReceive().isSuccess) { /* discard previous prompt input */ }
                                events += "prompt: $text"
                                player.speak(text)
                            }
                            override suspend fun digit(timeoutMs: Long): Char? = withTimeoutOrNull(timeoutMs) {
                                var value = digits.receive()
                                while (value !in "1239#") value = digits.receive()
                                events += "digit:$value"
                                value
                            }
                            override suspend fun recordMessage(maxMs: Long): Boolean {
                                while (frames.tryReceive().isSuccess) { /* never persist pre-consent audio */ }
                                while (digits.tryReceive().isSuccess) { }
                                val target = File(File(context.filesDir, "ledger").apply { mkdirs() }, "$id.wav")
                                file = target
                                val wav = WavWriter(target, stream.sampleRate)
                                writer = wav
                                var count = 0
                                withTimeoutOrNull(maxMs) {
                                    while (currentCoroutineContext().isActive) {
                                        if (digits.tryReceive().getOrNull() == '#') break
                                        val pcm = frames.receive()
                                        wav.write(pcm); count += pcm.size
                                    }
                                }
                                return count > 0
                            }
                            override fun event(name: String) {
                                events += "${SystemClock.elapsedRealtime() - monotonicStart}ms $name"
                                report(name)
                            }
                        }).run(screen)
                        complete = true
                    } finally { reader.cancelAndJoin(); digits.close(); frames.close() }
                }
            }
        } catch (e: CancellationException) {
            events += "session_cancelled"
            throw e
        } catch (e: Exception) {
            disposition = "media_failure"
            events += "failure:${e.javaClass.simpleName}:${e.message}"
            report("Media unavailable: ${e.message}")
        } finally {
            withContext(NonCancellable + Dispatchers.IO) {
                runCatching { transport?.stopStream() }
                events += "metrics:downlink_samples=${receivedSamples.get()};peak=${peak.get()}"
                val target = file
                if (target != null) runCatching { writer?.finish(target) }.onFailure {
                    events += "recording_finalize_failed:${it.javaClass.simpleName}"
                    target.delete()
                }
                val recorded = target?.takeIf { it.isFile }
                CallLedgerDatabase.get(context).calls().upsert(CallRecord(
                    id, live.number, live.name, started, SystemClock.elapsedRealtime() - monotonicStart,
                    live.stir, disposition, recorded?.let { sha256Hex(it.readBytes()) }.orEmpty(),
                    recorded?.absolutePath.orEmpty(), events.joinToString("\n"), "receptionist",
                ))
            }
        }
        return complete
    }
}
